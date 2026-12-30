package design.youcancallmeben.widgetkit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.ExperimentalGlanceApi
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.runComposition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

class TapTestApp : KeyWidgetApp() {
    override suspend fun repaintWidgets() = Unit
}

@RunWith(RobolectricTestRunner::class)
@Config(application = TapTestApp::class, sdk = [35], qualifiers = "xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeyCardTapTest {
    private fun View.all(id: Int): List<View> =
        (if (this.id == id) listOf(this) else emptyList()) +
            if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).all(id) } else emptyList()

    /** [card] as a launcher shows it in a widget [w] by [h] dp: composed by Glance, inflated and laid out. */
    @OptIn(ExperimentalGlanceApi::class)
    private fun show(card: CardSpec, w: Float, h: Float): View {
        val context = RuntimeEnvironment.getApplication()
        val composing = CoroutineScope(Dispatchers.Default).async {
            val widget = object : GlanceAppWidget() {
                override suspend fun provideGlance(context: Context, id: GlanceId) = provideContent {
                    KeyCard(card) { actionSendBroadcast(Intent(it.id).setPackage(context.packageName)) }
                }
            }
            widget.runComposition(context, sizes = listOf(DpSize(w.dp, h.dp))).first()
        }
        // Glance needs the main thread, which is this one: keep it turning instead of blocking it.
        val deadline = System.nanoTime() + 20_000_000_000
        while (!composing.isCompleted && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(5)
        }
        assertTrue("Glance did not finish", composing.isCompleted)
        val views = runBlocking { composing.await() }
        // Views only answer taps in a window.
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val shown = views.apply(activity, FrameLayout(activity))
        activity.setContentView(shown)
        shadowOf(Looper.getMainLooper()).idle()
        val density = context.resources.displayMetrics.density
        val width = (w * density).toInt()
        val height = (h * density).toInt()
        shown.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
        shown.layout(0, 0, width, height)
        return shown
    }

    /** Where each tap zone ended up, in pixels: the view around each key's drawing that takes the taps. */
    private fun View.zones(): List<Rect> = all(R.id.key_root).map { root ->
        var zone = root
        while (!zone.hasOnClickListeners()) zone = zone.parent as View
        Rect(0, 0, zone.width, zone.height).also { (this as ViewGroup).offsetDescendantRectToMyCoords(zone, it) }
    }

    /** Padding and size reach a view through different roundings, which must not add up to an overlap. */
    @Test fun tapZonesNeverOverlapInPixels() {
        val ids = (1..7).map { "key$it" }
        val rows = listOf(ids.take(4), ids.drop(4)).map { row ->
            row.map { KeySpec(it, 1, KeyArt.None, "", "", KeyState.IDLE, it) }
        }
        val overlaps = mutableListOf<String>()
        for (dpi in listOf(420, 440, 560)) {
            RuntimeEnvironment.setQualifiers("+${dpi}dpi")
            for (width in listOf(146f, 201f, 233f, 259f, 271f, 299f, 337f, 411f)) {
                val zones = show(keyCard(cardWidth(width), rows), width, cardHeight(2) + 7).zones()
                assertEquals(ids.size, zones.size)
                for ((i, a) in zones.withIndex()) for (b in zones.drop(i + 1)) {
                    if (Rect.intersects(a, b)) overlaps += "$width dp at $dpi dpi: $a and $b"
                }
            }
        }
        assertEquals(emptyList<String>(), overlaps)
    }

    /** Glance drops what is past the tenth child of a container, and only says so in the log. */
    @OptIn(ExperimentalGlanceApi::class)
    @Test fun everyKeyOfAFullCardCanBeTapped() {
        val context = RuntimeEnvironment.getApplication()
        val ids = (1..16).map { "key$it" }
        val card = CardSpec(
            width = 226f, height = 268f, margin = 11f, gap = 5f, rowGap = 8f, radius = 14f, icon = 22f, text = 10f,
            rows = ids.map { KeySpec(it, 1, KeyArt.None, "", "", KeyState.IDLE, it) }.chunked(4),
        )
        val shown = show(card, 226f, 268f)
        val density = context.resources.displayMetrics.density
        val caps = shown.all(R.id.key_cap)
        assertEquals(ids.size, caps.size)
        for ((placed, cap) in CardLayout(226f, 268f, card).keys.zip(caps)) {
            val shade = cap.all(R.id.key_shade).single()
            assertEquals("${placed.key.id} is dark before a touch", 0f, shade.alpha, 0f)
            val x = (placed.zone.left + placed.zone.right) / 2 * density
            val y = (placed.zone.top + placed.zone.bottom) / 2 * density
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                shown.dispatchTouchEvent(MotionEvent.obtain(0, 0, action, x, y, 0))
                if (action == MotionEvent.ACTION_DOWN) {
                    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
                    assertTrue("${placed.key.id} is not pressed", cap.isPressed)
                    assertEquals("${placed.key.id} did not go down", 4 * density, cap.translationY, .5f)
                    assertEquals("${placed.key.id} did not darken", .16f, shade.alpha, .01f)
                }
            }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            assertEquals("${placed.key.id} stayed down", 0f, cap.translationY, .5f)
            assertEquals("${placed.key.id} stayed dark", 0f, shade.alpha, .01f)
            shadowOf(Looper.getMainLooper()).idle()
        }
        assertEquals(ids, shadowOf(context).broadcastIntents.map { it.action })
    }

    /** Android drops an update with too many bytes, so the shade must be the face's own bitmap, not a copy. */
    @Test fun theShadeOfAPressIsTheFaceItself() {
        val yellow = KeyFaceColor.Fixed(Color.YELLOW, Color.YELLOW, Color.BLACK)
        val keys = KeyState.entries.map { KeySpec("$it", 1, KeyArt.None, "", "word", it, "$it") } +
            KeySpec("yellow", 1, KeyArt.None, "", "word", KeyState.IDLE, "yellow", face = yellow)
        val card = keyCard(cardWidth(411f), listOf(keys))
        val caps = show(card, 411f, cardHeight(1)).all(R.id.key_cap)
        assertEquals(keys.size, caps.size)
        for ((key, cap) in keys.zip(caps)) {
            val face = cap.all(R.id.key_layer).first() as ImageView
            val shade = cap.all(R.id.key_shade).single() as ImageView
            assertSame(key.id, (face.drawable as BitmapDrawable).bitmap, (shade.drawable as BitmapDrawable).bitmap)
            assertEquals(key.id, PorterDuff.Mode.SRC_IN, shade.imageTintMode)
            assertEquals(key.id, Color.BLACK, shade.imageTintList?.defaultColor)
        }
    }

    @Test fun theCardIsTintedSoThatItsColorCanBeSeeThrough() {
        val card = CardSpec(
            width = 226f, height = 100f, margin = 11f, gap = 5f, rowGap = 8f, radius = 8f, icon = 22f, text = 10f,
            rows = listOf(listOf(KeySpec("key", 1, KeyArt.None, "", "", KeyState.IDLE, "key"))),
        )
        fun View.images(): List<ImageView> = when (this) {
            is ImageView -> listOf(this)
            is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).images() }
            else -> emptyList()
        }
        val bottom = show(card, 226f, 100f).images().first { it.drawable != null }
        // setColorFilter keeps the bitmap's alpha and drops the color's, so it can't do this.
        assertEquals(PorterDuff.Mode.SRC_IN, bottom.imageTintMode)
        assertEquals(RuntimeEnvironment.getApplication().getColor(GRAPHITE.card), bottom.imageTintList?.defaultColor)
    }
}
