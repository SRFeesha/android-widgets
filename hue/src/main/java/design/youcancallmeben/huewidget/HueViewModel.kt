package design.youcancallmeben.huewidget

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import design.youcancallmeben.huewidget.core.BridgeSetup
import design.youcancallmeben.huewidget.core.HueGateway
import design.youcancallmeben.huewidget.core.PairReply
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where connecting stands. */
sealed interface Connecting {
    data object Idle : Connecting
    data object Searching : Connecting
    data class Choose(val bridges: List<FoundBridge>) : Connecting
    data class Pressing(val host: String) : Connecting
}

/** Why the last read of rooms and scenes failed. */
enum class Problem { UNREACHABLE, PAIR_AGAIN, FAILED }

/** How long disconnecting waits for the Bridge to cancel a running timer. */
private const val CANCEL_MILLIS = 10_000L
private const val EDITING = "editing"
private const val PICKING = "picking"
internal const val DISCONNECTED = "Disconnected. To remove the app's access, go to account.meethue.com/apps."
internal const val TIMER_LEFT =
    "Disconnected, but the off timer may still be running and turn the lights off. " +
        "To remove the app's access, go to account.meethue.com/apps."
private const val NO_WIFI = "Connect your phone to your home Wi-Fi."

/**
 * What the app screen does. It reads from the Bridge and writes our own setup, never a light.
 * Disconnecting also cancels our timer on the Bridge.
 */
