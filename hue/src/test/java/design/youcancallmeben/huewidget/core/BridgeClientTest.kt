package design.youcancallmeben.huewidget.core

import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.net.ConnectException
import java.util.concurrent.atomic.AtomicInteger

class BridgeClientTest {
    @get:Rule val bridge = FakeBridge()

    private val config = "GET /api/config"

    private fun pairNow() = runBlocking { pair(bridge.host) }

    @Test fun aWrongCertificateIsToldApartAndSendsNothing() {
        val client = BridgeClient(bridge.session(certSha256 = "00".repeat(32)))

        assertEquals(Reply.Refused(Reason.WRONG_CERTIFICATE), runBlocking { client.setOn("g1", false) })
        assertEquals(emptyList<String>(), bridge.requests)
    }

    @Test fun theSameBridgeAtAnotherAddressIsStillTrusted() {
        bridge.on("PUT $LIGHT", written())
        val moved = BridgeClient(bridge.session().copy(host = "localhost:${bridge.server.port}"))

        assertEquals(Reply.Ok(Unit), runBlocking { moved.setOn("g1", false) })
    }

    @Test fun unreachableBridgeIsNoBridge() {
        val closed = MockWebServer().apply { start() }
        val host = "127.0.0.1:${closed.port}"
        closed.shutdown()
        val client = BridgeClient(bridge.session().copy(host = host))

        assertEquals(Reply.Refused(Reason.NO_BRIDGE), runBlocking { client.setOn("g1", false) })
    }

    @Test fun rejectedKeyAsksToPairAgain() {
        for (code in listOf(401, 403)) {
            bridge.on("PUT $LIGHT", json("<html></html>", code))

            assertEquals(Reply.Refused(Reason.PAIR_AGAIN), runBlocking { bridge.client().setOn("g1", false) })
        }
    }

    @Test fun unknownKeyOnTheTimerApiAsksToPairAgain() {
        bridge.on("GET $SCHEDULES", v1Error(1))

        assertEquals(Reply.Refused(Reason.PAIR_AGAIN), runBlocking { bridge.client().cancelOffTimer() })
    }

    @Test fun unreadableAnswerToAChangeIsUnclear() {
        bridge.on("PUT $LIGHT", json("not json"))

        assertEquals(Reply.Unclear, runBlocking { bridge.client().setOn("g1", false) })
    }

    @Test fun v2MutationRequiresAValidConfirmationOfTheTarget() {
        for (body in listOf(
            """{"errors":[]}""",
            """{"errors":[],"data":[]}""",
            """{"errors":[],"data":[null]}""",
            """{"errors":[],"data":[{"rid":"g1"}]}""",
            """{"errors":[],"data":[{"rid":"other","rtype":"grouped_light"}]}""",
            """{"errors":{},"data":[{"rid":"g1","rtype":"grouped_light"}]}""",
            """{"errors":[null],"data":[]}""",
        )) {
            bridge.on("PUT $LIGHT", json(body))
            assertEquals(body, Reply.Unclear, runBlocking { bridge.client().setOn("g1", false) })
        }
    }

    @Test fun timerCreationRequiresAnAssignedId() {
        bridge.on("GET $SCHEDULES", schedules())
        for (success in listOf("null", "true", "{}", """{"id":""}""")) {
            bridge.on("POST $SCHEDULES", json("""[{"success":$success}]"""))
            assertEquals(success, Reply.Unclear, runBlocking { bridge.client().startOffTimer(300) })
        }
    }

    @Test fun timerRemovalAcceptsConfirmationWithOrWithoutAFullStop() {
        bridge.on("GET $SCHEDULES", schedules("2" to "hue-widget-off"))
        for (ending in listOf("", ".")) {
            bridge.on("DELETE $SCHEDULES/2", json("""[{"success":"/schedules/2 deleted$ending"}]"""))
            assertEquals(Reply.Ok(Unit), runBlocking { bridge.client().cancelOffTimer() })
        }
    }

    @Test fun timerRemovalRequiresConfirmationOfTheDeletedSchedule() {
        bridge.on("GET $SCHEDULES", schedules("2" to "hue-widget-off"))
        for (body in listOf(
            """[{"success":{}}]""",
            """[{"success":"/schedules/5 deleted"}]""",
            """[{"success":"/schedules/5 deleted."}]""",
            """[{"success":"/schedules/2 deleted.."}]""",
            """[{"success":"/schedules/2 deleted something else"}]""",
            """[{"success":"/schedules/2 deleted"},{"error":{}}]""",
        )) {
            bridge.on("DELETE $SCHEDULES/2", json(body))
            assertEquals(body, Reply.Unclear, runBlocking { bridge.client().cancelOffTimer() })
        }
    }

