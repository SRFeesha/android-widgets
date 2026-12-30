package design.youcancallmeben.huewidget.core

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/** The tap rules, against a fake Bridge over TLS. */
class HueActionsTest {
    @get:Rule val bridge = FakeBridge()

    private fun tap(
        tap: HueTap,
        client: HueGateway = bridge.client(),
        mayStillSend: () -> Boolean = { true },
    ) = runBlocking { HueActions(client, { 1_000L }).perform(tap, mayStillSend) }

    private val room = HueTap.Room("g1")

    @Test fun roomOffTurnsOn() {
        bridge.on("GET $LIGHT", light(on = false))
        bridge.on("PUT $LIGHT", written())

        assertEquals(TapResult.RoomNow(true), tap(room))
        assertEquals(listOf("GET $LIGHT", "PUT $LIGHT"), bridge.requests)
        assertEquals("""{"on":{"on":true}}""", bridge.body("PUT $LIGHT"))
        assertEquals(listOf(KEY, KEY), bridge.keys)
    }

    @Test fun roomOnTurnsOff() {
        bridge.on("GET $LIGHT", light(on = true))
        bridge.on("PUT $LIGHT", written())

        assertEquals(TapResult.RoomNow(false), tap(room))
        assertEquals("""{"on":{"on":false}}""", bridge.body("PUT $LIGHT"))
    }

    @Test fun roomPartlyOnTurnsEverythingOff() {
        // The Bridge reports a grouped light as on when any of its lights is on.
        bridge.on("GET $LIGHT", v2("""{"id":"g1","on":{"on":true},"dimming":{"brightness":3.0}}"""))
        bridge.on("PUT $LIGHT", written())

        assertEquals(TapResult.RoomNow(false), tap(room))
        assertEquals("""{"on":{"on":false}}""", bridge.body("PUT $LIGHT"))
    }

    @Test fun failedReadSendsNothing() {
        bridge.on("GET $LIGHT", noReply())

        assertEquals(TapResult.Refused(Reason.FAILED), tap(room, bridge.client(timeoutMillis = 300)))
        assertEquals(0, bridge.count("PUT"))
    }

    @Test fun tooLateAfterTheReadSendsNothing() {
        bridge.on("GET $LIGHT", light(on = false))

        val result = tap(room, mayStillSend = { bridge.requests.isEmpty() })

        assertEquals(TapResult.Refused(Reason.FAILED), result)
        assertEquals(listOf("GET $LIGHT"), bridge.requests)
    }

    @Test fun errorsInsideA200AreAFailure() {
        bridge.on("GET $LIGHT", light(on = false))
        bridge.on("PUT $LIGHT", v2(errors = """{"description":"no"}"""))

        assertEquals(TapResult.Refused(Reason.FAILED), tap(room))
    }

    @Test fun timeoutAfterThePutIsUnclearAndSentOnce() {
        bridge.on("GET $LIGHT", light(on = false))
        bridge.on("PUT $LIGHT", noReply())

        assertEquals(TapResult.Unclear, tap(room, bridge.client(timeoutMillis = 500)))
        assertEquals(1, bridge.count("PUT"))
    }

    @Test fun busyBridgeAskingForARetryIsNotSentAgain() {
        bridge.on("GET $LIGHT", light(on = false))
        bridge.on("PUT $LIGHT", MockResponse().setResponseCode(503).addHeader("Retry-After", "0"), written())

        assertEquals(TapResult.Unclear, tap(room))
        assertEquals(1, bridge.count("PUT"))
    }

    @Test fun redirectIsNotFollowed() {
        bridge.on("GET $LIGHT", light(on = false))
        bridge.on("PUT $LIGHT", MockResponse().setResponseCode(307).addHeader("Location", "/elsewhere"))

        assertEquals(TapResult.Unclear, tap(room))
        assertEquals(listOf("GET $LIGHT", "PUT $LIGHT"), bridge.requests)
    }

    @Test fun sceneIsRecalled() {
        bridge.on("PUT /clip/v2/resource/scene/s1", v2("""{"rid":"s1","rtype":"scene"}"""))

        assertEquals(TapResult.SceneSet, tap(HueTap.Scene("s1")))
        assertEquals("""{"recall":{"action":"active"}}""", bridge.body("PUT /clip/v2/resource/scene/s1"))
        assertEquals(1, bridge.requests.size)
    }

    @Test fun tooLateSendsNoScene() {
        assertEquals(TapResult.Refused(Reason.FAILED), tap(HueTap.Scene("s1"), mayStillSend = { false }))
        assertEquals(emptyList<String>(), bridge.requests)
    }

