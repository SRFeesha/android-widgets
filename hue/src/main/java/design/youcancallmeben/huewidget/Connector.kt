package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.PairReply
import design.youcancallmeben.huewidget.core.Reason
import kotlinx.coroutines.delay

/** A Bridge as it announces itself on the network. [host] is its address, for HTTPS. */
data class FoundBridge(val host: String, val bridgeId: String)

/** The flavor's side of connecting: the real one uses Wi-Fi, the demo pretends. */
interface Connector {
    suspend fun onWifi(): Boolean
    suspend fun search(): List<FoundBridge>

    /** One try: the Bridge's button must have been pressed shortly before. */
    suspend fun pair(host: String): PairReply
}

internal object NoConnector : Connector {
    override suspend fun onWifi() = false
    override suspend fun search() = emptyList<FoundBridge>()
    override suspend fun pair(host: String) = PairReply.Failed(Reason.NO_BRIDGE)
}

private const val BUTTON_MILLIS = 30_000L
internal const val POLL_MILLIS = 2_000L

/** Asks until the button has been pressed, for about 30 seconds. Cancel to stop. */
internal suspend fun pairUntilPressed(
    now: () -> Long,
    pollMillis: Long = POLL_MILLIS,
    attempt: suspend () -> PairReply,
): PairReply {
    val start = now()
    while (true) {
        val reply = attempt()
        if (reply != PairReply.PressButton || now() - start >= BUTTON_MILLIS) return reply
        delay(pollMillis)
    }
}

/** What someone typed or pasted, as a bare host. */
internal fun cleanAddress(typed: String): String =
    typed.trim().replace(Regex("^https?://", RegexOption.IGNORE_CASE), "").substringBefore('/')
