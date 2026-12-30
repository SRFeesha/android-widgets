package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.huewidget.core.CountingSockets
import design.youcancallmeben.huewidget.core.FakeBridge
import design.youcancallmeben.huewidget.core.HueActions
import design.youcancallmeben.huewidget.core.HueTap
import design.youcancallmeben.huewidget.core.KEY
import design.youcancallmeben.huewidget.core.LIGHT
import design.youcancallmeben.huewidget.core.PairReply
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import design.youcancallmeben.huewidget.core.SCHEDULES
import design.youcancallmeben.huewidget.core.TapResult
import design.youcancallmeben.huewidget.core.created
import design.youcancallmeben.huewidget.core.json
import design.youcancallmeben.huewidget.core.light
import design.youcancallmeben.huewidget.core.schedules
import design.youcancallmeben.huewidget.core.v1Error
import design.youcancallmeben.huewidget.core.v2
import design.youcancallmeben.huewidget.core.written
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import javax.net.SocketFactory

class RealGatewayTest {
    @get:Rule val bridge = FakeBridge()

    /** Another device, with its own certificate. */
    @get:Rule val stranger = FakeBridge()

    /** An address nothing answers on. */
    private val gone: String = MockWebServer().run {
        start()
        "127.0.0.1:$port".also { shutdown() }
    }

    private var saved: BridgeSession? = null
    private val saves = mutableListOf<BridgeSession>()
    private val failedHosts = mutableListOf<String>()
    private val lookups = mutableListOf<String>()
    private var foundAt: String? = null
    private var sockets: SocketFactory? = SocketFactory.getDefault()

    /** As storage must: only the address, and only for the same pairing. */
    private fun store(bridgeId: String, appKey: String, host: String) {
        val current = saved?.takeIf { it.bridgeId == bridgeId && it.appKey == appKey } ?: return
        saved = current.copy(host = host).also { saves += it }
    }

    private fun gateway(
        saveHost: suspend (String, String, String) -> Unit = { id, key, host -> store(id, key, host) },
    ) = RealGateway(
        load = { saved },
        saveHost = saveHost,
        find = { id, failed -> lookups += id; failedHosts += failed; foundAt },
        wifi = { sockets },
    )

    private fun pairedAt(host: String) {
        saved = bridge.session().copy(host = host)
    }

    private fun switchOff(gateway: RealGateway = gateway()) = runBlocking { gateway.setOn("g1", false) }

    @Test fun usesTheSavedAddressWithoutLookingAnythingUp() {
        pairedAt(bridge.host)
        bridge.on("PUT $LIGHT", written())

        assertEquals(Reply.Ok(Unit), switchOff())
        assertEquals(emptyList<String>(), lookups)
        assertEquals(emptyList<BridgeSession>(), saves)
    }

    @Test fun findsAMovedBridgeByItsIdAndRemembersTheNewAddress() {
        pairedAt(gone)
        foundAt = bridge.host
        bridge.on("PUT $LIGHT", written())

        assertEquals(Reply.Ok(Unit), switchOff())
        assertEquals(listOf("001788fffe000000"), lookups)
        assertEquals(listOf(gone), failedHosts)
        assertEquals(listOf("PUT $LIGHT"), bridge.requests)
        assertEquals(listOf(bridge.session()), saves)
    }

    @Test fun aBridgeThatIsNotFoundIsNoBridge() {
        pairedAt(gone)

        assertEquals(Reply.Refused(Reason.NO_BRIDGE), switchOff())
        assertEquals(1, lookups.size)
    }

    @Test fun aNewAddressThatDoesNotAnswerIsNotSavedOrTriedAgain() {
        pairedAt(gone)
        foundAt = gone.replace("127.0.0.1", "localhost")

        assertEquals(Reply.Refused(Reason.NO_BRIDGE), switchOff())
        assertEquals(1, lookups.size)
        assertEquals(emptyList<BridgeSession>(), saves)
    }

    @Test fun theSameAddressAgainIsNotRetried() {
        pairedAt(gone)
        foundAt = gone
        val counting = CountingSockets()
        sockets = counting

        assertEquals(Reply.Refused(Reason.NO_BRIDGE), switchOff())
        assertEquals(1, counting.created)
    }

    @Test fun theNewAddressMustShowThePinnedCertificate() {
        saved = bridge.session(certSha256 = "00".repeat(32)).copy(host = gone)
        foundAt = bridge.host

        assertEquals(Reply.Refused(Reason.PAIR_AGAIN), switchOff())
        assertEquals(emptyList<String>(), bridge.requests)
        assertEquals(emptyList<BridgeSession>(), saves)
    }