    @Test fun expiryWhileConnectingSendsNoRequestAfterTls() {
        bridge.on("PUT /clip/v2/resource/scene/s1", v2("""{"rid":"s1","rtype":"scene"}"""))
        val elapsed = AtomicLong(19_000)
        val sockets = CountingSockets { elapsed.addAndGet(2_000) }
        val client = BridgeClient(bridge.session(), sockets)

        val result = tap(HueTap.Scene("s1"), client) { elapsed.get() <= 20_000 }

        assertEquals(1, sockets.created)
        assertEquals(TapResult.Refused(Reason.FAILED), result)
        assertEquals(emptyList<String>(), bridge.requests)
    }

    @Test fun allOffTurnsTheLightsOffBeforeCancellingTheTimer() {
        bridge.on("PUT $LIGHT", written())
        bridge.on("GET $SCHEDULES", schedules("3" to "hue-widget-off"))
        bridge.on("DELETE $SCHEDULES/3", deleted("3"))

        assertEquals(TapResult.AllOff(timerGone = true), tap(HueTap.AllOff("g1")))
        assertEquals(listOf("PUT $LIGHT", "GET $SCHEDULES", "DELETE $SCHEDULES/3"), bridge.requests)
        assertEquals("""{"on":{"on":false}}""", bridge.body("PUT $LIGHT"))
    }

    @Test fun allOffSucceedsWhenTheTimerCannotBeCancelled() {
        bridge.on("PUT $LIGHT", written())
        bridge.on("GET $SCHEDULES", json("broken", 500))

        assertEquals(TapResult.AllOff(timerGone = false), tap(HueTap.AllOff("g1")))
        assertEquals("PUT $LIGHT", bridge.requests.first())
    }

    @Test fun allOffWithNoTimerOfOursReportsItGone() {
        bridge.on("PUT $LIGHT", written())
        bridge.on("GET $SCHEDULES", schedules("1" to "Wake up"))

        assertEquals(TapResult.AllOff(timerGone = true), tap(HueTap.AllOff("g1")))
    }

    @Test fun allOffLeavesTheTimerWhenTheTapExpiresAfterListingSchedules() {
        bridge.on("PUT $LIGHT", written())
        bridge.on("GET $SCHEDULES", schedules("3" to "hue-widget-off"))
        bridge.on("DELETE $SCHEDULES/3", deleted("3"))

        val result = tap(HueTap.AllOff("g1"), mayStillSend = { "GET $SCHEDULES" !in bridge.requests })

        assertEquals(TapResult.AllOff(timerGone = false), result)
        assertEquals(listOf("PUT $LIGHT", "GET $SCHEDULES"), bridge.requests)
    }

    @Test fun timerStartReplacesOursAndLeavesOtherSchedulesAlone() {
        bridge.on("GET $SCHEDULES", schedules("1" to "Wake up", "2" to "hue-widget-off", "3" to "hue-widget-test"))
        bridge.on("DELETE $SCHEDULES/2", deleted("2"))
        bridge.on("POST $SCHEDULES", created())

        assertEquals(TapResult.TimerSet(301_000L), tap(HueTap.Timer(running = false)))
        assertEquals(listOf("GET $SCHEDULES", "DELETE $SCHEDULES/2", "POST $SCHEDULES"), bridge.requests)
        assertEquals(
            """{"name":"hue-widget-off","localtime":"PT00:05:00","autodelete":true,""" +
                """"command":{"address":"/api/$KEY/groups/0/action","method":"PUT","body":{"on":false}}}""",
            bridge.body("POST $SCHEDULES"),
        )
    }