    @Test fun timerOperationDoesNotInviteRelocationAfterADeleteWasSent() {
        bridge.server.protocols = listOf(Protocol.HTTP_1_1)
        for (start in listOf(false, true)) {
            bridge.on("GET $SCHEDULES", if (start) {
                schedules("2" to "hue-widget-off")
            } else {
                schedules("2" to "hue-widget-off", "5" to "hue-widget-off")
            })
            bridge.on("DELETE $SCHEDULES/2", deleted("2").addHeader("Connection", "close"))
            val connections = AtomicInteger()
            val sockets = CountingSockets { if (connections.incrementAndGet() > 1) throw ConnectException() }
            val client = BridgeClient(bridge.session(), sockets)

            val result = runBlocking {
                if (start) client.startOffTimer(300) else client.cancelOffTimer()
            }

            assertEquals(2, connections.get())
            assertEquals(Reply.Unclear, result)
        }
        assertEquals(
            listOf("GET $SCHEDULES", "DELETE $SCHEDULES/2", "GET $SCHEDULES", "DELETE $SCHEDULES/2"),
            bridge.requests,
        )
    }

    @Test fun errorsAlongsideDataMayBePartlyAppliedSoAreUnclear() {
        for (code in listOf(200, 207)) {
            bridge.on(
                "PUT $LIGHT",
                v2("""{"rid":"g1","rtype":"grouped_light"}""", errors = """{"description":"no power"}""", code = code),
            )

            assertEquals("HTTP $code", Reply.Unclear, runBlocking { bridge.client().setOn("g1", false) })
        }
    }

    @Test fun aServerErrorCarryingDataMayBePartlyAppliedSoIsUnclear() {
        for (code in listOf(400, 500, 503)) {
            bridge.on(
                "PUT $LIGHT",
                v2("""{"rid":"g1","rtype":"grouped_light"}""", errors = """{"description":"no power"}""", code = code),
            )

            assertEquals("HTTP $code", Reply.Unclear, runBlocking { bridge.client().setOn("g1", false) })
        }
    }

    @Test fun aRejectionCarryingDataIsUnclearWhateverTheStatus() {
        bridge.on("GET $SCHEDULES", schedules())
        for (code in listOf(401, 403)) {
            bridge.on("PUT $LIGHT", v2("""{"rid":"g1","rtype":"grouped_light"}""", errors = """{"description":"no"}""", code = code))
            bridge.on("POST $SCHEDULES", json("""[{"success":{"id":"9"}},{"error":{"type":1}}]""", code))

            assertEquals("HTTP $code", Reply.Unclear, runBlocking { bridge.client().setOn("g1", false) })
            assertEquals("HTTP $code", Reply.Unclear, runBlocking { bridge.client().startOffTimer(300) })
        }
    }

    @Test fun aListWithAnUnreadableScheduleNameIsNoConfirmation() {
        for (entry in listOf("""{"status":"enabled"}""", """{"name":7}""", "null")) {
            bridge.on("GET $SCHEDULES", json("""{"2":$entry}"""))
            bridge.on("POST $SCHEDULES", created())

            assertEquals(entry, Reply.Refused(Reason.FAILED), runBlocking { bridge.client().cancelOffTimer() })
            assertEquals(entry, Reply.Refused(Reason.FAILED), runBlocking { bridge.client().startOffTimer(300) })
        }
        assertEquals(0, bridge.count("POST"))
    }

    @Test fun ourTimerIsStillRemovedFromAListWithAnUnreadableName() {
        bridge.on("GET $SCHEDULES", json("""{"2":{"name":"hue-widget-off"},"5":{}}"""))
        bridge.on("DELETE $SCHEDULES/2", deleted("2"))
        bridge.on("POST $SCHEDULES", created())

        assertEquals(Reply.Unclear, runBlocking { bridge.client().cancelOffTimer() })
        assertEquals(Reply.Unclear, runBlocking { bridge.client().startOffTimer(300) })
        assertEquals(2, bridge.count("DELETE"))
        assertEquals(0, bridge.count("POST"))
    }

    @Test fun theStateOfAnotherLightIsNoAnswer() {
        for (id in listOf(""""id":"other",""", "")) {
            bridge.on("GET $LIGHT", v2("""{$id"type":"grouped_light","on":{"on":true}}"""))

            assertEquals(id, Reply.Unclear, runBlocking { bridge.client().isOn("g1") })
        }
    }

