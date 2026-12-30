package design.youcancallmeben.robowidget

import design.youcancallmeben.widgetkit.Area
import design.youcancallmeben.widgetkit.CardLayout
import design.youcancallmeben.widgetkit.CardSpec
import design.youcancallmeben.widgetkit.KeySpec
import design.youcancallmeben.widgetkit.NARROW_BELOW
import design.youcancallmeben.widgetkit.WIDE_FROM
import design.youcancallmeben.widgetkit.cardWidth
import design.youcancallmeben.widgetkit.keyCard
import design.youcancallmeben.widgetkit.rowsThatFit

/** What a key does when tapped. Only the first three kinds ever send anything. */
internal sealed interface KeyAction {
    data object PlayPause : KeyAction
    data object Dock : KeyAction
    data class Routine(val index: Int) : KeyAction
    data object Roborock : KeyAction

    /** The one wide key that stands in for the routines: "Log in" or "Choose routines". */
    data object OpenApp : KeyAction
}

/** A key as drawn, in card units, and its tap zone, in the widget's dp. */
internal data class GridKey(val action: KeyAction, val drawn: Area, val zone: Area)

internal enum class CardSize { NARROW, DEFAULT, WIDE }

/**
 * Which keys the widget has and where, per docs/spec.md. The width picks which
 * layout, the height how many rows; the kit places the card and its keys.
 * Play/Pause and Dock are in every one.
 *
 * [routines] is how many routine keys there are; zero with [openApp] false leaves the row empty.
 */
internal data class WidgetGrid(val width: Float, val height: Float, val routines: Int, val openApp: Boolean) {
    val size = when {
        width < NARROW_BELOW -> CardSize.NARROW
        width < WIDE_FROM -> CardSize.DEFAULT
        else -> CardSize.WIDE
    }

    private val short = rowsThatFit(height) < 2

    val rows: List<List<KeyAction>> = when {
        // No room for three keys side by side: the logo, which sends nothing, goes.
        size == CardSize.NARROW && short -> listOf(listOf(KeyAction.PlayPause, KeyAction.Dock))
        size == CardSize.NARROW -> listOf(listOf(KeyAction.PlayPause), listOf(KeyAction.Roborock, KeyAction.Dock))
        else -> listOfNotNull(
            if (short) null
            else if (openApp) listOf(KeyAction.OpenApp)
            else List(routines.coerceAtMost(MAX_ROUTINES)) { KeyAction.Routine(it) },
            listOf(KeyAction.Roborock, KeyAction.PlayPause, KeyAction.Dock),
        )
    }

    /** The card for these keys, with [key] making each one. */
    fun card(key: (KeyAction) -> KeySpec): CardSpec = keyCard(
        cardWidth(width),
        rows.map { row ->
            // Play/Pause and Dock alone are equally wide, so that Dock stays easy to hit.
            row.map { if (size == CardSize.NARROW && rows.size == 1) key(it).copy(span = 1) else key(it) }
        },
    )

    private val placed = CardLayout(width, height, card { keySpec(it, size) })
    val scale = placed.scale
    val card = placed.area
    val keys: List<GridKey> = rows.flatten().zip(placed.keys) { action, key -> GridKey(action, key.drawn, key.zone) }

    companion object {
        const val MAX_ROUTINES = 4
    }
}
