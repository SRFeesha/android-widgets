package design.youcancallmeben.huewidget

import android.app.Application
import android.graphics.Color
import design.youcancallmeben.widgetkit.CardLayout
import design.youcancallmeben.widgetkit.KeyArtwork
import design.youcancallmeben.widgetkit.all
import design.youcancallmeben.widgetkit.layers
import design.youcancallmeben.widgetkit.WidgetAppearance
import design.youcancallmeben.widgetkit.maxCardPixels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HueStyleTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val state = HueState(setup = testSetup)

    private fun card(state: HueState = this.state) = hueCard(state, connected = true, now = 0, width = 226f, height = 339f)
    private fun colors() = card().colors
    private fun assertColor(hex: String, id: Int) = assertEquals(Color.parseColor(hex), context.getColor(id))

    @Test @Config(qualifiers = "night")
    fun nightIsGraphiteWithIvoryFailures() = with(colors()) {
        assertColor("#242529", card)
        assertColor("#090A0B", ring)
        assertColor("#232427", rim)
        assertColor("#505154", face)
        assertColor("#434447", pressed)
        assertColor("#EEEAE1", failed)
        assertColor("#202022", light)
        assertColor("#F6F4EE", ink)
        assertColor("#FFAB73", success)
    }

    @Test @Config(qualifiers = "notnight")
    fun byDaySuccessIsBurntOrange() = assertColor("#9A3A0C", colors().success)

    @Test fun roomsAndScenesShareTheControlFaceWhenOff() {
        val card = card()
        assertEquals(8f, card.radius)
        for (key in card.rows.flatten()) assertEquals(key.id, design.youcancallmeben.widgetkit.KeyFaceColor.Wallpaper, key.face)
    }

    @Test fun everyStateFitsTheLayerAndBitmapLimits() {
        val ids = card().rows.flatten().map { it.id }
        for (kind in KeyKind.entries) {
            val card = card(state.copy(keys = ids.associateWith { KeyEvent(kind, "Set", 0) }, roomsOn = mapOf("top" to true)))
            val layout = CardLayout(card.width, card.height, card)
            for ((dpi, screen) in listOf(420 to 1080 * 2400, 640 to 1440 * 3120)) {
                val drawing = KeyArtwork(context, WidgetAppearance(1f, dpi), maxCardPixels(screen, 2)).draw(layout)
                // Glance drops the eleventh child of a box, and each part is one.
                assertTrue("$kind: ${drawing.still.size} still layers", drawing.still.size <= 10)
                val bytes = drawing.all.sumOf { it.bitmap.allocationByteCount }
                assertTrue("$kind $dpi dpi: $bytes", 2L * bytes < 6L * screen)
            }
        }
    }
}