    @Test fun theTimerLengthCanBeSet() {
        bridge.on("GET $SCHEDULES", schedules())
        bridge.on("POST $SCHEDULES", created())
        val actions = HueActions(bridge.client(), { 1_000L }, timerSeconds = 30)

        assertEquals(
            TapResult.TimerSet(31_000L),
            runBlocking { actions.perform(HueTap.Timer(running = false)) { true } },
        )
        assertTrue(bridge.body("POST $SCHEDULES").contains(""""localtime":"PT00:00:30""""))
    }

    @Test fun theTimerFormatIgnoresThePhonesLanguage() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("ar-EG-u-nu-arab"))
        try {
            bridge.on("GET $SCHEDULES", schedules())
            bridge.on("POST $SCHEDULES", created())
            tap(HueTap.Timer(running = false))
            assertTrue(bridge.body("POST $SCHEDULES").contains(""""localtime":"PT00:05:00""""))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun timerIsNotCreatedWhenAnOldOneStays() {
        bridge.on("GET $SCHEDULES", schedules("2" to "hue-widget-off"))
        bridge.on("DELETE $SCHEDULES/2", v1Error(901))

        assertEquals(TapResult.Refused(Reason.FAILED), tap(HueTap.Timer(running = false)))
        assertEquals(0, bridge.count("POST"))
    }

    @Test fun oldTimerThatJustFiredDoesNotBlockANewOne() {
        bridge.on("GET $SCHEDULES", schedules("2" to "hue-widget-off"))
        bridge.on("DELETE $SCHEDULES/2", v1Error(3))
        bridge.on("POST $SCHEDULES", created())

        assertEquals(TapResult.TimerSet(301_000L), tap(HueTap.Timer(running = false)))
    }

    @Test fun lostReplyWhenStartingTheTimerIsUnclearAndSentOnce() {
        bridge.on("GET $SCHEDULES", schedules())
        bridge.on("POST $SCHEDULES", noReply())

        assertEquals(TapResult.Unclear, tap(HueTap.Timer(running = false), bridge.client(timeoutMillis = 500)))
        assertEquals(1, bridge.count("POST"))
    }

    @Test fun timerTapTooLateAfterTheReadCreatesNothing() {
        bridge.on("GET $SCHEDULES", schedules())

        val result = tap(HueTap.Timer(running = false), mayStillSend = { bridge.requests.isEmpty() })

        assertEquals(TapResult.Refused(Reason.FAILED), result)
        assertEquals(listOf("GET $SCHEDULES"), bridge.requests)
    }

    @Test fun timerCancelDeletesAllOfOurs() {
        bridge.on("GET $SCHEDULES", schedules("2" to "hue-widget-off", "4" to "Wake up", "5" to "hue-widget-off"))
        bridge.on("DELETE $SCHEDULES/2", deleted("2"))
        bridge.on("DELETE $SCHEDULES/5", deleted("5"))

        assertEquals(TapResult.TimerCancelled, tap(HueTap.Timer(running = true)))
        assertEquals(listOf("GET $SCHEDULES", "DELETE $SCHEDULES/2", "DELETE $SCHEDULES/5"), bridge.requests)
    }

    @Test fun timerCancelTriesEveryOneOfOursAndReportsAFailure() {
        bridge.on("GET $SCHEDULES", schedules("2" to "hue-widget-off", "5" to "hue-widget-off"))
        bridge.on("DELETE $SCHEDULES/2", v1Error(901))
        bridge.on("DELETE $SCHEDULES/5", deleted("5"))

        assertEquals(TapResult.Refused(Reason.FAILED), tap(HueTap.Timer(running = true)))
        assertEquals(2, bridge.count("DELETE"))
    }

    @Test fun busyBridgeAskingForARetryDoesNotGetASecondDelete() {
        bridge.on("GET $SCHEDULES", schedules("2" to "hue-widget-off"))
        bridge.on(
            "DELETE $SCHEDULES/2",
            MockResponse().setResponseCode(503).addHeader("Retry-After", "0"),
            deleted("2"),
        )

        assertEquals(TapResult.Unclear, tap(HueTap.Timer(running = true)))
        assertEquals(1, bridge.count("DELETE"))
    }

    @Test fun timerCancelWithAFailedReadIsRefused() {
        bridge.on("GET $SCHEDULES", noReply())

        val result = tap(HueTap.Timer(running = true), bridge.client(timeoutMillis = 300))

        assertEquals(TapResult.Refused(Reason.FAILED), result)
    }

    private val dim = HueTap.Dim("r1")

    private fun lamp(id: String, on: Boolean, brightness: Double, device: String = "d-$id", min: Double = 2.0) =
        """{"id":"$id","owner":{"rid":"$device","rtype":"device"},"on":{"on":$on},""" +
            """"dimming":{"brightness":$brightness,"min_dim_level":$min}}"""

    private fun dimRoom(vararg lamps: String, devices: List<String> = listOf("d-a", "d-b", "d-c")) {
        connectivity()
        val children = devices.joinToString(",") { """{"rid":"$it","rtype":"device"}""" }
        bridge.on("GET /clip/v2/resource/room/r1", v2("""{"id":"r1","children":[$children]}"""))
        bridge.on("GET /clip/v2/resource/light", v2(lamps.joinToString(",")))
        for (id in listOf("a", "b", "c", "x")) {
            bridge.on("PUT /clip/v2/resource/light/$id", v2("""{"rid":"$id","rtype":"light"}"""))
        }
    }

    private fun connectivity(vararg statusByDevice: Pair<String, String>) = bridge.on(
        "GET /clip/v2/resource/zigbee_connectivity",
        v2(statusByDevice.joinToString(",") { (device, status) ->
            """{"id":"z-$device","owner":{"rid":"$device","rtype":"device"},"status":"$status"}"""
        }),
    )

    private fun sent(id: String) = bridge.body("PUT /clip/v2/resource/light/$id")

    @Test fun dimScalesEveryLitLightOfTheRoomByTheSameFactor() {
        dimRoom(lamp("a", true, 80.0), lamp("b", true, 40.0), lamp("c", false, 90.0), lamp("x", true, 100.0))

        assertEquals(TapResult.Dimmed(25), tap(dim))
        assertEquals(2, bridge.count("PUT"))
        assertEquals("""{"dimming":{"brightness":25.0}}""", sent("a"))
        assertEquals("""{"dimming":{"brightness":12.5}}""", sent("b"))
    }

    @Test fun dimStepsThroughTheLevelsAndStartsOverFromAnyOtherOne() {
        for ((from, to) in listOf(25.3 to 50, 49.8 to 75, 75.0 to 25, 60.0 to 25, 10.0 to 25)) {
            dimRoom(lamp("a", true, from))
            assertEquals("from $from", TapResult.Dimmed(to), tap(dim))
        }
    }

    @Test fun dimNeverGoesBelowALightsMinimum() {
        dimRoom(lamp("a", true, 100.0), lamp("b", true, 6.0, min = 5.0))

        tap(dim)

        assertEquals("""{"dimming":{"brightness":5.0}}""", sent("b"))
    }

    @Test fun dimWritesALightListedTwiceOnce() {
        dimRoom(lamp("a", true, 80.0), lamp("a", true, 80.0), lamp("b", true, 40.0))

        assertEquals(TapResult.Dimmed(25), tap(dim))
        assertEquals(2, bridge.count("PUT"))
    }

    @Test fun dimUsesNoOtherRoomsDevices() {
        dimRoom(lamp("a", true, 80.0))
        for (id in listOf(""""id":"r2",""", "")) {
            bridge.on("GET /clip/v2/resource/room/r1", v2("""{$id"children":[{"rid":"d-a","rtype":"device"}]}"""))

            assertEquals(TapResult.Refused(Reason.FAILED), tap(dim))
        }
        assertEquals(0, bridge.count("PUT"))
    }

    @Test fun dimSendsNothingWhenNothingIsLit() {
        dimRoom(lamp("a", false, 80.0), lamp("x", true, 100.0))

        assertEquals(TapResult.NothingToDim, tap(dim))
        assertEquals(0, bridge.count("PUT"))
    }

    @Test fun dimLeavesOutLightsTheBridgeCannotReach() {
        dimRoom(lamp("a", true, 100.0), lamp("b", true, 40.0), lamp("c", true, 40.0))
        connectivity("d-a" to "disconnected", "d-b" to "connected", "d-c" to "connectivity_issue")

        assertEquals(TapResult.Dimmed(25), tap(dim))
        assertEquals(1, bridge.count("PUT"))
        assertEquals("""{"dimming":{"brightness":25.0}}""", sent("b"))
    }

    @Test fun dimStopsAtTheFirstFailureAndIsUnsureOnceALightChanged() {
        dimRoom(lamp("a", true, 80.0), lamp("b", true, 40.0), lamp("c", true, 40.0))
        bridge.on("PUT /clip/v2/resource/light/b", v2(errors = """{"description":"no"}"""))

        assertEquals(TapResult.Unclear, tap(dim))
        assertEquals(2, bridge.count("PUT"))
    }

    @Test fun dimRefusedOnTheFirstLightIsAPlainFailure() {
        dimRoom(lamp("a", true, 80.0), lamp("b", true, 40.0))
        bridge.on("PUT /clip/v2/resource/light/a", v2(errors = """{"description":"no"}"""))

        assertEquals(TapResult.Refused(Reason.FAILED), tap(dim))
        assertEquals(1, bridge.count("PUT"))
    }

    @Test fun dimChecksTheDeadlineBeforeEveryLight() {
        dimRoom(lamp("a", true, 80.0), lamp("b", true, 40.0))

        val result = tap(dim, mayStillSend = { bridge.count("PUT") == 0 })

        assertEquals(TapResult.Unclear, result)
        assertEquals(1, bridge.count("PUT"))
    }
}
