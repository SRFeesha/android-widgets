package design.youcancallmeben.widgetkit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import androidx.annotation.ColorRes
import androidx.core.graphics.PathParser
import java.util.EnumMap
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * One bitmap of a drawing, bottom to top. Every part but FIXED is only a shape: the launcher colors it,
 * so it follows the wallpaper and light or dark without the app running. FIXED keeps its own colors.
 * A Glance box holds ten children, so there is no room for an eleventh part.
 */
enum class CardPart {
    CARD,
    RING,
    RIM,
    FACE,
    PRESSED,
    FAILED,

    /** What is written on a failed key. */
    LIGHT,
    INK,

    /** The words after a success. */
    SUCCESS,

    /** Faces and drawings with their own colors, emoji, the highlights and the orange dot. */
    FIXED,
}

/** [tint] is the color resource the launcher gives this layer, or null to keep the bitmap's own colors. */
class CardLayer(val part: CardPart, val bitmap: Bitmap, @param:ColorRes val tint: Int?)

/**
 * A card as drawn: [still] is the size of the card and never moves. [keys] has one stack for each key
 * of the layout, in its order and cropped to the key: what goes down with the finger.
 */
class CardDrawing(val still: List<CardLayer>, val keys: List<List<CardLayer>>)

/**
 * The most bytes a drawing takes for each pixel of its card. What stays put is the card, ring and
 * lower edge at a byte each, and four for a face's own edge. A key is at most four bytes of its own
 * colors and one each for its face, ink and success words. Keys cover less than nine tenths of a card:
 * a row is 72.5 units of at least 81.5, inside margins.
 */
private const val BYTES_PER_PIXEL = 7 + 7 * .9

/** A 356x222 card at 2.67 pixels per dp. */
private const val SHARPEST_PIXELS = 560_000f

/**
 * How many pixels one card may have. Android drops an update whose bitmaps take more than six bytes per
 * screen pixel, and an update holds one card for each size the launcher asks for.
 */
fun maxCardPixels(screenPixels: Int, cards: Int): Float =
    minOf(SHARPEST_PIXELS, (6.0 * screenPixels / (cards * BYTES_PER_PIXEL) * .98).toFloat())

/** One piece of writing on a key; [happened] says it is the label, not the name. */
data class KeyLine(val text: StaticLayout, val happened: Boolean)

/** What a key writes, in reading order, and whether that goes beside the art or under it. */
class Lettering(val beside: Boolean, val lines: List<KeyLine>)

/** Draws the card and its keys as stacked bitmaps, after cap() in docs/explorations/gen_graphite.py. */
class KeyArtwork(context: Context, appearance: WidgetAppearance, private val maxPixels: Float = SHARPEST_PIXELS) {
    private val density = appearance.densityDpi / 160f
    private val textScale = appearance.fontScale.coerceAtMost(1.15f)
    private val font = Typeface.create(context.resources.getFont(R.font.inter_medium), 500, false)
    private val sent = rgb("#9A3A0C")

    /** The one drawing of [layout]. Keys are apart from the card, so the launcher can move one under a finger. */
    fun draw(layout: CardLayout): CardDrawing {
        val card = layout.card
        // An update too big in bytes is dropped whole, so very dense screens get a slightly softer card.
        val sampling = minOf(density * layout.scale, sqrt(maxPixels / (card.width * card.height)))
        val still = Sheet(card, Area(0f, 0f, card.width, card.height), sampling)
        still.on(CardPart.CARD).drawRoundRect(0f, 0f, card.width, card.height, CARD_RADIUS, CARD_RADIUS, paint(Color.BLACK))
        val keys = layout.keys.map { placed ->
            val moving = Sheet(card, placed.drawn, sampling)
            socket(still::on, placed, card.radius)
            key(moving::on, card, placed)
            moving.layers()
        }
        return CardDrawing(still.layers(), keys)
    }

    /** The bitmaps for one [area] of the card, at [sampling] pixels per unit. */
    private class Sheet(private val card: CardSpec, private val area: Area, sampling: Float) {
        private val width = ceil(area.width * sampling).toInt()
        private val height = ceil(area.height * sampling).toInt()
        private val drawn = EnumMap<CardPart, Pair<Bitmap, Canvas>>(CardPart::class.java)

