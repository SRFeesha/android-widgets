package design.youcancallmeben.huewidget

import android.app.Application
import android.os.Looper
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioTrack
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class KeyClickTest {
    @Test fun aKeyPressClicks() {
        val fixture = HueFixture()
        val clicked = CountDownLatch(1)
        val listener = ShadowAudioTrack.OnAudioDataWrittenListener { _, _, _ -> clicked.countDown() }
        ShadowAudioTrack.addAudioDataListener(listener)
        try {
            // A tap from a widget that is out of date: it sends nothing, but the key was pressed.
            fixture.context.sendBroadcast(hueTapIntent(fixture.context, "room:bed", "stale", 1))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(clicked.await(5, TimeUnit.SECONDS))
        } finally {
            ShadowAudioTrack.removeAudioDataListener(listener)
        }
    }
}
