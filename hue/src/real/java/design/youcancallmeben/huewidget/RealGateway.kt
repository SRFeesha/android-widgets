package design.youcancallmeben.huewidget

import android.content.Context
import design.youcancallmeben.huewidget.core.BridgeClient
import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.huewidget.core.BridgeSetup
import design.youcancallmeben.huewidget.core.HueGateway
import design.youcancallmeben.huewidget.core.Light
import design.youcancallmeben.huewidget.core.PairReply
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import design.youcancallmeben.huewidget.core.SendCheck
import design.youcancallmeben.huewidget.core.forApp
import design.youcancallmeben.huewidget.core.pair
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import javax.net.SocketFactory

/** Pairs over Wi-Fi. */
suspend fun pairOnWifi(host: String, wifi: suspend () -> SocketFactory?): PairReply =
    wifi()?.let { pair(host, it) } ?: PairReply.Failed(Reason.NO_BRIDGE)

/**
 * The paired Bridge, over Wi-Fi, at its saved address. If nothing could be sent there, because
 * nothing answered or something with another certificate did, the Bridge is looked up by its ID and
 * the call is made once more, against the same pinned certificate.
 *
 * `saveHost` stores a Bridge's new address. The storage must change only the address, only if the
 * stored session still has this `bridgeId` and `appKey`, and must check and write atomically: the
 * app may have paired again while this call was looking.
 */
class RealGateway(
    private val load: suspend () -> BridgeSession?,
    private val saveHost: suspend (bridgeId: String, appKey: String, host: String) -> Unit,
    private val find: suspend (bridgeId: String, failedHost: String) -> String?,
    private val wifi: suspend () -> SocketFactory?,
) : HueGateway {
    constructor(
        context: Context,
        load: suspend () -> BridgeSession?,
        saveHost: suspend (bridgeId: String, appKey: String, host: String) -> Unit,
    ) : this(load, saveHost, BridgeFinder(context)::find, { wifiSockets(context) })

    override suspend fun setup(): Reply<BridgeSetup> = call { setup() }
    override suspend fun isOn(groupedLightId: String): Reply<Boolean> = call { isOn(groupedLightId) }
    override suspend fun setOn(groupedLightId: String, on: Boolean): Reply<Unit> = call { setOn(groupedLightId, on) }
    override suspend fun recall(sceneId: String): Reply<Unit> = call { recall(sceneId) }
    override suspend fun startOffTimer(seconds: Int): Reply<Unit> = call { startOffTimer(seconds) }
    override suspend fun cancelOffTimer(): Reply<Unit> = call { cancelOffTimer() }
    override suspend fun lights(roomId: String): Reply<List<Light>> = call { lights(roomId) }
    override suspend fun setBrightness(lightId: String, percent: Double): Reply<Unit> =
        call { setBrightness(lightId, percent) }

    private suspend fun <T> call(request: suspend HueGateway.() -> Reply<T>): Reply<T> {
        val context = currentCoroutineContext()
        val guard = context[TapGuard]
        val send = context[SendCheck]
        val session = load() ?: return Reply.Refused(Reason.PAIR_AGAIN)
        val fingerprint = session.tapFingerprint()
        if (guard != null && fingerprint != guard.sessionFingerprint) return Reply.Refused(Reason.PAIR_AGAIN)
        val sockets = wifi() ?: return Reply.Refused(Reason.NO_BRIDGE)

        suspend fun at(address: BridgeSession): Reply<T> {
            // Wi-Fi selection and discovery can both suspend while another pairing is saved.
            if (load()?.tapFingerprint() != fingerprint) return Reply.Refused(Reason.PAIR_AGAIN)
            if (guard?.recheck?.invoke() == false) return Reply.Refused(Reason.FAILED)
            return withContext(SendCheck {
                guard?.stillCurrent?.invoke() != false && send?.mayStillSend?.invoke() != false
            }) {
                // All reads and writes in this call keep the same credential and certificate.
                BridgeClient(address, sockets).request()
            }
        }

        val first = at(session)
        // Only these two answers promise that nothing was sent.
        if (first != Reply.Refused(Reason.NO_BRIDGE) && first != Reply.Refused(Reason.WRONG_CERTIFICATE)) return first
        val host = find(session.bridgeId, session.host)
        if (host == null || host == session.host) return first.forApp()
        val moved = session.copy(host = host)
        return at(moved).also { if (it is Reply.Ok) remember(moved) }.forApp()
    }

    private fun <T> Reply<T>.forApp(): Reply<T> = if (this is Reply.Refused) Reply.Refused(reason.forApp()) else this

    /** The lights already changed, so failing to store the address must not look like a failed tap. */
    private suspend fun remember(session: BridgeSession) {
        try {
            saveHost(session.bridgeId, session.appKey, session.host)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // It will be looked up again next time.
        }
    }
}