class HueViewModel(
    private val saved: SavedStateHandle,
    private val sessions: SessionStore,
    private val store: HueStore,
    private val gateway: () -> HueGateway,
    private val connector: Connector,
    /** Reads which rooms are on, now and then from now on. */
    private val readRooms: suspend () -> Unit,
    private val repaint: suspend () -> Unit,
    /** Wall clock: what stored times, such as the timer's end, are compared with. */
    private val now: () -> Long,
    /** Time since boot, for waiting: setting the clock does not move it. */
    private val elapsed: () -> Long,
    private val pollMillis: Long = POLL_MILLIS,
    private val cancelMillis: Long = CANCEL_MILLIS,
) : ViewModel() {
    val state: Flow<HueState> = store.state

    /** Null until the stored login has been looked at. */
    var connected by mutableStateOf<Boolean?>(null)
        private set
    var connecting by mutableStateOf<Connecting>(Connecting.Idle)
        private set
    /** Connecting again while the setup is kept. */
    var reconnecting by mutableStateOf(false)
        private set
    var notice by mutableStateOf("")
        private set
    /** The rooms and scenes as last read, for choosing from. */
    var bridge by mutableStateOf<BridgeSetup?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var problem by mutableStateOf<Problem?>(null)
        private set

    private var editingPlace by mutableStateOf<String?>(saved[EDITING])

    /** The id of the scene key whose editor is open. */
    val editing: String? get() = editingPlace

    private var pickingPlace by mutableStateOf<Int?>(saved[PICKING])

    /** The place, 0 or 1, whose room dialog is open. */
    val picking: Int? get() = pickingPlace

    private var connectJob: Job? = null
    private var readJob: Job? = null
    /** Moves on when the login changes, so that a late answer writes nothing. */
    @Volatile private var login = 0
    private var away = true
    private var committingPair = false
    private var disconnecting = false
    private val setupLocked: Boolean get() = committingPair || disconnecting

    fun onOpen() {
        if (!away) return
        away = false
        val mine = login
        viewModelScope.launch {
            val session = sessions.load()
            if (setupLocked || mine != login) return@launch
            connected = session != null
            if (session == null) return@launch
            val stored = store.current()
            if (setupLocked || mine != login) return@launch
            val sameBridge = stored.bridgeId.equals(session.bridgeId, ignoreCase = true)
            if (sameBridge) bestEffort { readRooms() }
            // A dialog restored after the process died has no rooms or scenes to offer yet.
            val restored = editing != null || picking != null
            val needsSetup = !sameBridge || stored.setup == null || (restored && bridge == null)
            if (mine == login && !loading && needsSetup) refresh()
        }
    }

    /** Waiting for the button goes on: the phone may be locked for the walk to the Bridge. */
    fun onLeave() {
        away = true
    }

    /** Reads rooms and scenes, and brings the setup up to date with them. */
    fun refresh() {
        if (setupLocked) return
        readJob?.cancel()
        val mine = login
        loading = true
        problem = null
        readJob = viewModelScope.launch {
            val session = sessions.load()
            if (session != null) {
                val stored = store.current()
                currentCoroutineContext().ensureActive()
                if (mine != login) return@launch
                if (!stored.bridgeId.equals(session.bridgeId, ignoreCase = true)) {
                    bridge = null
                    store.update {
                        if (mine == login) it.forBridge(session.bridgeId) else it
                    }
                }
                currentCoroutineContext().ensureActive()
                val reply = try {
                    gateway().setup()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Reply.Unclear
                }
                currentCoroutineContext().ensureActive()
                if (mine != login) return@launch
                when (reply) {
                    is Reply.Ok -> {
                        store.update {
                            if (mine != login) return@update it
                            val current = it.forBridge(session.bridgeId)
                            current.copy(
                                setup = current.setup?.let { setup -> refresh(setup, reply.value) }
                                    ?: defaultSetup(reply.value),
                            )
                        }
                        if (mine != login) return@launch
                        bridge = reply.value
                        changed()
                    }
                    is Reply.Refused -> problem = when (reply.reason) {
                        Reason.NO_BRIDGE -> Problem.UNREACHABLE
                        Reason.PAIR_AGAIN, Reason.WRONG_CERTIFICATE -> Problem.PAIR_AGAIN
                        Reason.FAILED -> Problem.FAILED
                    }
                    Reply.Unclear -> problem = Problem.FAILED
                }
            }
            if (mine == login) loading = false
        }
    }

    fun search() = connecting(Connecting.Searching) {
        if (!connector.onWifi()) return@connecting finishConnect(NO_WIFI)
        val found = connector.search()
        when (found.size) {
            0 -> finishConnect("No Bridge found. Try again, or type its address.")
            1 -> pairWith(found.single().host)
            else -> connecting = Connecting.Choose(found)
        }
    }

    fun connect(address: String) {
        val host = cleanAddress(address)
        if (host.isEmpty()) return
        connecting(Connecting.Pressing(host)) {
            if (!connector.onWifi()) return@connecting finishConnect(NO_WIFI)
            pairWith(host)
        }
    }

    fun cancelConnect() {
        if (setupLocked) return
        connectJob?.cancel()
        connecting = Connecting.Idle
    }

    fun reconnect() {
        if (setupLocked) return
        notice = ""
        close()
        closeRoom()
        reconnecting = true
    }

    fun leaveReconnect() {
        if (setupLocked) return
        cancelConnect()
        notice = ""
        reconnecting = false
    }

    private fun connecting(first: Connecting, action: suspend () -> Unit) {
        if (setupLocked) return
        connectJob?.cancel()
        notice = ""
        connecting = first
        connectJob = viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                finishConnect("Couldn't connect. Try again.")
            }
        }
    }

    private fun finishConnect(say: String) {
        connecting = Connecting.Idle
        notice = say
    }

    private suspend fun pairWith(host: String) {
        connecting = Connecting.Pressing(host)
        val reply = pairUntilPressed(elapsed, pollMillis) { connector.pair(host) }
        currentCoroutineContext().ensureActive()
        when (reply) {
            is PairReply.Paired -> paired(reply)
            PairReply.PressButton -> finishConnect("The button wasn't pressed in time. Try again.")
            is PairReply.Failed -> finishConnect(
                if (reply.reason == Reason.NO_BRIDGE) "Can't reach a Bridge at that address."
                else "Couldn't connect. Try again.",
            )
        }
    }

    /** The Bridge has given a login, so storing it is finished whatever happens to the screen. */
    private suspend fun paired(reply: PairReply.Paired) {
        committingPair = true
        login++
        readJob?.cancel()
        loading = false
        try {
            withContext(NonCancellable) {
                val bridgeId = reply.session.bridgeId
                var replaced: HueState? = null
                // Clear another Bridge's setup before publishing the new login.
                store.update {
                    if (it.bridgeId.equals(bridgeId, ignoreCase = true)) return@update it
                    replaced = it
                    HueState(bridgeId = bridgeId)
                }
                try {
                    sessions.save(reply.session)
                } catch (e: Exception) {
                    replaced?.let { before -> store.update { before } }
                    throw e
                }
                close()
                closeRoom()
                bridge = null
                connected = true
                reconnecting = false
                connecting = Connecting.Idle
                bestEffort { repaint() }
            }
        } finally {
            committingPair = false
        }
        refresh()
    }

    private fun HueState.forBridge(bridgeId: String): HueState =
        if (this.bridgeId.equals(bridgeId, ignoreCase = true)) this else HueState(bridgeId = bridgeId)

    fun disconnect() {
        if (disconnecting) return
        disconnecting = true
        login++
        val pairing = connectJob
        pairing?.cancel()
        readJob?.cancel()
        loading = false
        close()
        closeRoom()
        viewModelScope.launch {
            try {
                // Waiting for the Bridge takes a moment, and closing the screen must not stop halfway.
                withContext(NonCancellable) {
                    // A login being stored must not land after the clearing.
                    pairing?.join()
                    // A timer key tapped just now finishes first; one tapped later finds no login.
                    val timerGone = timerOperations.withLock {
                        cancelTimer().also { sessions.clear() }
                    }
                    store.update { HueState() }
                    bridge = null
                    problem = null
                    connecting = Connecting.Idle
                    reconnecting = false
                    connected = false
                    notice = if (timerGone) DISCONNECTED else TIMER_LEFT
                    bestEffort { repaint() }
                }
            } finally {
                disconnecting = false
            }
        }
    }

    /** Cancels a timer that is or may be running, asking once. False if it may still be running. Never stops a disconnect. */
    private suspend fun cancelTimer(): Boolean = try {
        !store.current().timerMayRun(now()) ||
            withTimeoutOrNull(cancelMillis) { gateway().cancelOffTimer() } is Reply.Ok
    } catch (_: Exception) {
        false
    }

    /** Opens the editor of the scene key [placeId], and reads the scenes it can choose from. */
    fun open(placeId: String) {
        if (setupLocked) return
        if (reconnecting) leaveReconnect()
        closeRoom()
        editingPlace = placeId
        saved[EDITING] = placeId
        refresh()
    }

    fun close() {
        editingPlace = null
        saved[EDITING] = null
    }

    fun saveKey(placeId: String, name: String, emoji: String, changeScene: Boolean, sceneId: String?) = edit { setup ->
        val named = renameKey(setup, placeId, name.trim(), emoji)
        val scenes = bridge ?: BridgeSetup(emptyList(), emptyList(), setup.allLightsId)
        if (changeScene) bindScene(named, placeId, sceneId, scenes) else named
    }

    fun hide(placeId: String, hidden: Boolean) = edit { hideKey(it, placeId, hidden) }

    /** Opens the room dialog of [place], and reads the rooms it can choose from. */
    fun pickRoom(place: Int) {
        if (setupLocked) return
        if (reconnecting) leaveReconnect()
        pickingPlace = place
        saved[PICKING] = place
        refresh()
    }

    fun closeRoom() {
        pickingPlace = null
        saved[PICKING] = null
    }

    /** Puts [roomId] in [place], then applies the edits. A null name or emoji was not typed. */
    fun saveRoom(place: Int, roomId: String, name: String?, emoji: String?) {
        val rooms = bridge
        edit { setup ->
            val chosen = rooms?.let { chooseRoom(setup, place, roomId, it) } ?: setup
            val room = (if (place == 0) chosen.first else chosen.second)?.takeIf { it.id == roomId }
                ?: return@edit setup
            renameRoom(chosen, roomId, name?.trim() ?: room.name, emoji ?: room.emoji)
        }
    }

    /** Stores a change to the setup, also when the screen closes right after asking for it. */
    private fun edit(change: (Setup) -> Setup) {
        if (setupLocked) return
        val mine = login
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                store.update { if (mine == login) it.copy(setup = it.setup?.let(change)) else it }
                if (mine == login) changed()
            }
        }
    }

    private suspend fun changed() {
        bestEffort { repaint() }
        bestEffort { readRooms() }
    }
}
