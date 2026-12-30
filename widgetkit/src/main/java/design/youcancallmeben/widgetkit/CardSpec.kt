package design.youcancallmeben.widgetkit

import androidx.annotation.ColorRes

/**
 * One key, as an app describes it. [name] is what the key is called and [label] what is written
 * about it now; leave either empty to leave it out. Stacked under the art there is room for one:
 * the label, or else the name. [sideBySide] keeps both: to the right of the art, name on top, or under
 * it where they would be cut beside it.
 * [description] is what a screen reader says.
 */
data class KeySpec(
    val id: String,
    val span: Int,
    val art: KeyArt,
    val name: String,
    val label: String,
    val state: KeyState,
    val description: String,
    val face: KeyFaceColor = KeyFaceColor.Wallpaper,
    val sideBySide: Boolean = false,
)

/** The picture on a key. */
sealed interface KeyArt {
    /** Nothing but words, which then sit in the middle. */
    data object None : KeyArt

    data class Emoji(val text: String) : KeyArt

    /**
     * A vector drawing. The point ([centerX], [centerY]) of the paths lands in the middle of the key,
     * and [units] of them are as long as [CardSpec.icon]. [flipped] is for paths whose y grows upwards.
     * Without a [color] it is written in the key's ink, like the words.
     */
    data class Icon(
        val paths: List<IconPath>,
        val centerX: Float = 10f,
        val centerY: Float = 10f,
        val units: Float = 20f,
        val flipped: Boolean = false,
        val color: Int? = null,
    ) : KeyArt
}

/** SVG path data, drawn as a rounded line [stroke] wide, or filled when there is no [stroke]. */
data class IconPath(val data: String, val stroke: Float? = null)

/** The face of an idle key. A failed or pressed key looks the same whatever this is. */
sealed interface KeyFaceColor {
    /** Follows the wallpaper, and light or dark. */
    data object Wallpaper : KeyFaceColor

    /** Always these colors, fading from [top] to [bottom], with [ink] written on them. */
    data class Fixed(
        val top: Int,
        val bottom: Int,
        val ink: Int,
        /** The lower edge of a Graphite key, when the card's own wouldn't suit these colors. */
        val edge: Int? = null,
    ) : KeyFaceColor
}

/**
 * A card and its keys, in card units: dp at full size. Rows are equally high. A row is shared out
 * by the spans of the keys in it, so fewer keys take more room. [radius] is a key's corner,
 * [icon] the size of the art and [text] the size of the words.
 */
data class CardSpec(
    val width: Float,
    val height: Float,
    val margin: Float,
    val gap: Float,
    val rowGap: Float,
    val radius: Float,
    val icon: Float,
    val text: Float,
    val rows: List<List<KeySpec>>,
    val colors: GraphiteColors = GRAPHITE,
)

/** Color resources, which the launcher looks up for the wallpaper and light or dark. */
data class GraphiteColors(
    @param:ColorRes val card: Int,
    @param:ColorRes val ring: Int,
    @param:ColorRes val rim: Int,
    @param:ColorRes val face: Int,
    @param:ColorRes val pressed: Int,
    @param:ColorRes val failed: Int,
    /** What is written on a failed key. */
    @param:ColorRes val light: Int,
    @param:ColorRes val ink: Int,
    /** The words after a success. */
    @param:ColorRes val success: Int,
) {
    internal fun tint(part: CardPart): Int? = when (part) {
        CardPart.CARD -> card
        CardPart.SUCCESS -> success
        CardPart.RING -> ring
        CardPart.RIM -> rim
        CardPart.FACE -> face
        CardPart.PRESSED -> pressed
        CardPart.FAILED -> failed
        CardPart.LIGHT -> light
        CardPart.INK -> ink
        CardPart.FIXED -> null
    }
}

/** Both widgets' look: wallpaper colors by day, Graphite at night (res/color and res/color-night). */
val GRAPHITE = GraphiteColors(
    card = R.color.graphite_card,
    ring = R.color.graphite_ring,
    rim = R.color.graphite_rim,
    face = R.color.graphite_face,
    pressed = R.color.graphite_pressed,
    failed = R.color.graphite_failed,
    light = R.color.graphite_light,
    ink = R.color.graphite_ink,
    success = R.color.graphite_success,
)
