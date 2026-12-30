package design.youcancallmeben.robowidget

import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.actionParametersOf
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private class Idle(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork() = Result.success()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class KeyClickTest {
    @Test fun aKeyPressClicks() {
        val context = RuntimeEnvironment.getApplication()
        // No send job runs: only the tap itself is under test.
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, name: String, params: WorkerParameters): ListenableWorker =
                    Idle(appContext, params)
            }).build(),
        )
        val clicked = CountDownLatch(1)
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, _, _ -> clicked.countDown() }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            runBlocking {
                TapWidgetAction().onAction(context, object : GlanceId {}, actionParametersOf(targetParameter to "dock"))
            }
            assertTrue(clicked.await(5, TimeUnit.SECONDS))
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }
}
