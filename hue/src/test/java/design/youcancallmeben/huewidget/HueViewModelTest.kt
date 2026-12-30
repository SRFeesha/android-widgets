package design.youcancallmeben.huewidget

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.huewidget.core.BridgeSetup
import design.youcancallmeben.huewidget.core.PairReply
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import design.youcancallmeben.huewidget.core.Room
import design.youcancallmeben.huewidget.core.Scene
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HueViewModelTest {
    private lateinit var fixture: HueFixture
    private val file = MemorySessionFile()
    private val session = BridgeSession("ABC", "10.0.0.2", "key", "pin")

    private val home = BridgeSetup(
        rooms = listOf(Room("b", "Bedroom", "gb"), Room("m", "Upstairs", "gm"), Room("o", "Office", "go")),
        scenes = listOf(Scene("l", "Low", "b"), Scene("f", "Film", "m"), Scene("r", "Relax", "m")),
        allLightsId = "all",
    )

    private var wifi = true
    private var found = listOf(FoundBridge("10.0.0.2", "ABC"))
    private var pairing: suspend (String) -> PairReply = { PairReply.Paired(session.copy(host = it)) }
    private var roomReads = 0

    private val scopes = mutableListOf<Job>()

    private val connector = object : Connector {
        override suspend fun onWifi() = wifi
        override suspend fun search() = found
        override suspend fun pair(host: String) = pairing(host)
    }

    @Before fun setUp() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        fixture = HueFixture()
        fixture.gateway.bridge = { Reply.Ok(home) }
    }

    @After fun tearDown() {
        stopModels()
        Dispatchers.resetMain()
    }

    /** Work that outlives a test would use Main while it is being reset, which throws. */
    private fun stopModels() = runBlocking {
        withTimeout(5_000) { scopes.forEach { it.cancelAndJoin() } }
        scopes.clear()
    }

    private fun model(
        saved: SavedStateHandle = SavedStateHandle(),
        repaint: suspend () -> Unit = {},
        now: () -> Long = System::currentTimeMillis,
        // Far from the wall clock, as time since boot is, so that mixing the two up shows.
        elapsed: () -> Long = { System.nanoTime() / 1_000_000 },
    ) = HueViewModel(
        saved, SessionStore(file), fixture.store, { fixture.gateway }, connector,
        readRooms = { roomReads++ }, repaint = repaint, now = now, elapsed = elapsed, pollMillis = 5, cancelMillis = 200,
    ).also { scopes += it.viewModelScope.coroutineContext.job }

    private suspend fun eventually(what: suspend () -> Boolean) = withTimeout(5_000) {
        while (!what()) delay(5)
    }

    /** A try under way when it was cancelled still counts, on another thread here. Wait until all work has ended. */
    private suspend fun workEnds(model: HueViewModel) = withTimeout(5_000) {
        model.viewModelScope.coroutineContext.job.children.forEach { it.join() }
    }

    private suspend fun setup() = fixture.store.current().setup

    private suspend fun connected(model: HueViewModel = model()): HueViewModel {
        file.session = session
        model.onOpen()
        eventually { model.connected == true && setup() != null && !model.loading }
        return model
    }

    @Test fun openingWithoutALoginShowsTheConnectScreen() = runBlocking {
        val model = model()
        model.onOpen()
        eventually { model.connected == false }
        assertEquals(0, roomReads)
    }

    @Test fun openingReadsTheRoomsOnceAndAgainAfterLeaving() = runBlocking {
        val model = connected()
        val before = roomReads
        model.onOpen()
        delay(50)
        assertEquals(before, roomReads)
        model.onLeave()
        model.onOpen()
        eventually { roomReads > before }
    }

    @Test fun searchingPairsWithTheOnlyBridgeAndOffersItsRooms() = runBlocking {
        val model = model()
        model.onOpen()
        model.search()
        eventually { model.connected == true && setup()?.second != null }
        assertEquals("b" to "m", setup()?.first?.id to setup()?.second?.id)
        assertEquals(session, file.session)
        assertEquals(Connecting.Idle, model.connecting)
        assertEquals(emptyList<String>(), fixture.gateway.changes)
    }

    @Test fun severalBridgesAreOfferedToChooseFrom() = runBlocking {
        found = listOf(FoundBridge("10.0.0.2", "ABC"), FoundBridge("10.0.0.3", "XYZ"))
        val model = model()
        model.search()
        eventually { model.connecting == Connecting.Choose(found) }
    }

    @Test fun noWifiNothingFoundAndNoButtonEachSayWhy() = runBlocking {
        val model = model()
        wifi = false
        model.search()
        eventually { model.notice == "Connect your phone to your home Wi-Fi." }
        model.connect("10.0.0.2")
        eventually { model.notice == "Connect your phone to your home Wi-Fi." && model.connecting == Connecting.Idle }
        wifi = true
        found = emptyList()
        model.search()
        eventually { model.notice == "No Bridge found. Try again, or type its address." }
        pairing = { PairReply.Failed(Reason.NO_BRIDGE) }
        model.connect("10.0.0.2")
        eventually { model.notice == "Can't reach a Bridge at that address." }
        assertNull(file.session)
    }

    @Test fun waitingForTheButtonCanBeCancelled() = runBlocking {
        var tries = 0
        pairing = { tries++; PairReply.PressButton }
        val model = model()
        model.connect("https://10.0.0.2/")
        eventually { tries > 2 }
        assertEquals(Connecting.Pressing("10.0.0.2"), model.connecting)
        model.cancelConnect()
        workEnds(model)
        val after = tries
        delay(50)
        assertEquals(after, tries)
        assertEquals(Connecting.Idle, model.connecting)
    }

    @Test fun pairingTheSameBridgeAgainKeepsTheSetup() = runBlocking {
        val model = connected()
        model.saveKey("film", "Cinema", "🍿", changeScene = false, sceneId = null)
        eventually { setup()?.second?.keys?.any { it.name == "Cinema" } == true }
        model.reconnect()
        pairing = { PairReply.Paired(session.copy(bridgeId = "abc", appKey = "new")) }
        model.connect("10.0.0.2")
        eventually { !model.reconnecting && file.session?.appKey == "new" && !model.loading }
        assertTrue(setup()!!.second!!.keys.any { it.name == "Cinema" })
    }

    @Test fun pairingAnotherBridgeStartsANewSetup() = runBlocking {
        val model = connected()
        model.saveKey("film", "Cinema", "🍿", changeScene = false, sceneId = null)
        eventually { setup()?.second?.keys?.any { it.name == "Cinema" } == true }
        fixture.store.update { it.copy(bridgeId = "ABC", offAtMillis = 99) }
        fixture.gateway.bridge = { Reply.Ok(home.copy(allLightsId = "other")) }
        model.reconnect()
        pairing = { PairReply.Paired(session.copy(bridgeId = "XYZ")) }
        model.connect("10.0.0.3")
        eventually { setup()?.allLightsId == "other" }
        assertTrue(setup()!!.second!!.keys.none { it.name == "Cinema" })
        assertNull(fixture.store.current().offAtMillis)
    }

    @Test fun thePlaceOpensThatKeysEditorAndRefreshesTheScenes() = runBlocking {
        val model = connected()
        fixture.gateway.bridge = { Reply.Ok(home.copy(scenes = listOf(Scene("new", "New", "m")))) }
        model.open("film")
        assertEquals("film", model.editing)
        eventually { model.bridge?.scenes?.singleOrNull()?.id == "new" }
    }

    @Test fun thePlaceIsKeptThroughAProcessRestart() = runBlocking {
        val saved = SavedStateHandle()
        model(saved).open("film")
        assertEquals("film", model(saved).editing)
    }

    @Test fun anUnreachableBridgeIsSaidAndTheChoiceStays() = runBlocking {
        val model = connected()
        val before = setup()
        fixture.gateway.bridge = { Reply.Refused(Reason.NO_BRIDGE) }
        model.open("film")
        eventually { model.problem == Problem.UNREACHABLE }
        assertEquals(before, setup())
        fixture.gateway.bridge = { Reply.Refused(Reason.PAIR_AGAIN) }
        model.refresh()
        eventually { model.problem == Problem.PAIR_AGAIN }
        assertEquals(before, setup())
    }

    @Test fun savingBindsOnlyWhenTheSceneWasChanged() = runBlocking {
        val model = connected()
        fixture.gateway.bridge = { Reply.Ok(home.copy(scenes = emptyList())) }
        model.refresh()
        fun film() = runBlocking { setup()!!.second!!.keys.single { it.id == "film" } }
        eventually { film().scene?.missing == true }
        model.saveKey("film", "Film", "🎬", changeScene = false, sceneId = null)
        delay(50)
        assertEquals(true, film().scene?.missing)
        model.saveKey("film", "Film", "🎬", changeScene = true, sceneId = null)
        eventually { film().scene == null }
    }

    @Test fun anotherRoomCanBeChosenAndKeysCanBeHidden() = runBlocking {
        val model = connected()
        model.saveRoom(0, "o", null, null)
        eventually { setup()?.first?.id == "o" }
        model.hide("film", true)
        eventually { setup()?.second?.keys?.single { it.id == "film" }?.hidden == true }
    }

    @Test fun disconnectingClearsTheLoginAndTheSetup() = runBlocking {
        val model = connected()
        model.open("film")
        model.disconnect()
        eventually { model.connected == false && setup() == null }
        assertNull(file.session)
        assertNull(model.editing)
    }

    private suspend fun timerRuns() =
        fixture.store.update { it.copy(offAtMillis = System.currentTimeMillis() + 60_000) }

    @Test fun disconnectingCancelsARunningTimerWhileTheLoginIsStillThere() = runBlocking {
        val model = connected()
        timerRuns()
        var login: BridgeSession? = null
        fixture.gateway.answer = { login = file.session; Reply.Ok(Unit) }
        model.disconnect()
        eventually { model.connected == false && setup() == null }
        assertEquals(listOf("cancel"), fixture.gateway.changes)
        assertEquals("ABC", login?.bridgeId)
        assertNull(file.session)
        assertEquals(DISCONNECTED, model.notice)
    }

    @Test fun disconnectingWithoutATimerSendsNothing() = runBlocking {
        val model = connected()
        fixture.store.update { it.copy(offAtMillis = System.currentTimeMillis() - 1) }
        model.disconnect()
        eventually { model.connected == false }
        assertTrue(fixture.gateway.changes.isEmpty())
        assertEquals(DISCONNECTED, model.notice)
    }

    @Test fun disconnectingSaysSoWhenTheTimerMayStillRun() = runBlocking {
        val answers = listOf<suspend (String) -> Reply<Unit>>(
            { Reply.Refused(Reason.NO_BRIDGE) },
            { Reply.Unclear },
            { throw IOException("synthetic") },
            { CompletableDeferred<Reply<Unit>>().await() },
        )
        for (answer in answers) {
            fixture.gateway.changes.clear()
            val model = connected()
            timerRuns()
            fixture.gateway.answer = answer
            model.disconnect()
            eventually { model.connected == false && setup() == null }
            assertNull(file.session)
            assertEquals(TIMER_LEFT, model.notice)
            assertEquals(listOf("cancel"), fixture.gateway.changes)
        }
    }

    @Test fun disconnectingCancelsATimerThatOnlyMayBeRunningAndWarns() = runBlocking {
        val model = connected()
        fixture.store.update { it.copy(offMaybeUntilMillis = System.currentTimeMillis() + 60_000) }
        fixture.gateway.answer = { Reply.Unclear }
        model.disconnect()
        eventually { model.connected == false && setup() == null }
        assertEquals(listOf("cancel"), fixture.gateway.changes)
        assertEquals(TIMER_LEFT, model.notice)
    }

    @Test fun disconnectingAfterATimerThatMayHaveRunOutSendsNothing() = runBlocking {
        val model = connected()
        fixture.store.update { it.copy(offMaybeUntilMillis = System.currentTimeMillis() - 1) }
        model.disconnect()
        eventually { model.connected == false }
        assertTrue(fixture.gateway.changes.isEmpty())
        assertEquals(DISCONNECTED, model.notice)
    }

    @Test fun waitingForTheButtonIsNotStretchedBySettingTheClock() = runBlocking {
        var sinceBoot = 0L
        pairing = { sinceBoot += 31_000; PairReply.PressButton }
        // A wall clock that was just set back stands still, or worse.
        val model = model(now = { 0L }, elapsed = { sinceBoot })
        model.connect("10.0.0.2")
        eventually { model.notice == "The button wasn't pressed in time. Try again." }
    }

    @Test fun closingTheScreenDoesNotStopADisconnect() = runBlocking {
        val model = connected()
        timerRuns()
        val answer = CompletableDeferred<Reply<Unit>>()
        fixture.gateway.answer = { answer.await() }
        val screen = ViewModelStore().apply { put("model", model) }
        model.disconnect()
        screen.clear()
        answer.complete(Reply.Ok(Unit))
        eventually { file.session == null && setup() == null }
    }

    @Test fun aRefreshThatAnswersAfterDisconnectingWritesNothing() = runBlocking {
        val model = connected()
        val answer = CompletableDeferred<Reply<BridgeSetup>>()
        fixture.gateway.bridge = { answer.await() }
        model.refresh()
        model.disconnect()
        eventually { model.connected == false && setup() == null }
        answer.complete(Reply.Ok(home))
        delay(100)
        assertNull(setup())
    }

    private suspend fun first() = setup()!!.first!!

    /** Keeps the store busy, so that a write asked for now has to wait. Returns what lets it go. */
    private fun holdStore(): () -> Unit {
        val entered = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val holder = thread {
            runBlocking {
                fixture.store.update {
                    entered.countDown()
                    gate.await(5, TimeUnit.SECONDS)
                    it
                }
            }
        }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        return {
            gate.countDown()
            holder.join()
        }
    }

    private fun finish(model: HueViewModel) = ViewModelStore().apply { put("model", model) }.clear()

    @Test fun aRoomCanBeRenamed() = runBlocking {
        val model = connected()
        model.saveRoom(0, "b", " Sleep ", "😴")
        eventually { first().name == "Sleep" }
        assertEquals("😴", first().emoji)
        assertTrue(first().nameEdited && first().emojiEdited)
    }

    @Test fun aTypedRoomNameSurvivesRefresh() = runBlocking {
        val model = connected()
        model.saveRoom(1, "m", "Greenhouse", null)
        eventually { setup()!!.second!!.name == "Greenhouse" }
        model.refresh()
        eventually { !model.loading }
        assertEquals("Greenhouse" to "⬆️", setup()!!.second!!.let { it.name to it.emoji })
    }

    @Test fun savingARoomUnchangedMarksNothingEdited() = runBlocking {
        // A name with spaces around it, as the Bridge may have it.
        fixture.gateway.bridge = { Reply.Ok(home.copy(rooms = listOf(Room("b", "Bedroom ", "gb"), Room("m", "Upstairs", "gm")))) }
        val model = model()
        file.session = session
        model.onOpen()
        eventually { setup()?.second != null && !model.loading }
        model.saveRoom(0, "b", null, null)
        model.saveRoom(1, "m", "Upstairs", "⬆️")
        delay(100)
        assertEquals("Bedroom " to false, first().name to first().nameEdited)
        assertEquals(false to false, setup()!!.second!!.nameEdited to setup()!!.second!!.emojiEdited)
    }

    @Test fun anotherRoomIsChosenFirstAndThenEdited() = runBlocking {
        val model = connected()
        model.saveRoom(0, "o", "Study", null)
        eventually { first().id == "o" && first().name == "Study" }
        assertEquals("💡", first().emoji)
        assertEquals(true to false, first().nameEdited to first().emojiEdited)
    }

    @Test fun aRestoredKeyEditorReadsTheBridge() = runBlocking {
        fixture.setUp()
        file.session = session
        val model = model(SavedStateHandle(mapOf("editing" to "film")))
        model.onOpen()
        eventually { model.bridge != null }
    }

    @Test fun aRestoredRoomDialogReadsTheBridge() = runBlocking {
        fixture.setUp()
        file.session = session
        val saved = SavedStateHandle()
        model(saved).pickRoom(1)
        val restored = model(saved)
        assertEquals(1, restored.picking)
        restored.onOpen()
        eventually { restored.bridge != null }
    }

    @Test fun aSaveOutlivesTheScreen() = runBlocking {
        var repaints = 0
        val model = model(repaint = { repaints++ })
        fixture.setUp()
        val letGo = holdStore()
        model.saveKey("film", "Cinema", "🍿", changeScene = false, sceneId = null)
        model.hide("gaming", true)
        model.saveRoom(0, "bed", "Sleep", null)
        finish(model)
        letGo()
        eventually { repaints == 3 }
        val keys = setup()!!.second!!.keys
        assertEquals("Cinema", keys.single { it.id == "film" }.name)
        assertTrue(keys.single { it.id == "gaming" }.hidden)
        assertEquals("Sleep", first().name)
    }

    @Test fun aLoginTheBridgeGaveIsStoredEvenIfCancelled() = runBlocking {
        val model = connected()
        fixture.store.update { it.copy(bridgeId = "ABC") }
        model.reconnect()
        pairing = { PairReply.Paired(session.copy(bridgeId = "XYZ")) }
        val letGo = holdStore()
        model.connect("10.0.0.3")
        model.cancelConnect()
        finish(model)
        letGo()
        eventually { file.session?.bridgeId == "XYZ" }
        assertEquals("XYZ", fixture.store.current().bridgeId)
    }

    @Test fun setupActionsCannotInterruptAnAcceptedPairing() = runBlocking {
        val model = connected()
        val letGo = holdStore()
        var attempts = 0
        pairing = {
            attempts++
            PairReply.Paired(session.copy(bridgeId = "XYZ"))
        }
        try {
            model.reconnect()
            model.connect("10.0.0.3")
            model.pickRoom(0)
            model.open("film")
            model.refresh()
            model.leaveReconnect()
            model.connect("10.0.0.4")

            assertNull(model.picking)
            assertNull(model.editing)
            assertEquals(false, model.loading)
            assertEquals(Connecting.Pressing("10.0.0.3"), model.connecting)
            assertEquals(1, attempts)
        } finally {
            letGo()
        }
        eventually { file.session?.bridgeId == "XYZ" && setup() != null && !model.loading }
    }

    @Test fun pairingRepaintsEvenWhenTheInitialReadFails() = runBlocking {
        val repainted = CompletableDeferred<Unit>()
        val model = model(repaint = { repainted.complete(Unit) })
        fixture.gateway.bridge = { Reply.Refused(Reason.NO_BRIDGE) }
        model.connect("10.0.0.2")
        eventually { model.problem == Problem.UNREACHABLE }
        assertTrue(repainted.isCompleted)
        assertEquals(true, model.connected)
        assertNull(setup())
    }

    @Test fun refreshingWithAnotherBridgeStoredDoesNotReuseItsSetup() = runBlocking {
        val model = connected()
        model.saveKey("film", "Cinema", "🍿", changeScene = false, sceneId = null)
        eventually { setup()?.second?.keys?.any { it.name == "Cinema" } == true }
        file.session = session.copy(bridgeId = "XYZ")
        model.refresh()
        eventually { fixture.store.current().bridgeId == "XYZ" && !model.loading }
        assertTrue(setup()!!.second!!.keys.none { it.name == "Cinema" })
    }

    @Test fun ifTheLoginCannotBeStoredTheOldSetupStays() = runBlocking {
        val model = connected()
        fixture.store.update { it.copy(offAtMillis = 99) }
        val before = fixture.store.current()
        model.reconnect()
        pairing = { PairReply.Paired(session.copy(bridgeId = "XYZ")) }
        file.onWrite = { throw IOException("full") }
        model.connect("10.0.0.3")
        eventually { model.notice == "Couldn't connect. Try again." }
        assertEquals(before, fixture.store.current())
        assertEquals(session, file.session)
        assertEquals(Connecting.Idle, model.connecting)
        assertEquals(false, model.loading)
    }

    @Test fun openingAKeyDuringConnectAgainStopsThePairing() = runBlocking {
        val model = connected()
        var tries = 0
        pairing = { tries++; PairReply.PressButton }
        model.reconnect()
        model.connect("10.0.0.2")
        eventually { tries > 2 }
        model.open("film")
        workEnds(model)
        val after = tries
        delay(50)
        assertEquals(after, tries)
        assertEquals(Connecting.Idle, model.connecting)
        assertEquals(false, model.reconnecting)
    }

    @Test fun leavingTheAppKeepsWaitingForTheButton() = runBlocking {
        var tries = 0
        pairing = { tries++; PairReply.PressButton }
        val model = model()
        model.connect("10.0.0.2")
        model.onLeave()
        val before = tries
        eventually { tries > before + 2 }
        model.cancelConnect()
    }
}