        fun on(part: CardPart) = drawn.getOrPut(part) {
            val config = if (part == CardPart.FIXED) Bitmap.Config.ARGB_8888 else Bitmap.Config.ALPHA_8
            val bitmap = Bitmap.createBitmap(width, height, config)
            // The launcher stretches the bitmap over exactly this area, so draw it to fill the whole pixels.
            bitmap to Canvas(bitmap).apply {
                scale(this@Sheet.width / area.width, this@Sheet.height / area.height)
                translate(-area.left, -area.top)
            }
        }.second

        fun layers() = drawn.map { (part, pair) -> CardLayer(part, pair.first, card.colors.tint(part)) }
    }

    /** What stays put under a key: the ring around it and its lower edge. */
    private fun socket(on: (CardPart) -> Canvas, placed: PlacedKey, radius: Float) {
        val (x, y, right, bottom) = placed.drawn
        val solid = paint(Color.BLACK)
        on(CardPart.RING).drawRoundRect(RectF(x - 1, y - 1, right + 1, bottom + 1), radius + 1, radius + 1, solid)
        on(CardPart.RIM).drawRoundRect(RectF(x, y, right, bottom), radius, radius, solid)
        (placed.key.face as? KeyFaceColor.Fixed)?.edge?.let {
            on(CardPart.FIXED).drawRoundRect(RectF(x, y, right, bottom), radius, radius, paint(it))
        }
    }

    /** Draws what moves on one key. On a tinted part only the alpha of the paint counts. */
    private fun key(on: (CardPart) -> Canvas, card: CardSpec, placed: PlacedKey) {
        val key = placed.key
        val (x, y) = placed.drawn.left to placed.drawn.top
        val w = placed.drawn.width
        val h = placed.drawn.height
        val radius = card.radius
        val state = key.state
        val failed = state == KeyState.FAILED
        val own = key.ownFace()
        // Faces sit above a deeper edge, so drawings ride higher to stay centred on them.
        val artShift = if (key.art is KeyArt.Icon) ICON_LIFT else 0f

        face(on, key, placed, radius)

        // What is written on a key: light on a failed one, ink otherwise. FIXED lies above the
        // tinted parts, so anything on a face of its own color has to be drawn there too.
        val written = when {
            failed -> CardPart.LIGHT
            own != null -> CardPart.FIXED
            else -> CardPart.INK
        }
        val ink = own?.ink ?: Color.BLACK
        val cx = x + w / 2
        val cy = y + h / 2

        fun art(centerX: Float, centerY: Float, size: Float = card.icon) {
            when (val art = key.art) {
                KeyArt.None -> Unit
                is KeyArt.Emoji -> {
                    val emoji = paint(Color.BLACK).apply { textSize = size; textAlign = Paint.Align.CENTER }
                    on(CardPart.FIXED).drawText(art.text, centerX, centerY + size * .36f, emoji)
                }
                is KeyArt.Icon -> with(on(if (art.color != null) CardPart.FIXED else written)) {
                    val unit = size / art.units
                    val unitY = if (art.flipped) -unit else unit
                    save()
                    translate(centerX - art.centerX * unit, centerY - art.centerY * unitY)
                    scale(unit, unitY)
                    for (path in art.paths) {
                        drawPath(PathParser.createPathFromPathData(path.data), paint(art.color ?: ink).apply {
                            if (path.stroke != null) {
                                style = Paint.Style.STROKE
                                strokeWidth = path.stroke
                                strokeCap = Paint.Cap.ROUND
                                strokeJoin = Paint.Join.ROUND
                            }
                        })
                    }
                    restore()
                }
            }
        }

        /** Draws [text] with its first baseline at [baseline] and its left edge at [left]. */
        fun write(text: StaticLayout, left: Float, baseline: Float, happened: Boolean) {
            // A face with its own colors lies on FIXED, so its words have to stay there.
            val part = when {
                !happened || state != KeyState.SUCCEEDED -> written
                own != null -> CardPart.FIXED
                else -> CardPart.SUCCESS
            }
            with(on(part)) {
                save()
                translate(left, baseline - text.getLineBaseline(0))
                text.draw(this)
                restore()
            }
        }

        val lettering = lettering(card, key, w)
        if (lettering.beside) {
            sideBySide(card, key, w, lettering.lines, { art(x + it, cy + ICON_LIFT) }) { text, left, top, happened ->
                write(text, x + left, cy + ICON_LIFT + top + text.getLineBaseline(0), happened)
            }
        } else {
            val lines = lettering.lines
            val height = lines.sumOf { it.text.height }
            if (lines.sumOf { it.text.lineCount } > 1) {
                // Fit the icon and every line inside the face, above the lower edge.
                val icon = minOf(card.icon, h - EDGE - height - 9f).coerceAtLeast(0f)
                var top = cy - (EDGE + icon + 2f + height) / 2
                art(cx, top + icon / 2, icon)
                top += icon + 2f
                for (line in lines) {
                    write(line.text, x + TEXT_INSET, top + line.text.getLineBaseline(0), line.happened)
                    top += line.text.height
                }
            } else {
                // The icon moves up to make room for whatever is written under it.
                val line = lines.singleOrNull()
                val lift = if (line == null) 0f else 8 * card.text / 10
                art(cx, cy - lift + artShift)
                if (line != null) {
                    val baseline = if (key.art == KeyArt.None) cy + card.text * .5f
                    else cy - lift + card.icon * .5f + card.text * 1.25f
                    write(line.text, x + TEXT_INSET, baseline, line.happened)
                }
            }
        }
        if (state == KeyState.SUCCEEDED) on(CardPart.FIXED).drawCircle(x + w - 9, y + 9, 3f, paint(rgb("#F26A2A")))
    }

