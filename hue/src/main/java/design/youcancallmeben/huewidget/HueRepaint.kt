package design.youcancallmeben.huewidget

import android.content.Context
import androidx.glance.appwidget.updateAll
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import design.youcancallmeben.widgetkit.ButtonSnapshot
import design.youcancallmeben.widgetkit.KeyState
import design.youcancallmeben.widgetkit.RepaintingWorker
import java.util.concurrent.TimeUnit

/** A state dated further ahead than this was written before the clock was set back. */
private const val AHEAD_MILLIS = 60_000L

private fun KeyEvent.over(now: Long): Boolean {
    val state = when (kind) {
        KeyKind.SENDING -> KeyState.SENDING
        KeyKind.DONE -> KeyState.SUCCEEDED
        KeyKind.FAILED -> KeyState.FAILED
    }
    return ButtonSnapshot(state, atMillis).effective(now) == KeyState.IDLE
}

/** Without the key states and the countdown that are over, and with a send nobody finished written down as unsure. */
internal fun HueState.expired(now: Long): HueState = copy(
    keys = keys.keys.mapNotNull { id ->
        if (keys.getValue(id).atMillis - now > AHEAD_MILLIS) return@mapNotNull null
        keyEvent(id, now)?.takeUnless { it.over(now) }?.let { id to it }
    }.toMap(),
    offAtMillis = countdown(now),
)

/** When what the widget shows next changes by itself, or null if it doesn't. */
internal fun HueState.nextChange(now: Long): Long? {
    val ends = keys.keys.mapNotNull { id ->
        val event = keyEvent(id, now) ?: return@mapNotNull null
        // The first moment at which it reads differently.
        event.atMillis + 1 + when (event.kind) {
            KeyKind.SENDING -> 30_000L
            KeyKind.DONE -> 4_000L
            KeyKind.FAILED -> 60_000L
        }
    } + listOfNotNull(offAtMillis?.plus(1))
    return ends.filter { it > now }.minOrNull()
}

/** Draws every widget, and arranges to draw them again when what they show runs out. */
internal suspend fun repaintHue(context: Context) {
    val now = HueGraph.now()
    bestEffort {
        val due = HueGraph.store(context).current().nextChange(now) ?: return@bestEffort
        val request = OneTimeWorkRequestBuilder<RepaintWorker>().setInitialDelay(due - now, TimeUnit.MILLISECONDS).build()
        // Named after its moment: a job is never replaced, not even by the one that is running.
        WorkManager.getInstance(context).enqueueUniqueWork("repaint@$due", ExistingWorkPolicy.KEEP, request).await()
    }
    HueWidget().updateAll(context)
}

class RepaintWorker(context: Context, params: WorkerParameters) : RepaintingWorker(context, params) {
    override suspend fun expire(now: Long): Boolean {
        HueGraph.store(applicationContext).update { it.expired(HueGraph.now()) }
        // Each repaint arranges the next one.
        return false
    }

    override suspend fun repaint() = HueGraph.repaint()
}
