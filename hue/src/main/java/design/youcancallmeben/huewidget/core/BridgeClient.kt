package design.youcancallmeben.huewidget.core

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.EventListener
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.Proxy
import java.security.cert.CertificateException
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory
import kotlin.coroutines.resume

sealed interface PairReply {
    data class Paired(val session: BridgeSession) : PairReply
    data object PressButton : PairReply
    data class Failed(val reason: Reason) : PairReply
}

private const val TIMEOUT_MILLIS = 5_000L
private const val TIMER_NAME = "hue-widget-off"
private val UNREACHABLE = setOf("disconnected", "connectivity_issue")

// v1 error types.
private const val UNAUTHORIZED_USER = 1
private const val NOT_AVAILABLE = 3
private const val BUTTON_NOT_PRESSED = 101

/**
 * One try at pairing: the Bridge's button must have been pressed shortly before. [sockets] picks
 * the network, for instance Wi-Fi while mobile data is the default.
 */
suspend fun pair(host: String, sockets: SocketFactory = SocketFactory.getDefault()): PairReply {
    val trust = BridgeTrust()
    val http = httpClient(trust, TIMEOUT_MILLIS, sockets)
    val base = baseUrl(host) ?: return PairReply.Failed(Reason.NO_BRIDGE)

    val config = http.exchange(Request.Builder().url(base.path("api", "config")).build())
    val bridgeId = when (config) {
        is Reply.Ok -> (config.value as? JsonObject)?.get("bridgeid").string()
        is Reply.Refused -> return PairReply.Failed(config.reason.forApp())
        Reply.Unclear -> null
    } ?: return PairReply.Failed(Reason.FAILED)

    val request = Request.Builder()
        .url(base.path("api"))
        .post(buildJsonObject { put("devicetype", "hue_widget#android") }.asBody())
        .build()
    return when (val reply = http.exchange(request)) {
        is Reply.Refused -> PairReply.Failed(reply.reason.forApp())
        Reply.Unclear -> PairReply.Failed(Reason.FAILED)
        is Reply.Ok -> {
            val key = reply.value.v1Success().objectOrNull("username").string()
            val certificate = trust.pin
            when {
                reply.value.v1ErrorType() == BUTTON_NOT_PRESSED -> PairReply.PressButton
                key == null || certificate == null -> PairReply.Failed(Reason.FAILED)
                else -> PairReply.Paired(BridgeSession(bridgeId, host, key, certificate))
            }
        }
    }
}

/**
 * The real Bridge. Every change is sent at most once: no connection retries, no redirects, and
 * no retry the Bridge asks for.
 */