    @Test fun errorsWithoutDataAreRefused() {
        val errors = """"errors":[{"description":"no"}]"""
        for (code in listOf(200, 207)) {
            for (body in listOf("""{$errors,"data":[]}""", "{$errors}")) {
                bridge.on("PUT $LIGHT", json(body, code))

                assertEquals(
                    "HTTP $code $body",
                    Reply.Refused(Reason.FAILED),
                    runBlocking { bridge.client().setOn("g1", false) },
                )
            }
        }
    }

    @Test fun theClientConnectsThroughTheGivenSockets() {
        bridge.on("PUT $LIGHT", written())
        val sockets = CountingSockets()

        assertEquals(Reply.Ok(Unit), runBlocking { BridgeClient(bridge.session(), sockets).setOn("g1", false) })
        assertEquals(1, sockets.created)
    }

    @Test fun theCertificatePinAppliesOnGivenSocketsToo() {
        val sockets = CountingSockets()
        val client = BridgeClient(bridge.session(certSha256 = "00".repeat(32)), sockets)

        assertEquals(Reply.Refused(Reason.WRONG_CERTIFICATE), runBlocking { client.setOn("g1", false) })
        assertEquals(1, sockets.created)
        assertEquals(emptyList<String>(), bridge.requests)
    }

    @Test fun pairingConnectsThroughTheGivenSockets() {
        bridge.on(config, json("""{"bridgeid":"001788FFFE000000"}"""))
        bridge.on("POST /api", json("""[{"success":{"username":"$KEY"}}]"""))
        val sockets = CountingSockets()

        val reply = runBlocking { pair(bridge.host, sockets) }

        assertEquals(bridge.fingerprint, (reply as PairReply.Paired).session.certSha256)
        assertEquals(1, sockets.created)
    }

    @Test fun setupReadsRoomsScenesAndAllLights() {
        bridge.on(
            "GET /clip/v2/resource/room",
            v2(
                """{"id":"r1","metadata":{"name":"Bedroom"},"services":[{"rid":"g1","rtype":"grouped_light"}]},""" +
                    """{"id":"r2","metadata":{"name":"Empty"},"services":[]}""",
            ),
        )
        bridge.on(
            "GET /clip/v2/resource/scene",
            v2(
                """{"id":"s1","metadata":{"name":"Low"},"group":{"rid":"r1","rtype":"room"}},""" +
                    """{"id":"s2","metadata":{"name":"Zoned"},"group":{"rid":"z1","rtype":"zone"}}""",
            ),
        )
        bridge.on(
            "GET /clip/v2/resource/bridge_home",
            v2("""{"id":"h1","services":[{"rid":"g0","rtype":"grouped_light"}]}"""),
        )

        assertEquals(
            Reply.Ok(BridgeSetup(listOf(Room("r1", "Bedroom", "g1")), listOf(Scene("s1", "Low", "r1")), "g0")),
            runBlocking { bridge.client().setup() },
        )
    }

    @Test fun pairingRemembersTheBridgeIdAndCertificate() {
        bridge.on(config, json("""{"bridgeid":"001788FFFE000000"}"""))
        bridge.on("POST /api", json("""[{"success":{"username":"$KEY"}}]"""))

        assertEquals(
            PairReply.Paired(BridgeSession("001788FFFE000000", bridge.host, KEY, bridge.fingerprint)),
            pairNow(),
        )
        assertEquals("""{"devicetype":"hue_widget#android"}""", bridge.body("POST /api"))
    }

    @Test fun pairingBeforeTheButtonIsPressed() {
        bridge.on(config, json("""{"bridgeid":"001788FFFE000000"}"""))
        bridge.on("POST /api", v1Error(101))

        assertEquals(PairReply.PressButton, pairNow())
    }

    @Test fun pairingWithAnotherBridgeErrorFails() {
        bridge.on(config, json("""{"bridgeid":"001788FFFE000000"}"""))
        bridge.on("POST /api", v1Error(901))

        assertEquals(PairReply.Failed(Reason.FAILED), pairNow())
    }

    @Test fun pairingWithNothingThereIsNoBridge() {
        val closed = MockWebServer().apply { start() }
        val host = "127.0.0.1:${closed.port}"
        closed.shutdown()

        assertEquals(PairReply.Failed(Reason.NO_BRIDGE), runBlocking { pair(host) })
    }
}
