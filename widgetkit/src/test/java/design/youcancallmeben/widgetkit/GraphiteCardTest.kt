package design.youcancallmeben.widgetkit

import android.app.Application
import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GraphiteCardTest {
    /** Any distinct ids will do: these tests read the layers' shapes and which color each one asks for. */
    private val colors = GraphiteColors(1, 2, 3, 4, 5, 6, 7, 8, 9)
    private val lit = KeyFaceColor.Fixed(Color.parseColor("#FFE3A3"), Color.parseColor("#FFF3D2"), Color.parseColor("#292524"))

    private fun key(
        state: KeyState = KeyState.IDLE, label: String = "",
        face: KeyFaceColor = KeyFaceColor.Wallpaper,
    ) = KeySpec("key", 1, KeyArt.None, "", label, state, "key", face)

    private fun card(vararg keys: KeySpec) = CardSpec(
        width = 226f, height = 100f, margin = 11f, gap = 5f, rowGap = 8f, radius = 8f, icon = 22f, text = 10f,
        rows = listOf(keys.toList()), colors = colors,
    )

    private fun layers(spec: CardSpec) = KeyArtwork(RuntimeEnvironment.getApplication(), WidgetAppearance(1f, 320))
        .layers(CardLayout(spec.width, spec.height, spec))

    private fun drawn(spec: CardSpec) = CardLayout(spec.width, spec.height, spec).keys[0].drawn

    /** The alpha of [part] at a point given in card units. */
    private fun List<CardLayer>.alpha(part: CardPart, x: Float, y: Float) =
        Color.alpha(single { it.part == part }.bitmap.getPixel((x * 2).toInt(), (y * 2).toInt()))

    @Test fun successWordsLieAboveTheInkAndTheCardKeepsTenLayers() {
        val every = KeyState.entries.map { key(it, "Words") } + key(label = "On", face = lit)
        val layers = layers(card(*every.toTypedArray()))
        assertTrue(layers.size <= 10)
        val order = layers.map { it.part }
        assertTrue(order.indexOf(CardPart.SUCCESS) > order.indexOf(CardPart.INK))
        assertEquals(CardPart.FIXED, order.last())
        assertEquals(colors.success, layers.single { it.part == CardPart.SUCCESS }.tint)
        assertEquals(colors.face, layers.single { it.part == CardPart.FACE }.tint)
        assertNull(layers.last().tint)
    }

    @Test fun theCardCornerIsTighter() {
        assertEquals(255, layers(card(key())).alpha(CardPart.CARD, 7f, 7f))
    }

    @Test fun theFaceSitsAboveAnEdgeFourUnitsDeep() {
        val spec = card(key())
        val at = drawn(spec)
        val x = at.left + at.width / 2
        val layers = layers(spec)
        assertEquals(255, layers.alpha(CardPart.FACE, x, at.bottom - 5))
        assertEquals(0, layers.alpha(CardPart.FACE, x, at.bottom - 3))
        assertEquals(255, layers.alpha(CardPart.RIM, x, at.bottom - 3))
    }

    @Test fun aSendingFaceStaysUp() {
        val spec = card(key(KeyState.SENDING))
        val at = drawn(spec)
        val x = at.left + at.width / 2
        val layers = layers(spec)
        assertEquals(255, layers.alpha(CardPart.PRESSED, x, at.top + 2))
        assertEquals(255, layers.alpha(CardPart.PRESSED, x, at.bottom - 5))
        assertEquals(0, layers.alpha(CardPart.PRESSED, x, at.bottom - 3))
    }

    @Test fun aSendingFaceIsDarkerThanAnIdleOneByDayAndAtNight() {
        fun darker(context: android.content.Context) {
            fun light(id: Int) = Color.luminance(context.getColor(id))
            assertTrue(light(GRAPHITE.pressed) < light(GRAPHITE.face))
        }
        val context = RuntimeEnvironment.getApplication()
        darker(context)
        val night = android.content.res.Configuration(context.resources.configuration).apply {
            uiMode = android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        darker(context.createConfigurationContext(night))
    }

    @Test fun aLitKeyGivesUpItsColorsAndInkWhileSending() {
        val spec = card(key(KeyState.SENDING, "Sending", face = lit))
        val layers = layers(spec)
        assertTrue(layers.any { it.part == CardPart.PRESSED })
        // Ink on the tinted layer: fixed dark ink would be lost on the Graphite face.
        assertTrue(layers.any { it.part == CardPart.INK })
    }

    @Test fun onlyTheKeyLiesInItsMovingLayers() {
        val spec = card(key())
        val drawing = KeyArtwork(RuntimeEnvironment.getApplication(), WidgetAppearance(1f, 320))
            .draw(CardLayout(spec.width, spec.height, spec))
        assertEquals(listOf(CardPart.CARD, CardPart.RING, CardPart.RIM), drawing.still.map { it.part })
        assertEquals(listOf(CardPart.FACE, CardPart.FIXED), drawing.keys.single().map { it.part })
        assertEquals((drawn(spec).width * 2), drawing.keys.single()[0].bitmap.width.toFloat(), 1f)
    }

    @Test fun anIdleFaceIsOpaque() {
        val spec = card(key())
        val at = drawn(spec)
        assertEquals(255f, layers(spec).alpha(CardPart.FACE, at.left + at.width / 2, at.top + at.height / 2).toFloat(), 1f)
    }

    @Test fun aLitFaceAndItsSuccessWordsKeepTheirOwnColors() {
        val spec = card(key(KeyState.SUCCEEDED, "On", face = lit))
        val layers = layers(spec)
        assertTrue(layers.none { it.part == CardPart.FACE || it.part == CardPart.SUCCESS || it.part == CardPart.INK })
        val at = drawn(spec)
        assertEquals(255, layers.alpha(CardPart.FIXED, at.left + 10, at.top + 10))
    }
}
