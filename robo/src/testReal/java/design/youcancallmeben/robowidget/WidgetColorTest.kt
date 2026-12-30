package design.youcancallmeben.robowidget

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import design.youcancallmeben.widgetkit.ButtonSnapshot.TileState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import design.youcancallmeben.widgetkit.Area
import design.youcancallmeben.widgetkit.CardLayer
import design.youcancallmeben.widgetkit.CardPart
import design.youcancallmeben.widgetkit.GRAPHITE
import design.youcancallmeben.widgetkit.KeyArtwork
import design.youcancallmeben.widgetkit.all
import design.youcancallmeben.widgetkit.layers
import design.youcancallmeben.widgetkit.WidgetAppearance
import design.youcancallmeben.widgetkit.maxCardPixels

/** What the launcher shows: each layer tinted with its system color, the card so that it can be see-through. */
internal fun composite(context: Context, layers: List<CardLayer>): Bitmap {
    val card = Bitmap.createBitmap(layers[0].bitmap.width, layers[0].bitmap.height, Bitmap.Config.ARGB_8888)
    for (layer in layers) {
        val paint = Paint()
        val mode = if (layer.part == CardPart.CARD) PorterDuff.Mode.SRC_IN else PorterDuff.Mode.SRC_ATOP
        layer.tint?.let { paint.colorFilter = PorterDuffColorFilter(context.getColor(it), mode) }
        Canvas(card).drawBitmap(layer.bitmap, 0f, 0f, paint)
    }
    return card
}

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetColorTest {
    private val light get() = RuntimeEnvironment.getApplication()
    private val dark: Context
        get() = light.createConfigurationContext(
            Configuration(light.resources.configuration).apply {
                uiMode = uiMode and Configuration.UI_MODE_NIGHT_MASK.inv() or Configuration.UI_MODE_NIGHT_YES
            },
        )

    private val grid = WidgetGrid(226f, 176f, 4, false)
    private fun face(state: TileState, label: String) = KeyFace("Dock", "🧹", KeyStatus(state, label))
    private val sending = face(TileState.SENDING, "Docking")
    private val failed = face(TileState.FAILED, "Check vacuum")
    private val sent = face(TileState.SUCCEEDED, "Sent")
    private val everything = mapOf(
        KeyAction.PlayPause to sending, KeyAction.Dock to failed, KeyAction.Routine(0) to sent,
    )

    private fun layers(faces: Map<KeyAction, KeyFace> = emptyMap(), context: Context = light, dpi: Int = 320, on: WidgetGrid = grid) =
        KeyArtwork(context, WidgetAppearance(1f, dpi)).layers(on.layout(faces))

    @Test fun eachSystemColorHasItsOwnLayerAndOnlyWhenUsed() {
        val idle = listOf(
            CardPart.CARD, CardPart.RING, CardPart.RIM, CardPart.FACE, CardPart.INK, CardPart.FIXED,
        )
        assertEquals(idle, layers().map { it.part })
        assertEquals(CardPart.entries, layers(everything).map { it.part })
        // A Glance box holds ten children at most.
        assertTrue(CardPart.entries.size <= 10)
    }

    @Test fun tintedLayersCarryOnlyShapeAndTheFixedOneItsOwnColor() {
        for (layer in layers(everything)) {
            val fixed = layer.part == CardPart.FIXED
            assertEquals("${layer.part}", fixed, layer.tint == null)
            assertEquals("${layer.part}", if (fixed) Bitmap.Config.ARGB_8888 else Bitmap.Config.ALPHA_8, layer.bitmap.config)
        }
    }

    @Test fun noBitmapDependsOnLightOrDark() {
        for ((a, b) in layers(everything).zip(layers(everything, dark))) {
            assertTrue("${a.part}", a.bitmap.sameAs(b.bitmap))
        }
    }

    private fun system(context: Context, id: Int) = context.getColor(id)
    private fun assertColor(what: String, expected: Int, actual: Int, tolerance: Int = 2) {
        val off = maxOf(
            abs(Color.red(expected) - Color.red(actual)), abs(Color.green(expected) - Color.green(actual)),
            abs(Color.blue(expected) - Color.blue(actual)),
        )
        assertTrue("$what: ${Integer.toHexString(expected)} but ${Integer.toHexString(actual)}", off <= tolerance)
    }

    /** At a point given in card units; the context draws two bitmap pixels per unit. */
    private fun Bitmap.at(x: Float, y: Float) = getPixel((x * 2).toInt(), (y * 2).toInt())
    private fun Bitmap.holds(area: Area, color: Int) = (area.left.toInt() * 2 until area.right.toInt() * 2).any { x ->
        (area.top.toInt() * 2 until area.bottom.toInt() * 2).any { y -> getPixel(x, y) == color }
    }

    @Test fun lightFollowsTheWallpaperAndDarkIsGraphite() {
        for ((context, night) in listOf(light to false, dark to true)) {
            fun a2(id: Int) = system(context, id)
            fun hex(value: String) = Color.parseColor(value)
            val c50 = a2(android.R.color.system_accent2_50)
            val c100 = a2(android.R.color.system_accent2_100)
            val c200 = a2(android.R.color.system_accent2_200)
            val c800 = a2(android.R.color.system_accent2_800)
            val c900 = a2(android.R.color.system_accent2_900)
            // By day some tones lie between the system's steps, so those come from the resources.
            val idle = composite(context, layers(context = context))
            val used = composite(context, layers(everything, context))
            val dock = grid.keys.single { it.action == KeyAction.Dock }.drawn
            val play = grid.keys.single { it.action == KeyAction.PlayPause }.drawn
            val routine = grid.keys.single { it.action == KeyAction.Routine(0) }.drawn
            val middle = (dock.left + dock.right) / 2
            val face = if (night) hex("#505154") else a2(GRAPHITE.face)
            val edge = if (night) hex("#232427") else a2(GRAPHITE.rim)

            assertColor("card $night", if (night) hex("#242529") else c100, idle.at(40f, 5f))
            assertEquals("see-through $night", if (night) 255 else 224, Color.alpha(idle.at(40f, 5f)))
            assertColor(
                "ring $night", if (night) hex("#090A0B") else a2(GRAPHITE.ring),
                idle.at(dock.left - .6f, dock.top + 36), 5,
            )
            assertColor("edge $night", edge, idle.at(middle, dock.bottom - 2f))
            assertColor("face $night", face, idle.at(middle, dock.bottom - 6f))
            assertColor("routine $night", face, idle.at(routine.left + 3, routine.bottom - 7))
            assertColor(
                "pressed $night", if (night) hex("#434447") else a2(GRAPHITE.pressed), used.at((play.left + play.right) / 2, play.bottom - 5), 5,
            )
            assertColor(
                "failed $night", if (night) hex("#EEEAE1") else c800,
                used.at(middle, dock.bottom - 5),
            )
            assertTrue("ink $night", idle.holds(dock, if (night) hex("#F6F4EE") else c900))
            assertTrue("failed text $night", used.holds(dock, if (night) hex("#202022") else c50))
            assertTrue("sent $night", used.holds(routine, hex(if (night) "#FFAB73" else "#9A3A0C")))
        }
    }

    @Test fun theRoborockKeyAndTheOrangeDotNeverChange() {
        val routine = grid.keys.single { it.action == KeyAction.Routine(0) }.drawn
        val red = grid.keys.single { it.action == KeyAction.Roborock }.drawn
        for (context in listOf(light, dark)) {
            val card = composite(context, layers(everything, context))
            assertColor("red", Color.parseColor("#E20025"), card.at(red.left + 8, red.top + 14), 10)
            assertColor("red edge", Color.parseColor("#84091B"), card.at(red.left + 30, red.bottom - 2), 4)
            assertColor("dot", Color.parseColor("#F26A2A"), card.at(routine.right - 9, routine.top + 9))
        }
    }

    private fun bytes(artwork: KeyArtwork, on: WidgetGrid) =
        artwork.draw(on.layout(everything)).all.sumOf { it.bitmap.allocationByteCount }

    @Test fun anUpdateStaysWellInsideTheBitmapLimit() {
        val wide = WidgetGrid(420f, 300f, 4, false)
        // Android allows six bytes per screen pixel; the launcher asks for a portrait and a landscape card.
        for ((dpi, screen) in listOf(420 to 1080 * 2400, 480 to 1224 * 2700, 560 to 1440 * 3120)) {
            val bytes = bytes(KeyArtwork(light, WidgetAppearance(1f, dpi)), wide)
            assertTrue("$dpi dpi: $bytes", 2 * bytes < 6 * screen)
            assertTrue("$dpi dpi: $bytes", 2 * bytes < 6 * 1080 * 2400)
        }
    }

    @Test fun aLauncherThatAsksForMoreSizesGetsSofterCardsThatStillFit() {
        val wide = WidgetGrid(420f, 300f, 4, false)
        for ((width, height) in listOf(1080 to 2400, 1224 to 2700, 720 to 1280)) for (cards in 1..6) {
            val cap = maxCardPixels(width * height, cards)
            val bytes = bytes(KeyArtwork(light, WidgetAppearance(1f, 480), cap), wide)
            assertTrue("$width x $height, $cards cards: $bytes", cards * bytes.toLong() < 6L * width * height)
        }
        // A phone asks for two, and keeps its sharpness.
        assertEquals(maxCardPixels(1080 * 2400, 1), maxCardPixels(1080 * 2400, 2), 0f)
    }

    @Test fun thePhonesSharpnessIsKeptAndOnlyVeryDenseScreensAreCapped() {
        val wide = WidgetGrid(356f, 222f, 4, false)
        assertEquals(935, layers(dpi = 420, on = wide)[0].bitmap.width)
        assertTrue(layers(dpi = 640, on = wide)[0].bitmap.let { it.width * it.height } < 565_000)
    }
}
