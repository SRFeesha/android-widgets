package design.youcancallmeben.widgetkit

import kotlin.math.floor

/*
 * The one size both widgets draw their keys in, in card units, which are dp on the screen. A widget
 * of another size shows more or fewer keys, or wider ones; it doesn't make them smaller.
 */
const val KEY_HEIGHT = 72.5f
const val CARD_MARGIN = 11f
const val KEY_GAP = 5f
const val ROW_GAP = 9f
private const val KEY_RADIUS = 8f
private const val ICON = 26f
private const val TEXT = 10f

/** Below this width a widget is narrow, and from [WIDE_FROM] it is wide. */
const val NARROW_BELOW = 200f
const val WIDE_FROM = 300f

private const val NARROWEST_CARD = 116f
private const val NARROW_CARD = 146f
const val DEFAULT_CARD = 226f
private const val WIDE_CARD = 356f

fun cardHeight(rows: Int): Float = 2 * CARD_MARGIN + rows * KEY_HEIGHT + (rows - 1) * ROW_GAP

/** How many rows of keys a widget [height] dp high holds at full size. Always one: that one is scaled down. */
fun rowsThatFit(height: Float): Int = floor((height - cardHeight(0)) / (KEY_HEIGHT + ROW_GAP)).toInt().coerceAtLeast(1)

/** The card for a widget [width] dp wide: it takes less room in a smaller widget, to keep its keys their size. */
fun cardWidth(width: Float): Float = when {
    width < NARROW_BELOW -> width.coerceIn(NARROWEST_CARD, NARROW_CARD)
    width < WIDE_FROM -> minOf(width, DEFAULT_CARD)
    else -> minOf(width, WIDE_CARD)
}

/** A card of [rows] in the shared size, as high as they are. */
fun keyCard(width: Float, rows: List<List<KeySpec>>): CardSpec =
    CardSpec(width, cardHeight(rows.size), CARD_MARGIN, KEY_GAP, ROW_GAP, KEY_RADIUS, ICON, TEXT, rows)
