package design.youcancallmeben.widgetkit

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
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
class KeyCardTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun key(
        id: String, span: Int, art: KeyArt = KeyArt.Emoji("🌙"), name: String = "", label: String = "",
        state: KeyState = KeyState.IDLE, face: KeyFaceColor = KeyFaceColor.Wallpaper, sideBySide: Boolean = false,
    ) = KeySpec(id, span, art, name, label, state, id, face, sideBySide)

    private fun card(vararg rows: List<KeySpec>) = CardSpec(
        width = 226f, height = 268f, margin = 11f, gap = 5f, rowGap = 8f, radius = 14f, icon = 22f, text = 10f,
        rows = rows.toList(),
    )

    private val tall = card(
        listOf(key("three", 3), key("one", 1)),
        listOf(key("four", 4)),
        listOf("a", "b", "c", "d").map { key(it, 1) },
        listOf(key("left", 2), key("right", 2)),
    )

    private fun overlap(a: Area, b: Area) =
        minOf(a.right, b.right) - maxOf(a.left, b.left) > .01f && minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) > .01f

    @Test fun fourRowsOfMixedSpansHaveZonesThatStayApartAndInsideTheCard() {
        for (width in 100..500 step 13) for (height in 60..460 step 13) {
            val layout = CardLayout(width.toFloat(), height.toFloat(), tall)
            assertEquals(9, layout.keys.size)
            for ((i, placed) in layout.keys.withIndex()) {
                val zone = placed.zone
                assertTrue(
                    "$width x $height ${placed.key.id} leaves the card",
                    zone.left >= layout.area.left - .01f && zone.right <= layout.area.right + .01f &&
                        zone.top >= layout.area.top - .01f && zone.bottom <= layout.area.bottom + .01f,
                )
                for (other in layout.keys.drop(i + 1)) {
                    assertFalse("$width x $height ${placed.key.id} over ${other.key.id}", overlap(zone, other.zone))
                }
            }
        }
    }

    @Test fun keysFillTheirRowByTheirSpan() {
        val keys = CardLayout(226f, 268f, tall).keys.associateBy { it.key.id }
        val column = (204f - 3 * 5) / 4
        assertEquals(3 * column + 2 * 5, keys.getValue("three").drawn.width, .01f)
        assertEquals(204f, keys.getValue("four").drawn.width, .01f)
        assertEquals(column, keys.getValue("c").drawn.width, .01f)
        assertEquals(215f, keys.getValue("right").drawn.right, .01f)
        assertEquals(257f, keys.getValue("right").drawn.bottom, .01f)
    }

    @Test fun fewerKeysShareTheRow() {
        val layout = CardLayout(226f, 268f, card(listOf(key("a", 1), key("b", 1), key("c", 1)), listOf(key("wide", 3))))
        assertEquals((204f - 10) / 3, layout.keys[1].drawn.width, .01f)
        assertEquals(204f, layout.keys[3].drawn.width, .01f)
    }

    /** The card as the launcher shows it: every layer tinted with its color. */
    private fun shown(spec: CardSpec): Bitmap {
        val layers = KeyArtwork(context, WidgetAppearance(1f, 320)).layers(CardLayout(spec.width, spec.height, spec))
        val card = Bitmap.createBitmap(layers[0].bitmap.width, layers[0].bitmap.height, Bitmap.Config.ARGB_8888)
        for (layer in layers) {
            val paint = Paint()
            layer.tint?.let { paint.colorFilter = PorterDuffColorFilter(context.getColor(it), PorterDuff.Mode.SRC_ATOP) }
            Canvas(card).drawBitmap(layer.bitmap, 0f, 0f, paint)
        }
        return card
    }

    private val yellow = KeyFaceColor.Fixed(Color.parseColor("#FFE3A3"), Color.parseColor("#FFF3D2"), Color.parseColor("#292524"))

    /** Whether [change] to the only key of a card shows, and only inside that key. */
    private fun assertShowsInsideTheKey(plain: KeySpec, change: KeySpec) {
        val before = card(listOf(plain))
        val a = shown(before)
        val b = shown(card(listOf(change)))
        val drawn = CardLayout(before.width, before.height, before).keys[0].drawn
        var inside = 0
        for (x in 0 until a.width) for (y in 0 until a.height) if (a.getPixel(x, y) != b.getPixel(x, y)) {
            assertTrue(
                "spills at $x,$y",
                x >= (drawn.left - 1) * 2 && x <= (drawn.right + 1) * 2 && y >= (drawn.top - 1) * 2 && y <= (drawn.bottom + 1) * 2,
            )
            inside++
        }
        assertTrue("nothing shows", inside > 20)
    }

    @Test fun whatIsWrittenShowsOnAKeyWithItsOwnColor() {
        // The launcher draws the full-color layer on top, so ink written below a colored face would be hidden.
        val icon = KeyArt.Icon(listOf(IconPath("M10 3v8", 2f)))
        for (art in listOf(KeyArt.None, icon)) {
            val plain = key("on", 4, art = art, face = yellow)
            assertShowsInsideTheKey(plain, plain.copy(label = "On"))
        }
        val bare = key("on", 4, art = KeyArt.None, face = yellow)
        assertShowsInsideTheKey(bare, bare.copy(art = icon))
    }

    @Test fun aKeySideBySideWritesBesideItsArt() {
        val named = key("named", 4, name = "Name", sideBySide = true, face = yellow)
        assertShowsInsideTheKey(named, named.copy(label = "On"))
        assertShowsInsideTheKey(named.copy(name = ""), named)
        val stacked = shown(card(listOf(named.copy(sideBySide = false))))
        assertFalse(stacked.sameAs(shown(card(listOf(named)))))
    }

    @Test fun largeTextBesideTheArtKeepsAMarginToTheEdgeOfItsKey() {
        val spec = card(listOf(key("left", 2, name = "Off in 5 min", sideBySide = true), key("right", 2, name = "", sideBySide = true)))
        val layout = CardLayout(spec.width, spec.height, spec)
        val ink = KeyArtwork(context, WidgetAppearance(1.3f, 320)).layers(layout).single { it.part == CardPart.INK }.bitmap
        val last = (0 until ink.width).last { x -> (0 until ink.height).any { y -> Color.alpha(ink.getPixel(x, y)) > 40 } }
        val gap = layout.keys[0].drawn.right - (last + 1) / 2f
        assertTrue("$gap from the edge", gap >= 4f)
    }

    private fun layer(spec: CardSpec, part: CardPart, fontScale: Float): Bitmap =
        KeyArtwork(context, WidgetAppearance(fontScale, 320)).layers(CardLayout(spec.width, spec.height, spec))
            .single { it.part == part }.bitmap

    /** The first and last row of [bitmap] with something on it, in card units. */
    private fun rows(bitmap: Bitmap, above: Int = 40): Pair<Float, Float> {
        val drawn = (0 until bitmap.height).filter { y -> (0 until bitmap.width).any { x -> Color.alpha(bitmap.getPixel(x, y)) > above } }
        return drawn.first() / 2f to (drawn.last() + 1) / 2f
    }

    @Test fun aLabelOfTwoLinesStaysInsideTheFaceWithItsArt() {
        val failed = key("check", 1, label = "Check lights", state = KeyState.FAILED)
        val spec = card(*Array(4) { row -> List(4) { failed.copy(id = "$row$it", label = if (row == 0) failed.label else "", art = if (row == 0) failed.art else KeyArt.None) } })
        val key = CardLayout(spec.width, spec.height, spec).keys[0].drawn
        for (fontScale in listOf(1f, 1.3f)) {
            val bottom = rows(layer(spec, CardPart.LIGHT, fontScale)).second
            assertTrue("$fontScale: words ${key.bottom - bottom} from the edge", key.bottom - bottom >= 4f)
            // Above 60, to see the emoji and not the faint highlight along the top of every face.
            val top = rows(layer(spec, CardPart.FIXED, fontScale), above = 60).first
            assertTrue("$fontScale: art ${top - key.top} from the edge", top - key.top >= 3f)
        }
    }

    @Test fun aNameBesideTheArtTakesTwoLinesWhenLargeTextNeedsThem() {
        val spec = card(listOf(key("left", 2, name = "Off in 5 min", sideBySide = true), key("right", 2, sideBySide = true)))
        fun height(fontScale: Float) = rows(layer(spec, CardPart.INK, fontScale)).let { it.second - it.first }
        assertTrue("${height(1f)} to ${height(1.3f)}", height(1.3f) > 1.8f * height(1f))
        // "Off in" over "5 min", not one short word left alone on the second line.
        fun width(fontScale: Float) = layer(spec, CardPart.INK, fontScale).let { ink ->
            val drawn = (0 until ink.width).filter { x -> (0 until ink.height).any { y -> Color.alpha(ink.getPixel(x, y)) > 40 } }
            (drawn.last() + 1 - drawn.first()) / 2f
        }
        assertTrue("${width(1f)} to ${width(1.3f)}", width(1.3f) < .7f * width(1f))
    }

    @Test fun aFourRowCardStaysInsideTheBitmapLimit() {
        // Android allows six bytes per screen pixel; the launcher asks for two sizes on a phone.
        val every = tall.copy(rows = tall.rows.mapIndexed { row, keys -> keys.map { it.copy(label = "On", state = KeyState.entries[row]) } })
        for ((dpi, screen) in listOf(420 to 1080 * 2400, 480 to 1224 * 2700, 640 to 1440 * 3120)) {
            val layout = CardLayout(every.width, every.height, every)
            val bytes = KeyArtwork(context, WidgetAppearance(1f, dpi), maxCardPixels(screen, 2))
                .draw(layout).all.sumOf { it.bitmap.allocationByteCount }
            assertTrue("$dpi dpi: $bytes", 2L * bytes < 6L * screen)
        }
    }

    @Test fun theDrawingFitsTheGlanceLimit() {
        assertEquals(10, CardPart.entries.size)
    }
}
