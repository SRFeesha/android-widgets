package design.youcancallmeben.huewidget

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class HueActivityTest {
    private fun place(id: String?) = Intent(RuntimeEnvironment.getApplication(), HueActivity::class.java)
        .apply { if (id != null) putExtra(EXTRA_PLACE, id) }

    private fun HueActivity.model() = ViewModelProvider(this)[HueViewModel::class.java]

    @Test fun thePlaceExtraOpensItsEditorAlsoWhenTheAppIsOpen() {
        val controller = Robolectric.buildActivity(HueActivity::class.java, place("film")).setup()
        assertEquals("film", controller.get().model().editing)
        controller.newIntent(place("low"))
        assertEquals("low", controller.get().model().editing)
    }

    @Test fun recreatingDoesNotOpenAClosedEditorAgain() {
        val controller = Robolectric.buildActivity(HueActivity::class.java, place("film")).setup()
        controller.get().model().close()
        controller.recreate()
        assertNull(controller.get().model().editing)
    }

    @Test fun thereIsOnlyEverOneCopyOfTheScreen() {
        val context = RuntimeEnvironment.getApplication()
        val info = context.packageManager.getActivityInfo(ComponentName(context, HueActivity::class.java), 0)
        assertEquals(ActivityInfo.LAUNCH_SINGLE_TASK, info.launchMode)
    }

    /** The countdown is stored as wall-clock time, so the screen must compare it with that clock. */
    @Test fun disconnectingLeavesATimerThatRanOutAlone() {
        val fixture = HueFixture()
        fixture.now = System.currentTimeMillis()
        runBlocking { fixture.setUp { it.copy(offAtMillis = fixture.now - 1) } }
        val model = Robolectric.buildActivity(HueActivity::class.java, place(null)).setup().get().model()
        model.disconnect()
        val until = System.nanoTime() + 5_000_000_000
        while (model.notice.isEmpty() && System.nanoTime() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertEquals(emptyList<String>(), fixture.gateway.changes)
        assertEquals(DISCONNECTED, model.notice)
    }

    @Test fun aPlainLaunchOpensNoEditor() {
        val controller = Robolectric.buildActivity(HueActivity::class.java, place(null)).setup()
        assertNull(controller.get().model().editing)
    }
}
