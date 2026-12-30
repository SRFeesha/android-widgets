package design.youcancallmeben.huewidget

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import design.youcancallmeben.huewidget.core.Reply
import java.util.concurrent.TimeUnit

private const val AFTER_TIMER_MILLIS = 5_000L
/** The Bridge may still report the old state right after a change. */
private const val AFTER_TAP_MILLIS = 2_000L

/** Reads both rooms again. For when the app opens. */
suspend fun refreshRooms(context: Context) {
    // A read already on its way may be from before whatever prompted this one.
    WorkManager.getInstance(context)
        .enqueueUniqueWork("rooms", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<RoomReadJob>().build())
        .await()
}

internal suspend fun readRoomsAfterTap(context: Context) {
    val request = OneTimeWorkRequestBuilder<RoomReadJob>()
        .setInitialDelay(AFTER_TAP_MILLIS, TimeUnit.MILLISECONDS)
        .build()
    // Its own name, so that opening the app doesn't swap it for a read that is too early.
    WorkManager.getInstance(context).enqueueUniqueWork("rooms-after-tap", ExistingWorkPolicy.REPLACE, request).await()
}

/** A wall switch or another app can change the lights, so they are also read now and then. */
suspend fun scheduleRoomReads(context: Context) {
    val request = PeriodicWorkRequestBuilder<RoomReadJob>(30, TimeUnit.MINUTES)
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
        .build()
    WorkManager.getInstance(context)
        .enqueueUniquePeriodicWork("rooms-periodic", ExistingPeriodicWorkPolicy.KEEP, request)
        .await()
}

internal suspend fun readRoomsAfterTimer(context: Context, offAtMillis: Long) {
    val delay = (offAtMillis - HueGraph.now()).coerceAtLeast(0) + AFTER_TIMER_MILLIS
    val request = OneTimeWorkRequestBuilder<RoomReadJob>().setInitialDelay(delay, TimeUnit.MILLISECONDS).build()
    WorkManager.getInstance(context).enqueueUniqueWork("timer-end", ExistingWorkPolicy.REPLACE, request).await()
}

/** Reads, never changes. What it can't read stays as it was, without a word. */
class RoomReadJob(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        bestEffort {
            val store = HueGraph.store(applicationContext)
            val before = store.current()
            val rooms = before.setup?.rooms ?: return@bestEffort
            val read = mutableMapOf<String, Boolean>()
            for (room in rooms) {
                bestEffort {
                    (HueGraph.gateway.isOn(room.groupedLightId) as? Reply.Ok)?.let { read[room.id] = it.value }
                }
            }
            store.update {
                // A room tapped since the reads began may have been read before the change.
                val current = read.filterKeys { id -> it.roomTaps[id] == before.roomTaps[id] }
                it.copy(
                    roomsOn = it.roomsOn + current,
                    offAtMillis = it.offAtMillis?.takeIf { _ -> it.timerRunning(HueGraph.now()) },
                )
            }
            bestEffort { HueGraph.repaint() }
        }
        return Result.success()
    }
}
