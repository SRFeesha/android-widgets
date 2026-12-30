package design.youcancallmeben.widgetkit

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import java.util.concurrent.TimeUnit

/** A repaint in [seconds], by the app's own [RepaintingWorker]. */
inline fun <reified W : RepaintingWorker> repaintAfter(seconds: Long): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<W>()
        .setInitialDelay(seconds, TimeUnit.SECONDS)
        .build()

/** Clears key states that have had their time and draws the widget again. */
abstract class RepaintingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /** Drops states that are over. True when some remain, for another look in a minute. */
    protected abstract suspend fun expire(now: Long): Boolean

    protected abstract suspend fun repaint()

    final override suspend fun doWork(): Result {
        bestEffort {
            if (expire(System.currentTimeMillis())) {
                val again = OneTimeWorkRequest.Builder(javaClass).setInitialDelay(61, TimeUnit.SECONDS).build()
                WorkManager.getInstance(applicationContext).enqueue(again).await()
            }
        }
        bestEffort { repaint() }
        return Result.success()
    }
}
