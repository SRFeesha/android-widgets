package design.youcancallmeben.huewidget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
import design.youcancallmeben.huewidget.core.HueActions
import design.youcancallmeben.huewidget.core.HueGateway
import design.youcancallmeben.huewidget.core.HueTap
import design.youcancallmeben.huewidget.core.Reply
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.TapResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val KEY = "key"
private const val TAPPED = "tap"
private const val TAPPED_ELAPSED = "tap_elapsed"
private const val BOOT = "tap_boot"
private const val TARGET = "target"
private const val SESSION_REVISION = "session_revision"
private const val SEND_WITHIN_MILLIS = 20_000L
private const val FAILED = "Failed"
private const val CONNECT = "Connect Bridge"

// WorkManager keeps one job per key. These two keys, and disconnecting, also share the Bridge timer
// and its local state.
internal val timerOperations = Mutex()

private suspend fun tapConnection(context: Context, state: HueState): TapConnection? =
    if (HueGraph.testStore != null) state.fixtureTapConnection() else SessionStore(context).tapConnection()

/** Accept only the action that was rendered, then queue one job with the same binding. */
internal suspend fun tapHue(
    context: Context,
    keyFingerprint: String,
    targetFingerprint: String,
    renderedRevision: Long,
    click: () -> Unit = {},
) {
    val tapped = HueGraph.now()
    val tappedElapsed = HueGraph.elapsed()
    val boot = HueGraph.boot(context)
    // Only now: a click that stalls must not push back the 20 seconds.
    click()
    val store = HueGraph.store(context)
    val state = store.current()
    val connection = tapConnection(context, state) ?: return bestEffort { HueGraph.repaint() }
    // After process death the revision starts at zero. The persisted credential fingerprint
    // remains the binding in that case, so an unchanged widget still works.
    if (connection.revision != 0L && connection.revision != renderedRevision) return bestEffort { HueGraph.repaint() }
    val keyId = state.tapKey(keyFingerprint) ?: return bestEffort { HueGraph.repaint() }
    val sending = KeyEvent(KeyKind.SENDING, "", tapped)
    var accepted = false
    var before: KeyEvent? = null
    store.update { current ->
        accepted = connection.revision == SessionStore.changes.value &&
            current.tapTarget(keyId, HueGraph.now(), connection)?.fingerprint == targetFingerprint &&
            current.keyEvent(keyId, tapped)?.kind != KeyKind.SENDING
        if (!accepted) return@update current
        before = current.keys[keyId]
        current.copy(keys = current.keys + (keyId to sending))
    }
    if (!accepted) return bestEffort { HueGraph.repaint() }
    val manager = WorkManager.getInstance(context)
    val request = tapRequest(keyFingerprint, tapped, tappedElapsed, boot, targetFingerprint, connection.revision)
    manager.enqueueUniqueWork("tap:$keyFingerprint", ExistingWorkPolicy.KEEP, request).await()
    // KEEP may decline a tap while the previous job is finishing.
    if (manager.getWorkInfoByIdFlow(request.id).first() == null) {
        store.update { current ->
            if (current.keys[keyId] != sending) return@update current
            current.copy(keys = before?.let { current.keys + (keyId to it) } ?: (current.keys - keyId))
        }
    }
    bestEffort { HueGraph.repaint() }
}

internal fun tapRequest(
    keyFingerprint: String,
    tapped: Long,
    tappedElapsed: Long,
    boot: Int,
    targetFingerprint: String,
    sessionRevision: Long,
): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<TapJob>()
        .setInputData(
            workDataOf(
                KEY to keyFingerprint, TAPPED to tapped, TAPPED_ELAPSED to tappedElapsed, BOOT to boot,
                TARGET to targetFingerprint, SESSION_REVISION to sessionRevision,
            ),
        )
        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        .build()