    /** A key's face, 4 units short of its lower edge and lit along its top. It is as high when sending as when idle. */
    private fun face(on: (CardPart) -> Canvas, key: KeySpec, placed: PlacedKey, radius: Float) {
        val (x, y, right, bottom) = placed.drawn
        val surface = RectF(x, y, right, bottom - EDGE)
        fun face(part: CardPart, paint: Paint) = on(part).drawRoundRect(surface, radius, radius, paint)
        val solid = paint(Color.BLACK)
        val own = key.ownFace()
        when {
            key.state == KeyState.FAILED -> face(CardPart.FAILED, solid)
            key.state == KeyState.SENDING -> face(CardPart.PRESSED, solid)
            own != null -> face(CardPart.FIXED, paint(Color.WHITE).apply {
                shader = LinearGradient(0f, surface.top, 0f, surface.bottom, own.top, own.bottom, Shader.TileMode.CLAMP)
            })
            else -> face(CardPart.FACE, solid)
        }
        val highlight = Path().apply { addRoundRect(surface, radius, radius, Path.Direction.CW) }
        val below = Path().apply {
            addRoundRect(RectF(surface).apply { offset(0f, .9f) }, radius, radius, Path.Direction.CW)
        }
        highlight.op(below, Path.Op.DIFFERENCE)
        on(CardPart.FIXED).drawPath(highlight, paint(rgb("#33FFFFFF")))
    }

    /**
     * What [key], [width] wide, has written on it: what [draw] draws. A side-by-side key whose words
     * don't all fit beside its art puts them under it instead, so that none is cut or left out.
     */
    fun lettering(card: CardSpec, key: KeySpec, width: Float): Lettering {
        if (!key.sideBySide) {
            return Lettering(false, listOfNotNull(words(card, key, width)?.let { KeyLine(it, true) }))
        }
        val beside = besideArt(card, key, width)
        return if (beside.all { it.text.inFull() }) Lettering(true, beside) else Lettering(false, underArt(card, key, width))
    }

    /** The name over the label, each on as many as two lines, or on one that ends in "…" if a word is too long. */
    private fun underArt(card: CardSpec, key: KeySpec, width: Float): List<KeyLine> {
        val room = (width - 2 * TEXT_INSET).toInt().coerceAtLeast(1)
        val ink = key.ownFace()?.ink ?: Color.BLACK
        return listOf(key.name to false, key.label to true).filter { it.first.isNotEmpty() }.map { (value, happened) ->
            val color = if (happened && key.state == KeyState.SUCCEEDED) sent else ink
            val two = fitted(value, card.text, color, room, lines = 2, Layout.Alignment.ALIGN_CENTER)
            val broken = value.split(' ').any { two.paint.measureText(it) > room }
            KeyLine(if (broken) fitted(value, card.text, color, room, lines = 1, Layout.Alignment.ALIGN_CENTER) else two, happened)
        }
    }

    private fun StaticLayout.cut() = (0 until lineCount).any { getEllipsisCount(it) > 0 }

    /** Nothing ends in "…" and no word is broken in two. */
    private fun StaticLayout.inFull() = !cut() && text.toString().split(' ').all { paint.measureText(it) <= width }

