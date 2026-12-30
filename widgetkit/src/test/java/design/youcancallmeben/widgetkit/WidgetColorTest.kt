package design.youcancallmeben.widgetkit

import android.app.Application
import android.graphics.Color
import androidx.core.graphics.ColorUtils
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class WidgetColorTest {
    private fun color(id: Int) = RuntimeEnvironment.getApplication().getColor(id)

    private fun assertReadable(text: Int, face: Int) {
        val ratio = ColorUtils.calculateContrast(color(text), color(face))
        assertTrue("$ratio:1", ratio >= 4.5)
    }

    private fun assertEveryWordIsReadableOnItsOpaqueFace() {
        for (face in listOf(GRAPHITE.face, GRAPHITE.pressed, GRAPHITE.failed)) assertEquals(255, Color.alpha(color(face)))
        assertReadable(GRAPHITE.ink, GRAPHITE.face)
        assertReadable(GRAPHITE.ink, GRAPHITE.pressed)
        assertReadable(GRAPHITE.success, GRAPHITE.face)
        assertReadable(GRAPHITE.light, GRAPHITE.failed)
    }

    @Test fun theCardLetsTheWallpaperThroughByDay() {
        assertTrue(Color.alpha(color(GRAPHITE.card)) in 153..242)
        assertEveryWordIsReadableOnItsOpaqueFace()
    }

    @Test @Config(qualifiers = "night") fun graphiteStaysSolid() {
        assertEquals(Color.parseColor("#242529"), color(GRAPHITE.card))
    }
}