    @Test fun anotherDeviceAtTheOldAddressDoesNotStopTheBridgeBeingFound() {
        pairedAt(stranger.host)
        foundAt = bridge.host
        bridge.on("PUT $LIGHT", written())

        assertEquals(Reply.Ok(Unit), switchOff())
        assertEquals(emptyList<String>(), stranger.requests)
        assertEquals(listOf("PUT $LIGHT"), bridge.requests)
        assertEquals(listOf(bridge.session()), saves)
    }

    @Test fun aWrongCertificateWithNowhereElseToGoAsksToPairAgain() {
        pairedAt(stranger.host)

        assertEquals(Reply.Refused(Reason.PAIR_AGAIN), switchOff())
        assertEquals(1, lookups.size)
        assertEquals(emptyList<String>(), stranger.requests)
    }

    @Test fun aWrongCertificateAtBothAddressesAsksToPairAgain() {
        pairedAt(stranger.host)
        foundAt = "localhost:${stranger.server.port}"

        assertEquals(Reply.Refused(Reason.PAIR_AGAIN), switchOff())
        assertEquals(1, lookups.size)
        assertEquals(emptyList<String>(), stranger.requests)
        assertEquals(emptyList<BridgeSession>(), saves)
    }

    @Test fun aRejectedKeyOnTheTimerApiIsNotLookedUp() {
        pairedAt(bridge.host)
        bridge.on("GET $SCHEDULES", v1Error(1))

        assertEquals(Reply.Refused(Reason.PAIR_AGAIN), runBlocking { gateway().cancelOffTimer() })
        assertEquals(emptyList<String>(), lookups)
    }

    @Test fun nothingIsRepeatedAfterAnyOtherAnswer() {
        pairedAt(bridge.host)
        foundAt = "localhost:${bridge.server.port}"
        val answers = listOf(
            json("not json") to Reply.Unclear,
            json("{}", 401) to Reply.Refused(Reason.PAIR_AGAIN),
            v2(errors = """{"description":"no"}""") to Reply.Refused(Reason.FAILED),
        )
        for ((answer, reply) in answers) {
            bridge.on("PUT $LIGHT", answer)
            bridge.requests.clear()

            assertEquals(reply, switchOff())
            assertEquals(1, bridge.requests.size)
        }
        assertEquals(emptyList<String>(), lookups)
    }

    @Test fun aTapThatGotTooOldWhileLookingSendsNothingAtTheNewAddress() {
        pairedAt(gone)
        foundAt = bridge.host
        bridge.on("PUT /clip/v2/resource/scene/s1", written())

        val result = runBlocking {
            HueActions(gateway(), { 0L }).perform(HueTap.Scene("s1")) { lookups.isEmpty() }
        }

        assertEquals(TapResult.Refused(Reason.FAILED), result)
        assertEquals(1, lookups.size)
        assertEquals(emptyList<String>(), bridge.requests)
        assertEquals(emptyList<BridgeSession>(), saves)
    }

    @Test fun aReadFindsTheBridgeForTheChangeThatFollows() {
        pairedAt(gone)
        foundAt = bridge.host
        bridge.on("GET $LIGHT", light(on = true))
        bridge.on("PUT $LIGHT", written())

        val result = runBlocking { HueActions(gateway(), { 0L }).perform(HueTap.Room("g1")) { true } }

        assertEquals(TapResult.RoomNow(false), result)
        assertEquals(1, lookups.size)
        assertEquals(listOf("GET $LIGHT", "PUT $LIGHT"), bridge.requests)
    }

    @Test fun everyCallReachesTheBridge() {
        pairedAt(bridge.host)
        for (kind in listOf("room", "scene")) bridge.on("GET /clip/v2/resource/$kind", v2())
        bridge.on(
            "GET /clip/v2/resource/bridge_home",
            v2("""{"services":[{"rid":"g0","rtype":"grouped_light"}]}"""),
        )
        bridge.on("PUT /clip/v2/resource/scene/s1", written())
        bridge.on("GET $SCHEDULES", schedules())
        bridge.on("POST $SCHEDULES", created())

        runBlocking {
            gateway().setup()
            gateway().recall("s1")
            gateway().startOffTimer(30)
            gateway().cancelOffTimer()
        }

        assertEquals(
            listOf(
                "GET /clip/v2/resource/room",
                "GET /clip/v2/resource/scene",
                "GET /clip/v2/resource/bridge_home",
                "PUT /clip/v2/resource/scene/s1",
                "GET $SCHEDULES",
                "POST $SCHEDULES",
                "GET $SCHEDULES",
            ),
            bridge.requests,
        )
    }

