package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.huewidget.core.PairReply

/** Tries that find the button not pressed, long enough to see the waiting screen. */
private const val UNPRESSED_TRIES = 3

/** Two pretend Bridges, with a button that is pressed after a few seconds. */
class DemoConnector : Connector {
    private var tries = 0

    override suspend fun onWifi() = true

    override suspend fun search() = listOf(
        FoundBridge("192.0.2.10", "demo-bridge"),
        FoundBridge("192.0.2.11", "demo-other-bridge"),
    )

    @Synchronized
    private fun press(host: String): PairReply {
        if (++tries <= UNPRESSED_TRIES) return PairReply.PressButton
        tries = 0
        val id = if (host.endsWith(".11")) "demo-other-bridge" else "demo-bridge"
        return PairReply.Paired(BridgeSession(id, host, "demo-key", "demo-certificate"))
    }

    override suspend fun pair(host: String) = press(host)
}
