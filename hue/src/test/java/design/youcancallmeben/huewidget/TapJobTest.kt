package design.youcancallmeben.huewidget

import android.app.Application
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkInfo
import androidx.work.await
import androidx.work.testing.TestListenableWorkerBuilder
import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.huewidget.core.Light
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class TapJobTest {
    private lateinit var f: HueFixture

    @Before fun init() {
        f = HueFixture()
        runBlocking { f.setUp() }
    }

    private fun renderedTarget(state: HueState, keyId: String): String =
        state.tapTarget(keyId, f.now, state.fixtureTapConnection())?.fingerprint ?: "unbound"

    /** The job a tap made now would queue. */
    private suspend fun request(keyId: String) =
        tapRequest(tapKeyFingerprint(keyId), f.now, f.elapsed, f.boot, renderedTarget(f.store.current(), keyId), SessionStore.changes.value)

    private suspend fun tapRendered(keyId: String, rendered: HueState? = null) =
        tapHue(f.context, tapKeyFingerprint(keyId), renderedTarget(rendered ?: f.store.current(), keyId), SessionStore.changes.value)

    private suspend fun run(request: OneTimeWorkRequest, attempt: Int = 0) =
        TestListenableWorkerBuilder<TapJob>(f.context)
            .setId(request.id)
            .setInputData(request.workSpec.input)
            .setRunAttemptCount(attempt) // the builder would default to a rerun
            .build()
            .doWork()

    private suspend fun tap(keyId: String) {
        assertEquals(ListenableWorker.Result.success(), run(request(keyId)))
    }

    private suspend fun shown(keyId: String) = f.store.current().keys[keyId]?.let { it.kind to it.text }
    private val checkLights = KeyKind.FAILED to "Check lights"

    @Test fun aRoomThatIsOffTurnsOn() = runBlocking {
        tap("room:bed")
        assertEquals(listOf("set g-bed true"), f.gateway.changes)
        assertEquals(KeyKind.DONE to "On", shown("room:bed"))
        assertEquals(mapOf("bed" to true), f.store.current().roomsOn)
        assertEquals(1, f.repaints)
    }

    @Test fun aRoomThatIsOnTurnsOff() = runBlocking {
        f.gateway.read = { Reply.Ok(true) }
        tap("room:top")
        assertEquals(listOf("set g-top false"), f.gateway.changes)
        assertEquals(KeyKind.DONE to "Off", shown("room:top"))
        assertEquals(mapOf("top" to false), f.store.current().roomsOn)
    }

    @Test fun aDimTapSaysTheNewLevel() = runBlocking {
        f.gateway.lamps = listOf(Light("l1", on = true, brightness = 80.0, minBrightness = null))
        tap("dim:top")
        assertEquals(listOf("dim l1 25.0"), f.gateway.changes)
        assertEquals(KeyKind.DONE to "25%", shown("dim:top"))
        assertEquals(mapOf("top" to true), f.store.current().roomsOn)
    }

    @Test fun dimmingADarkRoomSaysOffAndSendsNothing() = runBlocking {
        f.gateway.lamps = listOf(Light("l1", on = false, brightness = 80.0, minBrightness = null))
        tap("dim:top")
        assertEquals(emptyList<String>(), f.gateway.changes)
        assertEquals(KeyKind.DONE to "Off", shown("dim:top"))
    }

    @Test fun aSceneMarksItsRoomOn() = runBlocking {
        tap("scene:film")
        assertEquals(listOf("recall s-film"), f.gateway.changes)
        assertEquals(KeyKind.DONE to "Set", shown("scene:film"))
        assertEquals(mapOf("top" to true), f.store.current().roomsOn)
    }

    @Test fun allOffMarksBothRoomsOffAndForgetsTheTimer() = runBlocking {
        f.setUp { it.copy(roomsOn = mapOf("bed" to true, "top" to true), offAtMillis = f.now + 60_000) }
        tap("alloff")
        assertEquals(listOf("set g-all false", "cancel"), f.gateway.changes)
        assertEquals(KeyKind.DONE to "Off", shown("alloff"))
        assertEquals(mapOf("bed" to false, "top" to false), f.store.current().roomsOn)
        assertNull(f.store.current().offAtMillis)
    }

    @Test fun startingTheTimerSaysWhenTheLightsGoOff() = runBlocking {
        val before = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        try {
            f.now = 23 * 3_600_000L + 40 * 60_000L
            tap("timer")
            assertEquals(listOf("start 300"), f.gateway.changes)
            assertEquals(KeyKind.DONE to "Off at 23:45", shown("timer"))
            assertEquals(f.now + 300_000, f.store.current().offAtMillis)
        } finally {
            TimeZone.setDefault(before)
        }
    }

    @Test fun tappingARunningTimerCancelsIt() = runBlocking {
        f.setUp { it.copy(offAtMillis = f.now + 60_000) }
        tap("timer")
        assertEquals(listOf("cancel"), f.gateway.changes)
        assertEquals(KeyKind.DONE to "Cancelled", shown("timer"))
        assertNull(f.store.current().offAtMillis)
    }

    @Test fun aTimerTapForAnotherCountdownSendsNothing() = runBlocking {
        val first = f.now + 60_000
        for ((tappedWith, nowRunning) in listOf<Pair<Long?, Long?>>(
            first to null, // ran out: must not start a new one
            null to first, // one is running by now: must not cancel it
            first to first + 1, // another countdown: must not cancel that one
        )) {
            f.setUp { it.copy(offAtMillis = tappedWith, keys = emptyMap()) }
            val request = request("timer")
            f.setUp {
                it.copy(offAtMillis = nowRunning, keys = mapOf("timer" to KeyEvent(KeyKind.SENDING, "", f.now)))
            }
            run(request)
            assertTrue(f.gateway.changes.isEmpty())
            assertNull(shown("timer"))
            assertEquals(nowRunning, f.store.current().offAtMillis)
        }
    }

    @Test fun allOffKeepsOfferingToCancelATimerItCouldNotCancel() = runBlocking {
        val offAt = f.now + 60_000
        f.setUp { it.copy(offAtMillis = offAt) }
        f.gateway.answer = { if (it == "cancel") Reply.Refused(Reason.FAILED) else Reply.Ok(Unit) }
        tap("alloff")
        assertEquals(KeyKind.DONE to "Off", shown("alloff"))
        assertEquals(mapOf("bed" to false, "top" to false), f.store.current().roomsOn)
        assertEquals(offAt, f.store.current().offAtMillis)
    }

    @Test fun aCountdownStartedWhileAllOffRanSurvives() = runBlocking {
        f.setUp { it.copy(offAtMillis = f.now + 60_000) }
        val newer = f.now + 300_000
        f.gateway.answer = { if (it == "cancel") f.store.update { s -> s.copy(offAtMillis = newer) }; Reply.Ok(Unit) }
        tap("alloff")
        assertEquals(newer, f.store.current().offAtMillis)
    }

    @Test fun aTapCountsAsAChangeToItsRoomsAlsoWhenUnclear() = runBlocking {
        tap("room:bed")
        assertEquals(mapOf("bed" to 1), f.store.current().roomTaps)
        f.gateway.answer = { Reply.Unclear }
        tap("scene:film")
        assertEquals(mapOf("bed" to 1, "top" to 1), f.store.current().roomTaps)
        tap("alloff")
        assertEquals(mapOf("bed" to 2, "top" to 2), f.store.current().roomTaps)
        f.gateway.answer = { Reply.Refused(Reason.FAILED) }
        tap("room:bed")
        assertEquals(mapOf("bed" to 2, "top" to 2), f.store.current().roomTaps)
    }

    @Test fun aSceneKeyWithoutAUsableSceneQueuesNothingAndChangesNothing() = runBlocking {
        val before = f.store.current()
        for (keyId in listOf("scene:gaming", "scene:chill", "scene:productivity", "scene:nope")) {
            tapRendered(keyId)
            assertTrue(tapJobs(keyId).isEmpty())
        }
        assertEquals(before, f.store.current())
        assertTrue(f.gateway.changes.isEmpty())
    }

    @Test fun aBindingThatChangedSinceTheTapSendsNothing() = runBlocking {
        val bindings = listOf(BoundScene("s-other", "Other"), BoundScene("s-film", "Film", missing = true), null)
        for (binding in bindings) {
            f.setUp()
            val request = request("scene:film")
            f.store.update {
                val top = it.setup!!.second!!
                val keys = top.keys.map { key -> if (key.id == "film") key.copy(scene = binding) else key }
                it.copy(
                    setup = it.setup.copy(second = top.copy(keys = keys)),
                    keys = mapOf("scene:film" to KeyEvent(KeyKind.SENDING, "", f.now)),
                )
            }
            run(request)
            assertTrue(f.gateway.changes.isEmpty())
            assertNull(shown("scene:film"))
        }
    }

    @Test fun staleRenderedActionsNeverQueueWork() = runBlocking {
        val oldEnd = f.now + 1_000
        f.setUp { it.copy(offAtMillis = oldEnd) }
        val rendered = f.store.current()
        val expiredTimer = renderedTarget(rendered, TIMER_KEY)
        f.passTime(1_000)
        tapHue(f.context, tapKeyFingerprint(TIMER_KEY), expiredTimer, SessionStore.changes.value)
        assertTrue(tapJobs(TIMER_KEY).isEmpty())

        f.store.update { state ->
            val setup = state.setup!!
            val room = setup.second!!
            state.copy(setup = setup.copy(second = room.copy(keys = room.keys.map { key ->
                if (key.id == "film") key.copy(scene = BoundScene("another-scene", "Another")) else key
            })))
        }
        tapRendered("scene:film", rendered)
        assertTrue(tapJobs("scene:film").isEmpty())
    }

    @Test fun theDeadlineRunsFromTheTapNotFromTheEndOfItsClick() = runBlocking {
        val target = renderedTarget(f.store.current(), ALL_OFF_KEY)
        // A click that stalls while its thread starts.
        tapHue(f.context, tapKeyFingerprint(ALL_OFF_KEY), target, SessionStore.changes.value) { f.passTime(25_000) }
        finished(ALL_OFF_KEY)
        assertTrue(f.gateway.changes.isEmpty())
    }

    @Test fun jobDataUsesOpaqueKeyAndTargetFingerprints() = runBlocking {
        val input = request("room:bed").workSpec.input
        assertEquals(tapKeyFingerprint("room:bed"), input.getString("key"))
        assertTrue(input.getString("target")?.matches(Regex("[0-9a-f]{64}")) == true)
        assertNull(input.getString("scene"))
        assertNull(input.getString("countdown"))
    }

    @Test fun savingCredentialsInvalidatesRenderedAndQueuedTapsEvenForTheSameBridge() = runBlocking {
        val key = ALL_OFF_KEY
        val oldRevision = SessionStore.changes.value
        val state = f.store.current()
        val target = renderedTarget(state, key)
        val queued = request(key)
        val sessions = SessionStore(object : SessionFile {
            override fun read(): BridgeSession? = null
            override fun write(session: BridgeSession) = Unit
            override fun clear() = Unit
        })
        sessions.save(BridgeSession("fake-bridge", "fake-host", "fake-key", "fake-certificate"))

        tapHue(f.context, tapKeyFingerprint(key), target, oldRevision)
        assertTrue(tapJobs(key).isEmpty())
        run(queued)
        assertTrue(f.gateway.changes.isEmpty())
    }

    @Test fun aQueuedRoomTapCannotSwitchTheReplacementGroupedLight() = runBlocking {
        val queued = request("room:bed")
        f.store.update { state ->
            val setup = state.setup!!
            state.copy(setup = setup.copy(first = setup.first!!.copy(groupedLightId = "g-replacement")))
        }
        run(queued)
        assertTrue(f.gateway.reads.isEmpty())
        assertTrue(f.gateway.changes.isEmpty())
    }

    @Test fun aQueuedAllOffCannotSwitchAnotherBridge() = runBlocking {
        val queued = request(ALL_OFF_KEY)
        f.store.update { it.copy(bridgeId = "replacement-bridge") }
        run(queued)
        assertTrue(f.gateway.changes.isEmpty())
    }

    @Test fun allOffWaitsForTheTimerToBeRecordedBeforeDeletingIt() = runBlocking {
        val starting = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.gateway.answer = {
            if (it == "start 300") {
                starting.complete(Unit)
                release.await()
            }
            Reply.Ok(Unit)
        }
        val timer = launch { tap(TIMER_KEY) }
        withTimeout(5_000) { starting.await() }
        val offRequest = request(ALL_OFF_KEY)
        val off = launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { run(offRequest) }
        try {
            // No lock lets All off complete while the Bridge is still answering the timer start.
            val ranBeforeTimerFinished = kotlinx.coroutines.withTimeoutOrNull(1_000) { off.join(); true }
            assertNull(ranBeforeTimerFinished)
        } finally {
            release.complete(Unit)
        }
        timer.join()
        off.join()
        assertEquals(listOf("start 300", "set g-all false", "cancel"), f.gateway.changes)
        assertNull(f.store.current().offAtMillis)
    }

    @Test fun aJobFromBeforeARebootSendsNothing() = runBlocking {
        val request = request("scene:film")
        f.boot++
        run(request)
        assertTrue(f.gateway.changes.isEmpty())
        assertEquals(KeyKind.FAILED to "Failed", shown("scene:film"))
    }

    @Test fun aRerunSendsNothingAndSaysCheckLights() = runBlocking {
        val request = request("room:bed")
        run(request, attempt = 1)
        assertTrue(f.gateway.changes.isEmpty())
        assertTrue(f.gateway.reads.isEmpty())
        assertEquals(checkLights, shown("room:bed"))
    }

    @Test fun aJobOlderThanTwentySecondsSendsNothing() = runBlocking {
        for (keyId in listOf("room:bed", "scene:film", "alloff", "timer")) {
            f.gateway.changes.clear()
            val request = request(keyId)
            f.passTime(20_001)
            run(request)
            assertTrue(f.gateway.changes.isEmpty())
            assertTrue(f.gateway.reads.isEmpty())
            assertEquals(KeyKind.FAILED to "Failed", shown(keyId))
        }
    }

    @Test fun aJobThatTurnsLateWhileReadingSendsNothing() = runBlocking {
        f.gateway.read = { f.passTime(20_001); Reply.Ok(false) }
        tap("room:bed")
        assertEquals(listOf("g-bed"), f.gateway.reads)
        assertTrue(f.gateway.changes.isEmpty())
        assertEquals(KeyKind.FAILED to "Failed", shown("room:bed"))
    }

    @Test fun twentySecondsIsStillInTimeAndSettingTheClockBackDoesNotHideLateness() = runBlocking {
        val onTime = request("scene:film")
        f.passTime(20_000)
        run(onTime)
        assertEquals(listOf("recall s-film"), f.gateway.changes)

        val late = request("scene:low")
        f.elapsed += 30_000
        run(late)
        assertEquals(listOf("recall s-film"), f.gateway.changes)

        // A job that survived a reboot: the time since boot started over, the clock did not.
        val rebooted = request("alloff")
        f.now += 60_000
        f.elapsed = rebooted.workSpec.input.getLong("tap_elapsed", 0) + 1_000
        run(rebooted)
        assertEquals(listOf("recall s-film"), f.gateway.changes)
    }

    @Test fun eachFailureHasItsOwnWords() = runBlocking {
        val expected = mapOf(
            Reason.NO_BRIDGE to "No Bridge", Reason.PAIR_AGAIN to "Connect Bridge",
            Reason.WRONG_CERTIFICATE to "Connect Bridge", Reason.FAILED to "Failed",
        )
        assertEquals(Reason.entries.toSet(), expected.keys)
        for ((reason, words) in expected) {
            f.gateway.answer = { Reply.Refused(reason) }
            tap("scene:film")
            assertEquals(KeyKind.FAILED to words, shown("scene:film"))
        }
        assertTrue(f.store.current().roomsOn.isEmpty())
    }

    @Test fun anUnclearAnswerSaysCheckLightsAndChangesNothingWeKnow() = runBlocking {
        f.gateway.answer = { Reply.Unclear }
        tap("timer")
        assertEquals(checkLights, shown("timer"))
        assertNull(f.store.current().offAtMillis)
        tap("room:bed")
        assertEquals(checkLights, shown("room:bed"))
        assertTrue(f.store.current().roomsOn.isEmpty())
    }

    @Test fun aKeyWithNothingBehindItSendsNothing() = runBlocking {
        for (keyId in listOf("room:nope", "nonsense")) {
            tap(keyId)
            assertNull(shown(keyId))
        }
        f.store.update { it.copy(setup = null) }
        tap("alloff")
        assertNull(shown("alloff"))
        assertTrue(f.gateway.changes.isEmpty())
    }

    @Test fun aJobCancelledAfterSendingSaysCheckLights() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        f.gateway.answer = { sent.complete(Unit); awaitCancellation() }
        val job = launch { tap("scene:film") }
        withTimeout(5_000) { sent.await() }
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(checkLights, shown("scene:film"))
    }

    @Test fun aJobCancelledBeforeSendingDoesNotSayCheckLights() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        f.gateway.read = { reading.complete(Unit); awaitCancellation() }
        val job = launch { tap("room:bed") }
        withTimeout(5_000) { reading.await() }
        job.cancelAndJoin()
        assertEquals(KeyKind.FAILED to "Failed", shown("room:bed"))
    }

    @Test fun aRepaintThatFailsCannotStopTheTap() = runBlocking {
        HueGraph.repaint = { error("fixture") }
        tap("scene:film")
        assertEquals(KeyKind.DONE to "Set", shown("scene:film"))
    }

    private fun inFive() = f.now + 300_000

    @Test fun aTimerStartIsRememberedAsMayBeRunningBeforeItIsSent() = runBlocking {
        var whileSending: Long? = null
        f.gateway.answer = { whileSending = f.store.current().offMaybeUntilMillis; Reply.Ok(Unit) }
        tap("timer")
        // Sent as late as the deadline allows, it would run that much longer.
        assertEquals(f.now + 20_000 + 300_000, whileSending)
        assertNull(f.store.current().offMaybeUntilMillis)
    }

    @Test fun anUnclearTimerStartMayBeRunningButIsNoCountdown() = runBlocking {
        f.gateway.answer = { Reply.Unclear }
        tap("timer")
        assertEquals(inFive(), f.store.current().offMaybeUntilMillis)
        assertNull(f.store.current().offAtMillis)
    }

    @Test fun aRefusedTimerStartLeavesNoDoubtButKeepsAnEarlierOne() = runBlocking {
        f.gateway.answer = { Reply.Refused(Reason.FAILED) }
        tap("timer")
        assertNull(f.store.current().offMaybeUntilMillis)
        f.store.update { it.copy(offMaybeUntilMillis = f.now + 1_000, keys = emptyMap()) }
        tap("timer")
        assertEquals(f.now + 1_000, f.store.current().offMaybeUntilMillis)
    }

    @Test fun aTimerStartCancelledAfterSendingMayBeRunning() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        f.gateway.answer = { sent.complete(Unit); awaitCancellation() }
        val job = launch { tap("timer") }
        withTimeout(5_000) { sent.await() }
        job.cancelAndJoin()
        assertEquals(inFive(), f.store.current().offMaybeUntilMillis)
    }

    @Test fun aConfirmedCancelForgetsTheDoubt() = runBlocking {
        for (keyId in listOf("timer", "alloff")) {
            f.setUp { it.copy(offAtMillis = f.now + 60_000, offMaybeUntilMillis = f.now + 60_000, keys = emptyMap()) }
            tap(keyId)
            assertNull(keyId, f.store.current().offMaybeUntilMillis)
        }
    }

    private fun sessions() = SessionStore(object : SessionFile {
        override fun read(): BridgeSession? = null
        override fun write(session: BridgeSession) = Unit
        override fun clear() = Unit
    })

    /** Connects again while the timer start is on its way. */
    private suspend fun reconnectWhileStarting(reply: Reply<Unit>, change: (HueState) -> HueState = { it }) {
        f.gateway.answer = {
            f.store.update(change)
            sessions().save(BridgeSession("fake-bridge", "fake-host", "fake-key", "fake-certificate"))
            reply
        }
        tap("timer")
    }

    @Test fun connectingAgainToTheSameBridgeKeepsTheStartedTimer() = runBlocking {
        f.store.update { it.copy(keys = mapOf("timer" to KeyEvent(KeyKind.SENDING, "", f.now))) }
        reconnectWhileStarting(Reply.Ok(Unit))
        assertEquals(inFive(), f.store.current().offAtMillis)
        assertNull(f.store.current().offMaybeUntilMillis)
        assertNull(shown("timer"))
    }

    @Test fun connectingAgainToTheSameBridgeKeepsTheDoubt() = runBlocking {
        reconnectWhileStarting(Reply.Unclear)
        assertEquals(inFive(), f.store.current().offMaybeUntilMillis)
        assertNull(f.store.current().offAtMillis)
    }

    @Test fun aTimerIsNeverCarriedToAnotherBridge() = runBlocking {
        for (reply in listOf<Reply<Unit>>(Reply.Ok(Unit), Reply.Unclear)) {
            f.setUp { HueState(setup = it.setup) }
            val other = HueState(setup = testSetup, bridgeId = "other-bridge")
            reconnectWhileStarting(reply) { other }
            assertEquals(other, f.store.current())
        }
    }

    @Test fun aTimerStartWithNoClearReplySaysCheckLightsAlsoAfterConnectingAgain() = runBlocking {
        f.store.update { it.copy(keys = mapOf("timer" to KeyEvent(KeyKind.SENDING, "", f.now))) }
        reconnectWhileStarting(Reply.Unclear)
        assertEquals(checkLights, shown("timer"))
    }

    @Test fun allOffForgetsACancelledTimerAlsoAfterConnectingAgain() = runBlocking {
        f.setUp { it.copy(offAtMillis = f.now + 60_000, offMaybeUntilMillis = f.now + 60_000) }
        f.gateway.answer = {
            if (it == "cancel") sessions().save(BridgeSession("fake-bridge", "fake-host", "fake-key", "fake-certificate"))
            Reply.Ok(Unit)
        }
        tap("alloff")
        assertEquals(listOf("set g-all false", "cancel"), f.gateway.changes)
        assertNull(f.store.current().offAtMillis)
        assertNull(f.store.current().offMaybeUntilMillis)
    }

    @Test fun allOffNeverTouchesAnotherBridgesTimer() = runBlocking {
        f.setUp { it.copy(offAtMillis = f.now + 60_000) }
        val other = HueState(setup = testSetup, bridgeId = "other-bridge", offAtMillis = f.now + 60_000)
        f.gateway.answer = {
            if (it == "cancel") {
                f.store.update { other }
                sessions().save(BridgeSession("fake-bridge", "fake-host", "fake-key", "fake-certificate"))
            }
            Reply.Ok(Unit)
        }
        tap("alloff")
        assertEquals(other, f.store.current())
    }

    @Test fun aRestartedJobSaysCheckLightsAlsoWhenItsBindingNoLongerMatches() = runBlocking {
        for (keyId in listOf("room:bed", "timer")) {
            val queued = request(keyId)
            f.store.update { it.copy(keys = mapOf(keyId to KeyEvent(KeyKind.SENDING, "", f.now))) }
            // As after process death, where the revision it was queued with means nothing.
            sessions().save(BridgeSession("fake-bridge", "fake-host", "fake-key", "fake-certificate"))
            run(queued, attempt = 1)
            assertEquals(keyId, checkLights, shown(keyId))
        }
        assertTrue(f.gateway.changes.isEmpty())
        assertTrue(f.gateway.reads.isEmpty())
    }

    // Through WorkManager.

    private fun tapJobs(keyId: String) = f.manager.getWorkInfosForUniqueWork("tap:${tapKeyFingerprint(keyId)}").get()

    private suspend fun finished(keyId: String) = withTimeout(5_000) {
        f.store.state.first { it.keys[keyId]?.kind.let { kind -> kind != null && kind != KeyKind.SENDING } }
    }

    @Test fun aTapShowsSendingAndRunsOneExpeditedJob() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.gateway.answer = { sent.complete(Unit); release.await(); Reply.Ok(Unit) }
        tapRendered("scene:film")
        withTimeout(5_000) { sent.await() }
        assertEquals(KeyKind.SENDING to "", shown("scene:film"))
        assertEquals(f.now, f.store.current().keys.getValue("scene:film").atMillis)
        assertTrue(f.repaints >= 1)
        val spec = tapRequest(tapKeyFingerprint("scene:film"), 0, 0, 0, "target", 0).workSpec
        assertTrue(spec.expedited)
        assertEquals(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, spec.outOfQuotaPolicy)
        release.complete(Unit)
        finished("scene:film")
        assertEquals(KeyKind.DONE to "Set", shown("scene:film"))
    }

    @Test fun aSecondTapWhileSendingIsIgnoredAndOtherKeysAreNotBlocked() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.gateway.answer = {
            if (it == "recall s-film") { sent.complete(Unit); release.await() }
            Reply.Ok(Unit)
        }
        tapRendered("scene:film")
        withTimeout(5_000) { sent.await() }
        val first = f.store.current().keys.getValue("scene:film")
        f.passTime(1_000)
        tapRendered("scene:film")
        assertEquals(first, f.store.current().keys["scene:film"])
        assertEquals(1, tapJobs("scene:film").size)
        tapRendered("scene:low")
        finished("scene:low")
        release.complete(Unit)
        finished("scene:film")
        assertEquals(listOf("recall s-film", "recall s-low"), f.gateway.changes)
    }

    /** The store alone decides, also before the first tap's job is queued. */
    @Test fun aKeyThatReadsAsSendingQueuesNothing() = runBlocking {
        val sending = KeyEvent(KeyKind.SENDING, "", f.now)
        f.store.update { it.copy(keys = mapOf("scene:film" to sending)) }
        f.passTime(30_000)
        tapRendered("scene:film")
        assertTrue(tapJobs("scene:film").isEmpty())
        assertEquals(sending, f.store.current().keys["scene:film"])
    }

    @Test fun onlyOneTimerTapRunsAtATime() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        f.gateway.answer = { sent.complete(Unit); release.await(); Reply.Ok(Unit) }
        tapRendered("timer")
        withTimeout(5_000) { sent.await() }
        // Even once the key has stopped reading as sending.
        f.passTime(31_000)
        tapRendered("timer")
        assertEquals(listOf("start 300"), f.gateway.changes)
        release.complete(Unit)
        finished("timer")
        assertEquals(listOf("start 300"), f.gateway.changes)
    }

    /** The job has written its result but WorkManager hasn't marked it finished yet. */
    @Test fun aTapThatWorkManagerIgnoresDoesNotLeaveTheKeySending() = runBlocking {
        val done = KeyEvent(KeyKind.DONE, "Set", f.now)
        f.store.update { it.copy(keys = mapOf("scene:film" to done)) }
        val unfinished = OneTimeWorkRequestBuilder<TapJob>().setInitialDelay(1, java.util.concurrent.TimeUnit.HOURS)
            .build()
        f.manager.enqueueUniqueWork("tap:${tapKeyFingerprint("scene:film")}", ExistingWorkPolicy.KEEP, unfinished).await()
        tapRendered("scene:film")
        assertEquals(done, f.store.current().keys["scene:film"])
        assertEquals(WorkInfo.State.ENQUEUED, tapJobs("scene:film").single().state)
    }

    @Test fun aKeyLeftSendingByADeadProcessIsNotStuck() = runBlocking {
        f.store.update { it.copy(keys = mapOf("scene:film" to KeyEvent(KeyKind.SENDING, "", f.now))) }
        f.passTime(31_000)
        assertEquals("Check lights", f.store.current().keyEvent("scene:film", f.now)?.text)
        tapRendered("scene:film")
        finished("scene:film")
        assertEquals(listOf("recall s-film"), f.gateway.changes)
        assertEquals(KeyKind.DONE to "Set", shown("scene:film"))
    }

    @Test fun theTapRemembersWhatTheTimerKeyMeant() = runBlocking {
        f.setUp { it.copy(offAtMillis = f.now + 60_000) }
        tapRendered("timer")
        finished("timer")
        assertEquals(listOf("cancel"), f.gateway.changes)
    }
}
