package design.youcancallmeben.huewidget

import android.app.Application
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import kotlinx.coroutines.flow.first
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class RoomReadTest {
    private lateinit var f: HueFixture

    @Before fun init() {
        f = HueFixture()
        runBlocking { f.setUp { it.copy(roomsOn = mapOf("bed" to true, "top" to true)) } }
    }

    private suspend fun read() = assertEquals(
        ListenableWorker.Result.success(), TestListenableWorkerBuilder<RoomReadJob>(f.context).build().doWork(),
    )

    private fun jobs(name: String) = f.manager.getWorkInfosForUniqueWork(name).get()

    @Test fun bothRoomsAreReadAndNothingIsChanged() = runBlocking {
        f.gateway.read = { Reply.Ok(it == "g-top") }
        read()
        assertEquals(mapOf("bed" to false, "top" to true), f.store.current().roomsOn)
        assertEquals(listOf("g-bed", "g-top"), f.gateway.reads)
        assertTrue(f.gateway.changes.isEmpty())
        assertEquals(1, f.repaints)
    }

    @Test fun aTypedRoomNameSurvivesABackgroundRead() = runBlocking {
        f.store.update { it.copy(setup = renameRoom(it.setup!!, "top", "Greenhouse", "⬆️")) }
        f.gateway.read = { Reply.Ok(true) }
        read()
        val top = f.store.current().setup!!.second!!
        assertEquals(Triple("Greenhouse", true, "⬆️"), Triple(top.name, top.nameEdited, top.emoji))
    }

    @Test fun aFailedReadKeepsTheLastStateAndShowsNothing() = runBlocking {
        val before = f.store.current()
        f.gateway.read = { if (it == "g-bed") Reply.Refused(Reason.NO_BRIDGE) else Reply.Unclear }
        read()
        assertEquals(before, f.store.current())
        f.gateway.read = { if (it == "g-bed") error("fixture") else Reply.Ok(false) }
        read()
        assertEquals(mapOf("bed" to true, "top" to false), f.store.current().roomsOn)
        assertTrue(f.store.current().keys.isEmpty())
    }

    @Test fun aPassedTimerIsForgottenAndARunningOneIsNot() = runBlocking {
        f.gateway.read = { Reply.Refused(Reason.NO_BRIDGE) }
        f.setUp { it.copy(offAtMillis = f.now + 1_000) }
        read()
        assertEquals(f.now + 1_000, f.store.current().offAtMillis)
        f.passTime(1_000)
        read()
        assertNull(f.store.current().offAtMillis)
    }

    @Test fun withNothingSetUpNothingIsRead() = runBlocking {
        f.store.update { HueState() }
        read()
        assertTrue(f.gateway.reads.isEmpty())
    }

    @Test fun aReadOnRequestRuns() = runBlocking {
        f.runReads = true
        refreshRooms(f.context)
        withTimeout(5_000) { f.store.state.first { it.roomsOn == mapOf("bed" to false, "top" to false) } }
        Unit
    }

    @Test fun theRoomsAreReadEveryThirtyMinutesOnAnUnmeteredNetwork() = runBlocking {
        scheduleRoomReads(f.context)
        val first = jobs("rooms-periodic").single()
        scheduleRoomReads(f.context)
        assertEquals(first.id, jobs("rooms-periodic").single().id)
        assertEquals(TimeUnit.MINUTES.toMillis(30), first.periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.UNMETERED, first.constraints.requiredNetworkType)
        // It only reads while the network is there.
        assertEquals(WorkInfo.State.ENQUEUED, first.state)
        WorkManagerTestInitHelper.getTestDriver(f.context)!!.setAllConstraintsMet(first.id)
    }

    private suspend fun tap(keyId: String): ListenableWorker.Result {
        val state = f.store.current()
        val target = checkNotNull(state.tapTarget(keyId, f.now, state.fixtureTapConnection()))
        return TestListenableWorkerBuilder<TapJob>(f.context)
            .setInputData(tapRequest(tapKeyFingerprint(keyId), f.now, f.elapsed, f.boot, target.fingerprint, SessionStore.changes.value).workSpec.input)
            .setRunAttemptCount(0)
            .build()
            .doWork()
    }

    @Test fun aSuccessfulTapIsFollowedByAReadAndKeepsThePeriodicOneGoing() = runBlocking {
        tap("scene:film")
        assertEquals(2_000L, jobs("rooms-after-tap").single().initialDelayMillis)
        assertEquals(1, jobs("rooms-periodic").size)
        assertTrue(jobs("timer-end").isEmpty())
    }

    @Test fun aRefusedTapIsNotFollowedByARead() = runBlocking {
        f.gateway.answer = { Reply.Refused(Reason.FAILED) }
        tap("scene:film")
        assertTrue(jobs("rooms-after-tap").isEmpty())
        assertTrue(jobs("rooms-periodic").isEmpty())
    }

    @Test fun anUnclearTapIsFollowedByAReadTooAndStillSaysCheckLights() = runBlocking {
        f.gateway.answer = { Reply.Unclear }
        tap("scene:film")
        assertEquals(1, jobs("rooms-after-tap").size)
        assertEquals(1, jobs("rooms-periodic").size)
        assertEquals("Check lights", f.store.current().keys.getValue("scene:film").text)
    }

    @Test fun aReadDoesNotOverwriteARoomATapChangedSinceItBegan() = runBlocking {
        f.gateway.read = {
            // A tap on the bedroom finishes while the read is going on.
            if (it == "g-bed") f.store.update { s ->
                s.copy(roomsOn = s.roomsOn + ("bed" to true), roomTaps = mapOf("bed" to 1))
            }
            Reply.Ok(false)
        }
        read()
        assertEquals(mapOf("bed" to true, "top" to false), f.store.current().roomsOn)
    }

    @Test fun theRoomsAreReadAgainAFewSecondsAfterTheTimerEnds() = runBlocking {
        tap("timer")
        val after = jobs("timer-end").single()
        assertEquals(WorkInfo.State.ENQUEUED, after.state)
        assertEquals(305_000L, after.initialDelayMillis)
    }
}