class BridgeClient internal constructor(
    private val session: BridgeSession,
    timeoutMillis: Long,
    sockets: SocketFactory = SocketFactory.getDefault(),
) : HueGateway {
    constructor(session: BridgeSession, sockets: SocketFactory = SocketFactory.getDefault()) :
        this(session, TIMEOUT_MILLIS, sockets)

    private val http = httpClient(BridgeTrust(session.certSha256), timeoutMillis, sockets)
    private val base = baseUrl(session.host)

    override suspend fun setup(): Reply<BridgeSetup> {
        val rooms = resources("room").valueOr { return it }
        val scenes = resources("scene").valueOr { return it }
        val homes = resources("bridge_home").valueOr { return it }
        val allLights = homes.firstNotNullOfOrNull { it.groupedLight() }
            ?: return Reply.Refused(Reason.FAILED)
        return Reply.Ok(
            BridgeSetup(
                rooms = rooms.mapNotNull { room ->
                    Room(
                        id = room.objectOrNull("id").string() ?: return@mapNotNull null,
                        name = room.name() ?: return@mapNotNull null,
                        groupedLightId = room.groupedLight() ?: return@mapNotNull null,
                    )
                },
                scenes = scenes.mapNotNull { scene ->
                    val group = scene.objectOrNull("group")
                    if (group.objectOrNull("rtype").string() != "room") return@mapNotNull null
                    Scene(
                        id = scene.objectOrNull("id").string() ?: return@mapNotNull null,
                        name = scene.name() ?: return@mapNotNull null,
                        roomId = group.objectOrNull("rid").string() ?: return@mapNotNull null,
                    )
                },
                allLightsId = allLights,
            ),
        )
    }

    override suspend fun isOn(groupedLightId: String): Reply<Boolean> {
        val data = resources("grouped_light", groupedLightId).valueOr { return it }
        // Another light's state must not decide what this one is toggled to.
        val light = data.firstOrNull()?.takeIf { it.objectOrNull("id").string() == groupedLightId }
        val on = light.objectOrNull("on").objectOrNull("on") as? JsonPrimitive
        return on?.booleanOrNull?.let { Reply.Ok(it) } ?: Reply.Unclear
    }

    override suspend fun setOn(groupedLightId: String, on: Boolean): Reply<Unit> = put(
        buildJsonObject { putJsonObject("on") { put("on", on) } },
        "grouped_light",
        groupedLightId,
    )

    override suspend fun recall(sceneId: String): Reply<Unit> = put(
        buildJsonObject { putJsonObject("recall") { put("action", "active") } },
        "scene",
        sceneId,
    )

    /**
     * A room lists its devices, and each light names the device it belongs to. Lights the Bridge
     * can't reach are left out: a change to one only earns a warning, and its brightness is stale.
     */
    override suspend fun lights(roomId: String): Reply<List<Light>> {
        val room = resources("room", roomId).valueOr { return it }.firstOrNull()
            ?.takeIf { it.objectOrNull("id").string() == roomId }
        val devices = (room.objectOrNull("children") as? JsonArray)
            ?.mapNotNull { it.objectOrNull("rid").string() }?.toSet()
            ?: return Reply.Refused(Reason.FAILED)
        val lights = resources("light").valueOr { return it }
        val unreachable = resources("zigbee_connectivity").valueOr { return it }
            .filter { it.objectOrNull("status").string() in UNREACHABLE }
            .mapNotNull { it.objectOrNull("owner").objectOrNull("rid").string() }
            .toSet()
        val reachable = devices - unreachable
        return Reply.Ok(
            lights.filter { it.objectOrNull("owner").objectOrNull("rid").string() in reachable }.mapNotNull { light ->
                val dimming = light.objectOrNull("dimming")
                Light(
                    id = light.objectOrNull("id").string() ?: return@mapNotNull null,
                    on = (light.objectOrNull("on").objectOrNull("on") as? JsonPrimitive)?.booleanOrNull
                        ?: return@mapNotNull null,
                    brightness = (dimming.objectOrNull("brightness") as? JsonPrimitive)?.doubleOrNull,
                    minBrightness = (dimming.objectOrNull("min_dim_level") as? JsonPrimitive)?.doubleOrNull,
                )
            },
        )
    }

    override suspend fun setBrightness(lightId: String, percent: Double): Reply<Unit> = put(
        buildJsonObject { putJsonObject("dimming") { put("brightness", percent) } },
        "light",
        lightId,
    )

    override suspend fun startOffTimer(seconds: Int): Reply<Unit> {
        // At most one timer of ours: if an old one may still be there, don't add another.
        val cleanupSent = cancelTimers().valueOr { return it }
        val body = buildJsonObject {
            put("name", TIMER_NAME)
            put("localtime", "PT%02d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60))
            put("autodelete", true)
            putJsonObject("command") {
                put("address", "/api/${session.appKey}/groups/0/action")
                put("method", "PUT")
                putJsonObject("body") { put("on", false) }
            }
        }
        val reply = change { url -> url.path("api", session.appKey, "schedules") to { post(body.asBody()) } }
        // The gateway can try a new address only if this operation wrote nothing.
        if (cleanupSent && reply.bridgeUnavailable()) return Reply.Unclear
        return reply.confirmed { !it.objectOrNull("id").string().isNullOrBlank() }
    }

    override suspend fun cancelOffTimer(): Reply<Unit> {
        cancelTimers().valueOr { return it }
        return Reply.Ok(Unit)
    }

    /** Returns whether the cleanup wrote any request, even if the schedule was already gone. */
    private suspend fun cancelTimers(): Reply<Boolean> {
        val url = base ?: return Reply.Refused(Reason.NO_BRIDGE)
        val list = Request.Builder().url(url.path("api", session.appKey, "schedules")).build()
        val listed = http.exchange(list).asRead().valueOr { return it }
        val schedules = listed as? JsonObject
            ?: return Reply.Refused(
                if (listed.v1ErrorType() == UNAUTHORIZED_USER) Reason.PAIR_AGAIN else Reason.FAILED,
            )
        val ours = schedules.filterValues { it.objectOrNull("name").string() == TIMER_NAME }.keys
        // One without a readable name could be ours too.
        val unreadable = schedules.values.any { it.objectOrNull("name").string() == null }

        var failure: Reply<Nothing>? = null
        var sent = false
        for (id in ours) {
            val progress = Progress()
            val reply = change(progress) { base ->
                base.path("api", session.appKey, "schedules", id) to { delete() }
            }
            if (reply is Reply.Refused && reply.bridgeUnavailable()) {
                return if (sent) Reply.Unclear else reply
            }
            sent = sent || progress.sending
            // Gone already, for instance because it just fired.
            if (reply is Reply.Ok && reply.value.singleV1ErrorType() == NOT_AVAILABLE) continue
            val result = reply.confirmed { it.string()?.removeSuffix(".") == "/schedules/$id deleted" }
            when (result) {
                is Reply.Ok -> Unit
                is Reply.Refused -> if (failure == null) failure = result
                Reply.Unclear -> failure = Reply.Unclear
            }
        }
        if (failure == null && unreadable) {
            failure = if (sent) Reply.Unclear else Reply.Refused(Reason.FAILED)
        }
        return failure ?: Reply.Ok(sent)
    }

    private suspend fun resources(vararg path: String): Reply<List<JsonElement>> {
        val url = base ?: return Reply.Refused(Reason.NO_BRIDGE)
        val request = Request.Builder()
            .url(url.path("clip", "v2", "resource", *path))
            .header("hue-application-key", session.appKey)
            .build()
        val body = http.exchange(request).asRead().valueOr { return it }
        if (body.hasV2Errors()) return Reply.Refused(Reason.FAILED)
        val data = body.objectOrNull("data") as? JsonArray ?: return Reply.Refused(Reason.FAILED)
        return Reply.Ok(data)
    }

    private suspend fun put(body: JsonObject, resource: String, id: String): Reply<Unit> {
        val reply = change { url ->
            url.path("clip", "v2", "resource", resource, id) to {
                header("hue-application-key", session.appKey).put(body.asBody())
            }
        }
        val bodyReply = reply.valueOr { return it }
        val errors = bodyReply.objectOrNull("errors") as? JsonArray ?: return Reply.Unclear
        val data = bodyReply.objectOrNull("data")
        if (errors.isNotEmpty()) {
            // Errors next to data may mean some of the change happened.
            val clearErrors = errors.all { !it.objectOrNull("description").string().isNullOrBlank() }
            val noData = data == null || (data is JsonArray && data.isEmpty())
            return if (clearErrors && noData) {
                Reply.Refused(Reason.FAILED)
            } else Reply.Unclear
        }
        if (data !is JsonArray) return Reply.Unclear
        val validReferences = data.all {
            !it.objectOrNull("rid").string().isNullOrBlank() &&
                !it.objectOrNull("rtype").string().isNullOrBlank()
        }
        val confirmsTarget = data.any {
            it.objectOrNull("rid").string() == id && it.objectOrNull("rtype").string() == resource
        }
        return if (validReferences && confirmsTarget) Reply.Ok(Unit) else Reply.Unclear
    }

    /** Keep the tap check attached through OkHttp's queue and connection setup. */
    private suspend fun change(
        progress: Progress = Progress(),
        build: (HttpUrl) -> Pair<HttpUrl, Request.Builder.() -> Request.Builder>,
    ): Reply<JsonElement> {
        val (url, method) = build(base ?: return Reply.Refused(Reason.NO_BRIDGE))
        val check = currentCoroutineContext()[SendCheck]
        if (check?.mayStillSend?.invoke() == false) {
            return Reply.Refused(Reason.FAILED)
        }
        val request = Request.Builder().url(url).method().tag(SendCheck::class.java, check).build()
        return http.exchange(request, progress)
    }
}

/** Outside the core, a wrong certificate with nowhere else to look means pairing again. */
internal fun Reason.forApp(): Reason = if (this == Reason.WRONG_CERTIFICATE) Reason.PAIR_AGAIN else this

/** Whether a request got as far as being written, after which its effect is unknown. */
private class Progress {
    @Volatile var sending = false
}

private fun Reply<*>.bridgeUnavailable(): Boolean =
    this == Reply.Refused(Reason.NO_BRIDGE) || this == Reply.Refused(Reason.WRONG_CERTIFICATE)

private class SendDeadlinePassed : IOException()

private fun httpClient(trust: BridgeTrust, timeoutMillis: Long, sockets: SocketFactory): OkHttpClient =
    trust.applyTo(OkHttpClient.Builder())
        .socketFactory(sockets)
        .proxy(Proxy.NO_PROXY)
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .addNetworkInterceptor { chain ->
            val request = chain.request()
            // This runs after dispatch, connecting and TLS, immediately before writing HTTP.
            if (request.tag(Progress::class.java)?.sending == true) throw IOException()
            if (request.tag(SendCheck::class.java)?.mayStillSend?.invoke() == false) throw SendDeadlinePassed()
            // OkHttp follows "503, Retry-After: 0" even with connection retries disabled.
            chain.proceed(request).newBuilder().removeHeader("Retry-After").build()
        }
        .connectTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMillis, TimeUnit.MILLISECONDS)
        .eventListener(object : EventListener() {
            override fun requestHeadersStart(call: Call) {
                call.request().tag(Progress::class.java)?.sending = true
            }
        })
        .build()

