package design.youcancallmeben.widgetkit

import android.annotation.SuppressLint
import android.appwidget.AppWidgetManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.util.SizeF
import android.widget.RemoteViews
import androidx.annotation.ColorRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.layout.Box
import androidx.glance.layout.ContentScale
import androidx.glance.layout.absolutePadding
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.unit.ColorProvider
import kotlin.math.roundToInt

/** Glance drops any further children of a container, and only says so in the log. */
private const val MAX_CHILDREN = 10

/** In dp. */
private const val HAIR = .001f

/**
 * The whole widget: [card] drawn in the space the launcher gives, and over each key a tap zone
 * that does [onTap]. The application must be a [KeyWidgetApp].
 */
// Glance marks its color-resource ColorProvider as internal, but offers no other way to have the launcher look a color up.
@SuppressLint("RestrictedApi")
@Composable
fun KeyCard(card: CardSpec, onTap: (KeySpec) -> Action) {
    val context = LocalContext.current
    val appearance by (context.applicationContext as KeyWidgetApp).appearance.collectAsState()
    // One card is built for every size the launcher asks for; a phone asks for two.
    @Suppress("DEPRECATION")
    val cards = LocalAppWidgetOptions.current.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
        ?.distinct()?.size?.takeIf { it > 0 } ?: 2
    val screen = context.resources.displayMetrics
    val maxPixels = maxCardPixels(screen.widthPixels * screen.heightPixels, cards)
    val artwork = remember(appearance, maxPixels) { KeyArtwork(context, appearance, maxPixels) }
    val layout = CardLayout(LocalSize.current.width.value, LocalSize.current.height.value, card)
    val drawing = remember(artwork, layout.width, layout.height, card) { artwork.draw(layout) }
    val density = screen.density
    fun px(dp: Float) = (dp * density).roundToInt()
    // Glance truncates a padding and rounds a size. A quarter of a pixel over, both land on [px].
    fun dp(px: Int) = (px + .25f) / density
    val areaLeft = px(layout.area.left)
    val areaTop = px(layout.area.top)
    // No background: whatever surrounds the card is see-through and does nothing.
    Box(GlanceModifier.fillMaxSize()) {
        val areaWidth = dp(px(layout.area.width))
        At(layout.width, dp(areaLeft), dp(areaTop), areaWidth) {
            val layer = GlanceModifier.width(areaWidth.dp).height(dp(px(layout.area.height)).dp)
            Box(layer) {
                for (drawn in drawing.still) {
                    if (drawn.part == CardPart.CARD) SeeThroughImage(drawn.bitmap, card.colors.card, layer) else Image(
                        ImageProvider(drawn.bitmap), null, layer,
                        contentScale = ContentScale.FillBounds,
                        // A color resource: the launcher looks it up, with its own wallpaper and light or dark.
                        colorFilter = drawn.tint?.let { ColorFilter.tint(ColorProvider(it)) },
                    )
                }
            }
        }
        // In groups: with the drawing, a card of ten keys is already one child too many for a single box.
        for (keys in layout.keys.zip(drawing.keys).chunked(MAX_CHILDREN)) Box(GlanceModifier.fillMaxSize()) {
            for ((placed, moving) in keys) {
                val description = placed.key.description
                val action = onTap(placed.key)
                // Edges in whole pixels, so that neighbours share theirs exactly.
                val left = px(placed.zone.left)
                val top = px(placed.zone.top)
                // Neighbours add up their shared edge differently. Ending a hair early, far less than a
                // pixel, keeps a sum that lands on half a pixel from rounding into the next zone.
                val width = px(placed.zone.right - HAIR) - left
                val height = px(placed.zone.bottom - HAIR) - top
                // Where the key is drawn on the card, seen from its tap zone.
                val inside = Rect(
                    areaLeft + px(placed.drawn.left * layout.scale) - left,
                    areaTop + px(placed.drawn.top * layout.scale) - top,
                    left + width - areaLeft - px(placed.drawn.right * layout.scale),
                    top + height - areaTop - px(placed.drawn.bottom * layout.scale),
                )
                At(layout.width, dp(left), dp(top), dp(width)) {
                    Box(
                        GlanceModifier.width(dp(width).dp).height(dp(height).dp)
                            // An invisible ripple: the key going down is the only answer to a finger.
                            .semantics { contentDescription = description }.clickable(action, R.drawable.key_no_ripple),
                    ) {
                        // Not clickable itself, so it is pressed whenever the zone around it is.
                        AndroidRemoteViews(
                            keyViews(context.packageName, inside, moving),
                            GlanceModifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
    }
}

/** One key's [layers], [inside] its zone by that many pixels on each side. */
private fun keyViews(packageName: String, inside: Rect, layers: List<CardLayer>): RemoteViews {
    val key = RemoteViews(packageName, R.layout.key_press)
    key.setViewPadding(
        R.id.key_root,
        inside.left.coerceAtLeast(0), inside.top.coerceAtLeast(0),
        inside.right.coerceAtLeast(0), inside.bottom.coerceAtLeast(0),
    )
    key.removeAllViews(R.id.key_cap)
    for (layer in layers) {
        val image = RemoteViews(packageName, R.layout.key_layer)
        image.setImageViewBitmap(R.id.key_layer, layer.bitmap)
        layer.tint?.let { image.setColorStateList(R.id.key_layer, "setImageTintList", it) }
        key.addView(R.id.key_cap, image)
    }
    // The bottom layer is always the whole face. An update carries a bitmap used twice only once, so the shade adds no bytes.
    val shade = RemoteViews(packageName, R.layout.key_shade)
    shade.setImageViewBitmap(R.id.key_shade, layers.first().bitmap)
    key.addView(R.id.key_cap, shade)
    return key
}

/**
 * [bitmap] as a shape in [tint], see-through if the color is. Glance tints with setColorFilter, which keeps
 * the bitmap's alpha whatever the color's, so this needs a view of its own.
 */
@Composable
private fun SeeThroughImage(bitmap: Bitmap, @ColorRes tint: Int, modifier: GlanceModifier) {
    val views = RemoteViews(LocalContext.current.packageName, R.layout.widget_card)
    views.setImageViewBitmap(R.id.widget_card, bitmap)
    // Still a resource, so the launcher looks it up.
    views.setColorStateList(R.id.widget_card, "setImageTintList", tint)
    AndroidRemoteViews(views, modifier)
}

/** Places [content] from the left edge, whatever the layout direction. */
@Composable
fun At(widgetWidth: Float, left: Float, top: Float, width: Float, content: @Composable () -> Unit) {
    val right = (widgetWidth - left - width).coerceAtLeast(0f)
    Box(
        GlanceModifier.fillMaxWidth().absolutePadding(left = left.coerceAtLeast(0f).dp, top = top.coerceAtLeast(0f).dp, right = right.dp),
    ) { content() }
}