    private fun besideArt(card: CardSpec, key: KeySpec, width: Float): List<KeyLine> {
        val art = if (key.art == KeyArt.None) 0f else card.icon
        val space = if (art == 0f) 0f else SIDE_GAP
        val room = (width - 2 * SIDE_INSET - art - space).toInt().coerceAtLeast(1)
        val ink = key.ownFace()?.ink ?: Color.BLACK
        val written = listOf(key.name to false, key.label to true).filter { it.first.isNotEmpty() }
        return written.map { (value, happened) ->
            val color = if (happened && key.state == KeyState.SUCCEEDED) sent else ink
            val size = if (happened) card.text else card.text * 1.15f
            val line = fitted(value, size, color, room, lines = 1, Layout.Alignment.ALIGN_NORMAL)
            // Large text that would have to shrink wraps instead, when it is the only thing written.
            val wraps = textScale > 1f && written.size == 1 && line.paint.textSize < size * textScale
            KeyLine(if (wraps) fitted(value, size, color, room, lines = 2, Layout.Alignment.ALIGN_NORMAL) else line, happened)
        }
    }

    /**
     * The art and, to its right, [lines], centred together in a key [width] wide.
     * [drawArt] gets the middle of the art; [drawLine] each line's left edge, its top measured
     * from the middle of the key, and whether it is the label.
     */
    private fun sideBySide(
        card: CardSpec, key: KeySpec, width: Float, lines: List<KeyLine>,
        drawArt: (Float) -> Unit, drawLine: (StaticLayout, Float, Float, Boolean) -> Unit,
    ) {
        val art = if (key.art == KeyArt.None) 0f else card.icon
        val space = if (art == 0f) 0f else SIDE_GAP
        val words = lines.maxOfOrNull { (text, _) -> (0 until text.lineCount).maxOf(text::getLineWidth) } ?: 0f
        val left = (width - art - (if (lines.isEmpty()) 0f else space + words)) / 2
        drawArt(left + art / 2)
        var top = -lines.sumOf { it.text.height } / 2f
        for (line in lines) {
            drawLine(line.text, left + art + space, top, line.happened)
            top += line.text.height
        }
    }

    /**
     * The text under the art: the label on up to two lines, or the name on one.
     * Too wide, it gets smaller and then ends in "…".
     */
    fun words(card: CardSpec, key: KeySpec, width: Float): StaticLayout? {
        val happened = key.label
        val value = happened.ifEmpty { key.name }
        if (value.isEmpty()) return null
        val room = (width - 2 * TEXT_INSET).toInt()
        // Only the words after a success keep their color; the rest are tinted by their layer,
        // or written in the ink of a face that has its own colors.
        val ink = key.ownFace()?.ink
        val color = if (key.state == KeyState.SUCCEEDED) sent else ink ?: Color.BLACK
        return fitted(value, card.text, color, room, lines = if (happened.isEmpty()) 1 else 2, Layout.Alignment.ALIGN_CENTER)
    }

    private fun fitted(value: String, size: Float, color: Int, room: Int, lines: Int, alignment: Layout.Alignment): StaticLayout {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font
            textSize = size * textScale
            this.color = color
        }
        val smallest = size * .8f
        // A reason may wrap between words but never inside one; a name stays on one line.
        val pieces = if (lines == 1) listOf(value) else value.split(' ')
        fun layout() = StaticLayout.Builder.obtain(value, 0, value.length, paint, room)
            .setAlignment(alignment)
            .setIncludePad(false)
            .setMaxLines(lines)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setEllipsizedWidth(room)
            .build()
        var text = layout()
        while (paint.textSize > smallest && (pieces.any { paint.measureText(it) > room } || text.cut())) {
            paint.textSize -= .5f
            text = layout()
        }
        return text
    }

    /** A key's own colors, which it gives up while sending or failed. */
    private fun KeySpec.ownFace() =
        (face as? KeyFaceColor.Fixed)?.takeUnless { state == KeyState.SENDING || state == KeyState.FAILED }

    private fun rgb(value: String) = Color.parseColor(value)
    private fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    private companion object {
        const val TEXT_INSET = 2.5f
        const val SIDE_GAP = 6f
        /** Beside the art: large text shrinks before it gets this close to the edge of the key. */
        const val SIDE_INSET = 5f
        const val CARD_RADIUS = 18f
        const val EDGE = 4f
        const val ICON_LIFT = -1.5f
    }
}