/** Ok carries the parsed body of a 2xx reply; errors inside it are for the caller to judge. */
private suspend fun OkHttpClient.exchange(request: Request, progress: Progress = Progress()): Reply<JsonElement> {
    val call = newCall(request.newBuilder().tag(Progress::class.java, progress).build())
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response.use(::read))
            }

            override fun onFailure(call: Call, e: IOException) {
                continuation.resume(
                    when {
                        progress.sending -> Reply.Unclear
                        e is SendDeadlinePassed -> Reply.Refused(Reason.FAILED)
                        e.isWrongCertificate() ->
                            Reply.Refused(Reason.WRONG_CERTIFICATE)
                        else -> Reply.Refused(Reason.NO_BRIDGE)
                    },
                )
            }
        })
    }
}

/** With several addresses to try, OkHttp can report another one's failure and attach this one. */
private fun Throwable.isWrongCertificate(): Boolean =
    this is CertificateException || cause?.isWrongCertificate() == true || suppressed.any { it.isWrongCertificate() }

private fun read(response: Response): Reply<JsonElement> {
    val body = try {
        Json.parseToJsonElement(response.body.string())
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
    // Data next to a failure may mean some of the change happened.
    val data = body.objectOrNull("data")
    val mayBePartly = data != null && !(data is JsonArray && data.isEmpty()) || body.v1Success() != null
    return when {
        response.isSuccessful -> body?.let { Reply.Ok(it) } ?: Reply.Unclear
        mayBePartly -> Reply.Unclear
        response.code == 401 || response.code == 403 -> Reply.Refused(Reason.PAIR_AGAIN)
        response.code in 400..499 || body.hasV2Errors() -> Reply.Refused(Reason.FAILED)
        else -> Reply.Unclear
    }
}

/** A read changes nothing, so no answer to one is a plain failure. */
private fun <T> Reply<T>.asRead(): Reply<T> =
    if (this == Reply.Unclear) Reply.Refused(Reason.FAILED) else this

private inline fun <T> Reply<T>.valueOr(otherwise: (Reply<Nothing>) -> Nothing): T = when (this) {
    is Reply.Ok -> value
    is Reply.Refused -> otherwise(this)
    Reply.Unclear -> otherwise(Reply.Unclear)
}

/** A v1 change is done only when the Bridge says so. */
private fun Reply<JsonElement>.confirmed(matches: (JsonElement?) -> Boolean): Reply<Unit> = when (this) {
    is Reply.Ok -> {
        val error = value.singleV1ErrorType()
        val entry = (value as? JsonArray)?.singleOrNull() as? JsonObject
        when {
            error == UNAUTHORIZED_USER -> Reply.Refused(Reason.PAIR_AGAIN)
            error != null -> Reply.Refused(Reason.FAILED)
            entry != null && entry.keys == setOf("success") && matches(entry["success"]) -> Reply.Ok(Unit)
            else -> Reply.Unclear
        }
    }
    is Reply.Refused -> this
    Reply.Unclear -> Reply.Unclear
}

private fun baseUrl(host: String): HttpUrl? = "https://$host/".toHttpUrlOrNull()

private fun HttpUrl.path(vararg segments: String): HttpUrl =
    newBuilder().apply { segments.forEach(::addPathSegment) }.build()

private fun JsonObject.asBody(): RequestBody = toString().toRequestBody("application/json".toMediaType())

private fun JsonElement?.objectOrNull(key: String): JsonElement? = (this as? JsonObject)?.get(key)

private fun JsonElement?.string(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private fun JsonElement?.hasV2Errors(): Boolean =
    (objectOrNull("errors") as? JsonArray)?.isNotEmpty() == true

private fun JsonElement.singleV1ErrorType(): Int? {
    val entry = (this as? JsonArray)?.singleOrNull() as? JsonObject ?: return null
    if (entry.keys != setOf("error")) return null
    return (entry.objectOrNull("error").objectOrNull("type") as? JsonPrimitive)?.intOrNull
}

private fun JsonElement?.v1ErrorType(): Int? = (this as? JsonArray)?.firstNotNullOfOrNull {
    (it.objectOrNull("error").objectOrNull("type") as? JsonPrimitive)?.intOrNull
}

private fun JsonElement?.v1Success(): JsonElement? =
    (this as? JsonArray)?.firstNotNullOfOrNull { it.objectOrNull("success") }

private fun JsonElement.name(): String? = objectOrNull("metadata").objectOrNull("name").string()

private fun JsonElement.groupedLight(): String? = (objectOrNull("services") as? JsonArray)
    ?.firstOrNull { it.objectOrNull("rtype").string() == "grouped_light" }
    .objectOrNull("rid").string()
