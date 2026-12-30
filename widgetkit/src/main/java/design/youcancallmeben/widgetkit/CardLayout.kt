package design.youcancallmeben.widgetkit

data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
}

/** A key as drawn, in card units, and its tap zone, in the widget's dp. */
data class PlacedKey(val key: KeySpec, val drawn: Area, val zone: Area)

/**
 * Where a card and its keys sit in a widget of [width] by [height] dp. The card is centred in
 * the space the launcher gives, with nothing around it. It is scaled down, keeping its shape,
 * only when even its smallest set of keys doesn't fit, and never up. Tap zones split the gaps between keys, so there is no dead space
 * between two keys.
 */
class CardLayout(val width: Float, val height: Float, val card: CardSpec) {
    val scale = minOf(1f, width / card.width, height / card.height)
    val area = Area(
        (width - card.width * scale) / 2, (height - card.height * scale) / 2,
        (width + card.width * scale) / 2, (height + card.height * scale) / 2,
    )
    val keys: List<PlacedKey> = place()

    private fun place(): List<PlacedKey> = with(card) {
        val count = rows.size
        val h = (this.height - 2 * margin - (count - 1) * rowGap) / count.coerceAtLeast(1)
        val inner = this.width - 2 * margin
        rows.flatMapIndexed { row, keys ->
            val spans = keys.sumOf { it.span }
            val column = (inner - (spans - 1) * gap) / spans.coerceAtLeast(1)
            val y = margin + row * (h + rowGap)
            var before = 0
            keys.mapIndexed { i, key ->
                val x = margin + before * (column + gap)
                val w = if (keys.size == 1) inner else key.span * column + (key.span - 1) * gap
                before += key.span
                placed(
                    key, x, y, w, h,
                    left = if (i > 0) gap else 0f, right = if (i < keys.lastIndex) gap else 0f,
                    top = if (row > 0) rowGap else 0f, bottom = if (row < count - 1) rowGap else 0f,
                )
            }
        }
    }

    /** [left], [top], [right] and [bottom] are the gaps to neighbours; a zone takes half of each. */
    private fun placed(
        key: KeySpec, x: Float, y: Float, w: Float, h: Float,
        left: Float, top: Float, right: Float, bottom: Float,
    ) = PlacedKey(
        key,
        Area(x, y, x + w, y + h),
        Area(
            area.left + (x - left / 2) * scale, area.top + (y - top / 2) * scale,
            area.left + (x + w + right / 2) * scale, area.top + (y + h + bottom / 2) * scale,
        ),
    )
}
