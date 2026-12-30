package design.youcancallmeben.huewidget

import android.app.Application
import design.youcancallmeben.widgetkit.KeyWidgetApp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val AT = 1_000_000L

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class HueWidgetTest {
    private fun state(vararg events: Pair<String, KeyKind>, offAt: Long? = null) = HueState(
        setup = testSetup,
        keys = events.associate { (id, kind) -> id to KeyEvent(kind, if (kind == KeyKind.SENDING) "" else "Set", AT) },
        offAtMillis = offAt,
    )

    @Test fun aKeyWithASceneSendsAndOneWithoutOpensItsEditor() {
        assertEquals(KeyTap.Send, keyTap(state(), "scene:low"))
        assertEquals(KeyTap.OpenApp("gaming"), keyTap(state(), "scene:gaming"))
        // Its scene is gone from the Bridge.
        assertEquals(KeyTap.OpenApp("chill"), keyTap(state(), "scene:chill"))
        for (id in listOf("room:bed", "room:top", TIMER_KEY, ALL_OFF_KEY)) assertEquals(KeyTap.Send, keyTap(state(), id))
        assertEquals(KeyTap.OpenApp(null), keyTap(HueState(), CONNECT_KEY))
    }

    @Test fun pairedWithoutMatchingSetupOnlyOffersToOpenTheApp() {
        val paired = state().copy(bridgeId = "paired-bridge")
        val connection = paired.fixtureTapConnection()
        val invalidStates = listOf(paired.copy(setup = null), paired.copy(bridgeId = "different-bridge"))
        for (invalid in invalidStates) {
            val key = widgetCard(invalid, connection, connection.revision, AT, 226f, 339f).rows.flatten().single()
            assertEquals("Open Hue Widget", key.name)
            assertEquals(KeyTap.OpenApp(null), keyTap(invalid, key.id))
        }
        val updating = widgetCard(paired, connection, connection.revision + 1, AT, 226f, 339f).rows.flatten().single()
        assertEquals("Open Hue Widget", updating.name)
        assertEquals("Connect Bridge", widgetCard(paired, null, 0, AT, 226f, 339f).rows.flatten().single().name)
    }

    @Test fun oldAndRepaintedTimerActionsHaveDifferentPendingIntentIdentities() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val key = TIMER_KEY
        val running = state(offAt = AT + 1_000)
        val session = running.fixtureTapConnection()
        val cancel = running.tapTarget(key, AT, session)!!.fingerprint
        val start = running.tapTarget(key, AT + 1_000, session)!!.fingerprint
        val older = hueTapIntent(context, key, cancel, session.revision)
        val newer = hueTapIntent(context, key, start, session.revision)
        val flags = android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        val pendingOlder = android.app.PendingIntent.getBroadcast(context, 0, older, flags)
        val pendingNewer = android.app.PendingIntent.getBroadcast(context, 0, newer, flags)

        assertTrue(pendingOlder != pendingNewer)
        assertEquals(listOf(tapKeyFingerprint(key), cancel, session.revision.toString()), older.data?.pathSegments)
    }

    @Test fun nothingIsDueWhenNothingIsShown() {
        assertNull(state().nextChange(AT))
    }

    @Test fun theNextRepaintIsWhenTheFirstStateEnds() {
        val state = state("a" to KeyKind.DONE, "b" to KeyKind.FAILED, offAt = AT + 30_000)
        assertEquals(AT + 4_001, state.nextChange(AT))
        assertEquals(AT + 30_001, state.nextChange(AT + 4_001))
        assertEquals(AT + 60_001, state.nextChange(AT + 30_001))
        assertEquals(AT + 30_001, state("a" to KeyKind.SENDING).nextChange(AT))
    }

    @Test fun whatIsOverIsDropped() {
        val before = state("a" to KeyKind.DONE, "b" to KeyKind.FAILED, offAt = AT + 30_000)
        val later = before.expired(AT + 4_001)
        assertEquals(setOf("b"), later.keys.keys)
        assertEquals(AT + 30_000, later.offAtMillis)
        val end = before.expired(AT + 60_001)
        assertTrue(end.keys.isEmpty())
        assertNull(end.offAtMillis)
        assertEquals(before, before.expired(AT))
    }

    @Test fun aStuckSendIsWrittenDownAsUnsureAndThenDropped() {
        val stuck = state("a" to KeyKind.SENDING)
        assertEquals(stuck, stuck.expired(AT + 30_000))
        val unsure = stuck.expired(AT + 30_001)
        assertEquals(KeyEvent(KeyKind.FAILED, "Check lights", AT + 30_000), unsure.keys["a"])
        assertEquals(AT + 90_001, unsure.nextChange(AT + 30_001))
        assertTrue(unsure.expired(AT + 90_001).keys.isEmpty())
    }

    @Test fun aStateFromAfterTheClockWasSetBackIsDropped() {
        // It would otherwise stay until the clock caught up again.
        val state = state("a" to KeyKind.DONE, "b" to KeyKind.SENDING)
        assertTrue(state.expired(AT - 3_600_000).keys.isEmpty())
    }

    @Test fun theRepaintJobClearsWhatIsOver() = runBlocking {
        val f = HueFixture()
        f.setUp { it.copy(keys = mapOf("timer" to KeyEvent(KeyKind.DONE, "Cancelled", 1)), offAtMillis = 1) }
        androidx.work.testing.TestListenableWorkerBuilder<RepaintWorker>(f.context).build().doWork()
        assertTrue(f.store.current().keys.isEmpty())
        assertNull(f.store.current().offAtMillis)
        assertEquals(1, f.repaints)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HueApplicationTest {
    @Test fun theWidgetIsPartOfTheAppInBothFlavors() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        assertTrue(app is HueApplication && app is KeyWidgetApp)
        assertTrue(HueGraph.addWidget != null)
    }
}
