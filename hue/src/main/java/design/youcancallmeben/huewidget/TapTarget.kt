package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.huewidget.core.HueTap
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Stable across address changes and process restarts. Only the digest leaves the app process. */
internal fun BridgeSession.tapFingerprint(): String =
    tapFingerprint("session", bridgeId.lowercase(Locale.ROOT), appKey, certSha256)

internal fun tapKeyFingerprint(keyId: String): String = tapFingerprint("key", keyId)

private fun tapFingerprint(vararg fields: String): String {
    val framed = fields.joinToString("") { "${it.length}:$it" }
    return MessageDigest.getInstance("SHA-256").digest(framed.toByteArray()).joinToString("") { "%02x".format(it) }
}

internal data class TapConnection(
    val bridgeId: String?,
    val fingerprint: String,
    val revision: Long,
) {
    fun matches(state: HueState): Boolean = bridgeId.equals(state.bridgeId, ignoreCase = true)
}

internal suspend fun SessionStore.tapConnection(): TapConnection? {
    val revision = SessionStore.changes.value
    val session = load() ?: return null
    if (revision != SessionStore.changes.value) return null
    return TapConnection(session.bridgeId, session.tapFingerprint(), revision)
}

internal data class TapTarget(val fingerprint: String, val tap: HueTap, val rooms: List<String>)

internal fun HueState.tapTarget(keyId: String, now: Long, connection: TapConnection): TapTarget? {
    if (!connection.matches(this)) return null
    val setup = setup ?: return null
    val parts = when (keyId) {
        ALL_OFF_KEY -> Triple(HueTap.AllOff(setup.allLightsId), listOf(setup.allLightsId), setup.rooms.map { it.id })
        TIMER_KEY -> {
            val end = countdown(now)
            Triple(HueTap.Timer(end != null), listOf(end?.toString().orEmpty()), emptyList())
        }
        else -> {
            val room = setup.rooms.firstOrNull { roomKey(it.id) == keyId }
            val dimmed = setup.second?.takeIf { dimKey(it.id) == keyId }
            if (dimmed != null) {
                Triple(HueTap.Dim(dimmed.id), listOf(dimmed.id), listOf(dimmed.id))
            } else if (room != null) {
                Triple(HueTap.Room(room.groupedLightId), listOf(room.id, room.groupedLightId), listOf(room.id))
            } else {
                val owner = setup.rooms.firstOrNull { room -> room.keys.any { sceneKey(it.id) == keyId } }
                    ?: return null
                val scene = owner.keys.first { sceneKey(it.id) == keyId }
                    .takeUnless { it.hidden }?.scene?.takeUnless { it.missing } ?: return null
                Triple(HueTap.Scene(scene.id), listOf(owner.id, scene.id), listOf(owner.id))
            }
        }
    }
    val (tap, target, rooms) = parts
    return TapTarget(tapFingerprint("target", connection.fingerprint, keyId, *target.toTypedArray()), tap, rooms)
}

/** The scope of the whole tap, including reads and All off's follow-up timer cancellation. */
internal class TapGuard(
    val sessionFingerprint: String,
    val stillCurrent: () -> Boolean,
    val recheck: suspend () -> Boolean,
) : AbstractCoroutineContextElement(TapGuard) {
    companion object Key : CoroutineContext.Key<TapGuard>
}

internal fun HueState.fixtureTapConnection(): TapConnection =
    TapConnection(bridgeId, tapFingerprint("fixture", bridgeId.orEmpty()), SessionStore.changes.value)

internal fun HueState.tapKey(keyFingerprint: String): String? =
    (listOf(ALL_OFF_KEY, TIMER_KEY) + keys.keys +
        setup?.rooms.orEmpty().flatMap { room -> listOf(roomKey(room.id), dimKey(room.id)) + room.keys.map { sceneKey(it.id) } })
        .firstOrNull { tapKeyFingerprint(it) == keyFingerprint }
