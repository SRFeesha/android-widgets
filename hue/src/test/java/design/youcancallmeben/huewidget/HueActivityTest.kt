package design.youcancallmeben.huewidget

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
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

    @Test fun aPlainLaunchOpensNoEditor() {
        val controller = Robolectric.buildActivity(HueActivity::class.java, place(null)).setup()
        assertNull(controller.get().model().editing)
    }
}