    @Test fun aSaveThatFailsDoesNotHideThatTheLightsChanged() {
        pairedAt(gone)
        foundAt = bridge.host
        bridge.on("PUT $LIGHT", written())

        assertEquals(Reply.Ok(Unit), switchOff(gateway(saveHost = { _, _, _ -> throw IOException("full") })))
    }

    @Test fun aSlowRetryDoesNotOverwriteANewerPairing() {
        pairedAt(gone)
        val newer = bridge.session().copy(host = "192.0.2.1", appKey = "newer-key")
        bridge.on("PUT $LIGHT", written())
        val gateway = RealGateway(
            load = { saved },
            saveHost = { id, key, host -> store(id, key, host) },
            find = { _, _ -> saved = newer; bridge.host },
            wifi = { sockets },
        )

        switchOff(gateway)

        assertEquals(newer, saved)
    }

    @Test fun aTapDoesNotSendAfterThePairingChangesDuringDiscovery() {
        pairedAt(gone)
        bridge.on("PUT /clip/v2/resource/scene/s1", written())
        val gateway = RealGateway(
            load = { saved },
            saveHost = { id, key, host -> store(id, key, host) },
            find = { _, _ ->
                saved = stranger.session().copy(appKey = "replacement-key")
                bridge.host
            },
            wifi = { sockets },
        )

        val result = runBlocking {
            HueActions(gateway, { 0L }).perform(HueTap.Scene("s1")) { true }
        }

        assertEquals(TapResult.Refused(Reason.PAIR_AGAIN), result)
        assertEquals(emptyList<String>(), bridge.requests)
        assertEquals(emptyList<String>(), stranger.requests)
    }

    @Test fun aRoomTapCannotWriteThroughAReplacementSessionAfterReading() {
        pairedAt(bridge.host)
        val original = checkNotNull(saved)
        bridge.on("GET $LIGHT", light(on = true))
        stranger.on("PUT $LIGHT", written())
        val guard = TapGuard(original.tapFingerprint(), { true }, { true })

        val result = runBlocking {
            withContext(guard) {
                HueActions(gateway(), { 0L }).perform(HueTap.Room("g1")) {
                    saved = stranger.session()
                    true
                }
            }
        }

        assertEquals(TapResult.Refused(Reason.PAIR_AGAIN), result)
        assertEquals(listOf("GET $LIGHT"), bridge.requests)
        assertEquals(emptyList<String>(), stranger.requests)
    }

    @Test fun bothTriesUseTheWifiSockets() {
        pairedAt(gone)
        foundAt = bridge.host
        bridge.on("PUT $LIGHT", written())
        val counting = CountingSockets()
        sockets = counting

        switchOff()

        assertEquals(2, counting.created)
    }

    @Test fun withoutWifiThereIsNoBridge() {
        pairedAt(bridge.host)
        sockets = null

        assertEquals(Reply.Refused(Reason.NO_BRIDGE), switchOff())
        assertEquals(emptyList<String>(), lookups)
        assertEquals(emptyList<String>(), bridge.requests)
    }

    @Test fun withoutAPairingTheAnswerIsToConnect() {
        assertEquals(Reply.Refused(Reason.PAIR_AGAIN), switchOff())
        assertEquals(emptyList<String>(), lookups)
    }

    @Test fun pairingUsesTheWifiSockets() {
        bridge.on("GET /api/config", json("""{"bridgeid":"001788FFFE000000"}"""))
        bridge.on("POST /api", json("""[{"success":{"username":"$KEY"}}]"""))
        val counting = CountingSockets()

        val reply = runBlocking { pairOnWifi(bridge.host) { counting } }

        assertEquals(KEY, (reply as PairReply.Paired).session.appKey)
        assertEquals(1, counting.created)
    }

    @Test fun pairingWithoutWifiIsNoBridge() {
        assertEquals(
            PairReply.Failed(Reason.NO_BRIDGE),
            runBlocking { pairOnWifi(bridge.host) { null } },
        )
        assertEquals(emptyList<String>(), bridge.requests)
    }
}