/** Sends one tap, at most once, and writes down on its key what came of it. */
class TapJob(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val store = HueGraph.store(context)
    private val tapped get() = inputData.getLong(TAPPED, 0)
    private val targetFingerprint get() = inputData.getString(TARGET)

    override suspend fun doWork(): Result {
        val keyFingerprint = inputData.getString(KEY) ?: return Result.failure()
        // Old jobs have no rendered binding, so they cannot send.
        if (targetFingerprint == null) return Result.failure()
        val keyId = store.current().tapKey(keyFingerprint) ?: return Result.success()
        val result = if (keyId == TIMER_KEY || keyId == ALL_OFF_KEY) {
            timerOperations.withLock { send(keyId) }
        } else {
            send(keyId)
        }
        bestEffort { HueGraph.repaint() }
        // Also after an unclear answer: reading is how we find out.
        if (result != null && result !is TapResult.Refused) readAfter(result)
        return Result.success()
    }

    private fun inTime(): Boolean {
        val boot = inputData.getInt(BOOT, -1)
        val tappedElapsed = inputData.getLong(TAPPED_ELAPSED, 0)
        // Both clocks: the time since boot starts over after a reboot, and the other can be set back.
        return (boot == -1 || boot == HueGraph.boot(applicationContext)) &&
            HueGraph.now() - tapped in 0..SEND_WITHIN_MILLIS &&
            HueGraph.elapsed() - tappedElapsed in 0..SEND_WITHIN_MILLIS
    }

    private suspend fun send(keyId: String): TapResult? {
        // Before the binding is compared: after process death it may not match, and whether the
        // first try sent is still unknown.
        if (runAttemptCount > 0) {
            checkRestarted(keyId)
            return null
        }
        val state = store.current()
        val connection = tapConnection(applicationContext, state)
        val checkedAt = HueGraph.now()
        val target = connection?.let { state.tapTarget(keyId, checkedAt, it) }
        if (connection == null || connection.revision != inputData.getLong(SESSION_REVISION, -1) ||
            target == null || target.fingerprint != targetFingerprint
        ) {
            discard(keyId)
            return null
        }
        fun stillBound(current: HueState, now: Long) =
            connection.revision == SessionStore.changes.value &&
                current.tapTarget(keyId, now, connection)?.fingerprint == targetFingerprint

        /** [timer] is what the Bridge's countdown is now, [change] what else the tap did. */
        suspend fun record(event: KeyEvent, timer: (HueState) -> HueState, change: (HueState) -> HueState) {
            bestEffort {
                store.update { current ->
                    fun HueState.withEvent() =
                        if (keys[keyId] != state.keys[keyId]) this else copy(keys = keys + (keyId to event))
                    if (!stillBound(current, checkedAt)) {
                        // Connected again during the send: the key may no longer mean the same, but the
                        // timer is still on this Bridge. Another Bridge never gets it.
                        if (!connection.matches(current)) return@update current.withoutSending(keyId)
                        val kept = timer(current)
                        // The timer key has to say so when nobody knows whether a countdown runs.
                        return@update if (keyId == TIMER_KEY && event.text == CHECK_LIGHTS) kept.withEvent()
                        else kept.withoutSending(keyId)
                    }
                    // A repaint may have expired the Sending label while a confirmed reply
                    // was arriving. Still record what the Bridge did before releasing the timer lock.
                    timer(change(current)).withEvent()
                }
            }
        }
        val startsTimer = target.tap == HueTap.Timer(running = false)
        fun HueState.mayRun(until: Long?) = if (startsTimer) copy(offMaybeUntilMillis = until) else this
        /** Certainly not started: only an earlier doubt is left. */
        fun HueState.notStarted() = mayRun(state.offMaybeUntilMillis)
        /** The Bridge had the request by now at the latest, so it runs out by then. */
        fun HueState.maybeStarted() = mayRun(HueGraph.now() + HueGraph.timerSeconds * 1_000L)

        suspend fun failed(
            text: String,
            timer: (HueState) -> HueState = { it },
            change: (HueState) -> HueState = { it },
        ) = record(KeyEvent(KeyKind.FAILED, text, HueGraph.now()), timer, change)
        suspend fun done(
            text: String,
            timer: (HueState) -> HueState = { it },
            change: (HueState) -> HueState = { it },
        ) = record(KeyEvent(KeyKind.DONE, text, HueGraph.now()), timer, change)

        if (!inTime()) {
            failed(FAILED)
            return null
        }

        val touched = target.rooms
        fun HueState.tapped() = copy(roomTaps = roomTaps + touched.associateWith { (roomTaps[it] ?: 0) + 1 })
        var sent = false
        var recorded = false
        try {
            // Written down before sending, so that no way of losing the answer forgets the timer.
            if (startsTimer) {
                store.update {
                    val latestEnd = tapped + SEND_WITHIN_MILLIS + HueGraph.timerSeconds * 1_000L
                    if (stillBound(it, checkedAt)) it.mayRun(latestEnd) else it
                }
            }
            val result = coroutineScope {
                val latest = AtomicReference(state)
                val observer = launch(start = CoroutineStart.UNDISPATCHED) { store.state.collect { latest.set(it) } }
                val guard = TapGuard(
                    connection.fingerprint,
                    stillCurrent = { isActive && inTime() && stillBound(latest.get(), HueGraph.now()) },
                    recheck = { inTime() && stillBound(store.current(), HueGraph.now()) },
                )
                try {
                    withContext(guard) {
                        HueActions(CheckedGateway(HueGraph.gateway, guard), HueGraph.now, HueGraph.timerSeconds)
                            .perform(target.tap) { guard.stillCurrent().also { if (it) sent = true } }
                    }
                } finally {
                    observer.cancel()
                }
            }
            // Keep the timer lock until the known outcome is reflected in local state, even on cancellation.
            withContext(NonCancellable) {
                when (result) {
                    is TapResult.RoomNow -> done(if (result.on) "On" else "Off") {
                        it.tapped().copy(roomsOn = it.roomsOn + touched.associateWith { result.on })
                    }
                    TapResult.SceneSet -> done("Set") {
                        it.tapped().copy(roomsOn = it.roomsOn + touched.associateWith { true })
                    }
                    is TapResult.AllOff -> done(
                        "Off",
                        timer = {
                            val gone = result.timerGone && it.offAtMillis == state.offAtMillis
                            it.copy(
                                offAtMillis = if (gone) null else it.offAtMillis,
                                offMaybeUntilMillis = if (result.timerGone) null else it.offMaybeUntilMillis,
                            )
                        },
                    ) { it.tapped().copy(roomsOn = it.roomsOn + touched.associateWith { false }) }
                    is TapResult.TimerSet -> done(
                        "Off at ${clock(result.offAtMillis)}",
                        timer = { it.copy(offAtMillis = result.offAtMillis, offMaybeUntilMillis = null) },
                    )
                    TapResult.TimerCancelled ->
                        done("Cancelled", timer = { it.copy(offAtMillis = null, offMaybeUntilMillis = null) })
                    is TapResult.Dimmed -> done("${result.percent}%") {
                        it.tapped().copy(roomsOn = it.roomsOn + touched.associateWith { true })
                    }
                    TapResult.NothingToDim -> done("Off")
                    is TapResult.Refused -> failed(
                        when (result.reason) {
                            Reason.NO_BRIDGE -> "No Bridge"
                            Reason.PAIR_AGAIN, Reason.WRONG_CERTIFICATE -> CONNECT
                            Reason.FAILED -> FAILED
                        },
                        timer = { it.notStarted() },
                    )
                    TapResult.Unclear -> failed(CHECK_LIGHTS, timer = { it.maybeStarted() }) { it.tapped() }
                }
                recorded = true
            }
            return result
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                if (!recorded) failed(
                    if (sent) CHECK_LIGHTS else FAILED,
                    timer = { if (sent) it.maybeStarted() else it.notStarted() },
                )
                bestEffort { HueGraph.repaint() }
            }
            throw e
        } catch (_: Exception) {
            failed(if (sent) CHECK_LIGHTS else FAILED, timer = { if (sent) it.maybeStarted() else it.notStarted() })
            return null
        }
    }

    /** Says so on the key, unless something newer already has. Sends nothing. */
    private suspend fun checkRestarted(keyId: String) = bestEffort {
        store.update { current ->
            if ((current.keys[keyId]?.atMillis ?: 0) > tapped) return@update current
            current.copy(keys = current.keys + (keyId to KeyEvent(KeyKind.FAILED, CHECK_LIGHTS, HueGraph.now())))
        }
    }

    private fun HueState.withoutSending(keyId: String): HueState =
        if (keys[keyId] == KeyEvent(KeyKind.SENDING, "", tapped)) copy(keys = keys - keyId) else this

    private suspend fun discard(keyId: String) = bestEffort { store.update { it.withoutSending(keyId) } }

    private suspend fun readAfter(result: TapResult) {
        bestEffort { readRoomsAfterTap(applicationContext) }
        bestEffort { scheduleRoomReads(applicationContext) }
        if (result is TapResult.TimerSet) bestEffort { readRoomsAfterTimer(applicationContext, result.offAtMillis) }
    }
}

/** Re-read local state before each step, including the write after a room-state read. */
private class CheckedGateway(private val gateway: HueGateway, private val guard: TapGuard) : HueGateway {
    override suspend fun setup() = checked { gateway.setup() }
    override suspend fun isOn(groupedLightId: String) = checked { gateway.isOn(groupedLightId) }
    override suspend fun setOn(groupedLightId: String, on: Boolean) = checked { gateway.setOn(groupedLightId, on) }
    override suspend fun recall(sceneId: String) = checked { gateway.recall(sceneId) }
    override suspend fun startOffTimer(seconds: Int) = checked { gateway.startOffTimer(seconds) }
    override suspend fun cancelOffTimer() = checked { gateway.cancelOffTimer() }
    override suspend fun lights(roomId: String) = checked { gateway.lights(roomId) }
    override suspend fun setBrightness(lightId: String, percent: Double) =
        checked { gateway.setBrightness(lightId, percent) }

    private suspend fun <T> checked(call: suspend () -> Reply<T>): Reply<T> =
        if (guard.recheck()) call() else Reply.Refused(Reason.FAILED)
}

internal fun clock(millis: Long): String =
    DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
