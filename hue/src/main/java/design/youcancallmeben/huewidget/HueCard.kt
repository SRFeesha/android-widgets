package design.youcancallmeben.huewidget

import design.youcancallmeben.widgetkit.ButtonSnapshot
import design.youcancallmeben.widgetkit.CARD_MARGIN
import design.youcancallmeben.widgetkit.DEFAULT_CARD
import design.youcancallmeben.widgetkit.KEY_GAP
import design.youcancallmeben.widgetkit.NARROW_BELOW
import design.youcancallmeben.widgetkit.cardWidth
import design.youcancallmeben.widgetkit.keyCard
import design.youcancallmeben.widgetkit.rowsThatFit
import design.youcancallmeben.widgetkit.CardSpec
import design.youcancallmeben.widgetkit.IconPath
import design.youcancallmeben.widgetkit.KeyArt
import design.youcancallmeben.widgetkit.widgetIcon
import design.youcancallmeben.widgetkit.KeyFaceColor
import design.youcancallmeben.widgetkit.KeySpec
import design.youcancallmeben.widgetkit.KeyState

internal const val CONNECT_KEY = "connect"

private val LIT = KeyFaceColor.Fixed(top = 0xFFFFE3A3.toInt(), bottom = 0xFFFFF3D2.toInt(), ink = 0xFF292524.toInt())

/** Drawn 18 of the card's 22 units wide, as in the mockup. */
private fun icon(vararg paths: String) =
    KeyArt.Icon(paths.map { IconPath(it, 2f) }, centerX = 12f, centerY = 12f, units = 24f * 22 / 18)

private val CLOCK = icon("M4 13a8 8 0 1 0 16 0a8 8 0 1 0-16 0", "M12 9v4l2.5 2M9.5 2.5h5")
private val POWER = icon("M12 3v8M6.3 6.8a8 8 0 1 0 11.4 0")

private val SUN = icon(
    "M8 12a4 4 0 1 0 8 0a4 4 0 1 0-8 0",
    "M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6L7 7M17 17l1.4 1.4M5.6 18.4L7 17M17 7l1.4-1.4",
)

/** What a key is doing at the moment: nothing is [KeyState.IDLE] with no [text]. */
private class Now(val state: KeyState, val text: String)

private fun HueState.showing(keyId: String, now: Long): Now {
    val idle = Now(KeyState.IDLE, "")
    val event = keyEvent(keyId, now) ?: return idle
    val state = when (event.kind) {
        KeyKind.SENDING -> KeyState.SENDING
        KeyKind.DONE -> KeyState.SUCCEEDED
        KeyKind.FAILED -> KeyState.FAILED
    }
    return when (ButtonSnapshot(state, event.atMillis).effective(now)) {
        KeyState.IDLE -> idle
        KeyState.SENDING -> Now(state, "Sending")
        else -> Now(state, event.text)
    }
}

/** [what] the key is, what just happened to it, and what a tap [does]. */
private fun describe(what: String, event: Now, does: String): String = when {
    event.state == KeyState.SENDING -> "$what. Sending"
    event.state == KeyState.FAILED -> "$what. ${event.text}. $does"
    else -> "$what. $does"
}

private fun HueState.room(room: SavedRoom, now: Long): KeySpec {
    val id = roomKey(room.id)
    val on = roomsOn[room.id] == true
    val event = showing(id, now)
    return KeySpec(
        id, span = 3, widgetIcon(room.emoji), room.name,
        label = event.text.ifEmpty { if (on) "On" else "Off" },
        event.state,
        describe("${room.name}, ${if (on) "on" else "off"}", event, if (on) "Turns off" else "Turns on"),
        face = if (on) LIT else KeyFaceColor.Wallpaper,
        sideBySide = true,
    )
}

private fun HueState.scene(key: SceneKey, now: Long): KeySpec {
    val id = sceneKey(key.id)
    val event = showing(id, now)
    val bound = key.scene?.missing == false
    val what = if (event.state == KeyState.SUCCEEDED) "${key.name} scene, ${event.text}" else "${key.name} scene"
    return KeySpec(
        id, span = 1, widgetIcon(key.emoji), name = "",
        label = event.text.ifEmpty { if (bound) "" else "Choose scene" },
        event.state,
        if (!bound && event.state == KeyState.IDLE) "${key.name}, no scene. Opens the app to choose one"
        else describe(what, event, "Starts it"),
    )
}

private fun HueState.dim(room: SavedRoom, now: Long): KeySpec {
    val id = dimKey(room.id)
    val event = showing(id, now)
    val what = if (event.state == KeyState.SUCCEEDED) "Dim ${room.name}, ${event.text}" else "Dim ${room.name}"
    return KeySpec(
        id, span = 1, SUN, name = "",
        label = event.text,
        event.state,
        describe(what, event, "Sets 25, 50 or 75 percent"),
    )
}

private fun HueState.timer(now: Long): KeySpec {
    val event = showing(TIMER_KEY, now)
    val end = countdown(now)
    val name = if (end == null) "Off in 5 min" else "Off at ${clock(end)}"
    val what = if (event.state == KeyState.SUCCEEDED && event.text != name) "${event.text}. $name" else name
    return KeySpec(
        TIMER_KEY, span = 2, CLOCK,
        name = if (event.text.isNotEmpty()) "" else if (end == null) "5 min" else name,
        label = event.text,
        event.state,
        describe(what, event, if (end == null) "Starts the timer" else "Cancels the timer"),
        sideBySide = true,
    )
}

private fun HueState.allOff(now: Long): KeySpec {
    val event = showing(ALL_OFF_KEY, now)
    return KeySpec(
        ALL_OFF_KEY, span = 2, POWER,
        name = if (event.text.isEmpty()) "All off" else "",
        label = event.text,
        event.state,
        describe(if (event.state == KeyState.SUCCEEDED) "All off, done" else "All off", event, "Turns off every light"),
        sideBySide = true,
    )
}

/** The narrowest column of a row of keys beside another. */
private const val COLUMN = 160f

/** One row of keys. With too little room, the rows with the higher [rank] go first. */
private class Row(val rank: Int, val keys: List<KeySpec>)

private const val FIRST_ROOM = 0
private const val SECOND_ROOM = 1
private const val CONTROLS = 2
private const val SCENES = 3

/**
 * The rows of one card, out of [wanted] in reading order, for a widget [width] by [height] dp:
 * as many as fit, beside each other where one column is not enough and there is width for more.
 */
private fun arrange(wanted: List<Row>, width: Float, height: Float): CardSpec {
    val fit = rowsThatFit(height)
    val most = ((width - 2 * CARD_MARGIN + KEY_GAP) / (COLUMN + KEY_GAP)).toInt().coerceAtLeast(1)
    val columns = (1..most).firstOrNull { it * fit >= wanted.size } ?: most
    val kept = wanted.sortedBy { it.rank }.take(fit * columns).toSet()
    var rows = wanted.filter { it in kept }.map { it.keys }

    // One row only, with two rooms: both room keys, without the keys beside them.
    if (fit * columns == 1 && wanted.count { it.rank <= SECOND_ROOM } == 2) {
        val rooms = wanted.filter { it.rank <= SECOND_ROOM }.map { it.keys.first().copy(span = 1) }
        rows = listOf(rooms)
    }
    if (columns == 1) return keyCard(cardWidth(width), rows)
    val wide = 2 * CARD_MARGIN + columns * (DEFAULT_CARD - 2 * CARD_MARGIN) + (columns - 1) * KEY_GAP
    return keyCard(minOf(width, wide), rows.chunked(columns, ::beside))
}

/** [rows] as one, each with the same width whatever its keys add up to. */
private fun beside(rows: List<List<KeySpec>>): List<KeySpec> {
    val totals = rows.map { row -> row.sumOf { it.span } }
    val units = totals.reduce { a, b -> a * b / gcd(a, b) }
    return rows.zip(totals).flatMap { (row, total) -> row.map { it.copy(span = it.span * units / total) } }
}

private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

/**
 * Scene shortcuts above the rooms, with the whole-home controls at the bottom, for a widget
 * [width] by [height] dp. A narrow one has no key beside a room, and two scenes to a row.
 */
fun hueCard(state: HueState, connected: Boolean, now: Long, width: Float, height: Float): CardSpec {
    val setup = state.setup
    if (!connected || setup == null) {
        val name = if (connected) "Open Hue Widget" else "Connect Bridge"
        val key = KeySpec(
            CONNECT_KEY, span = 1, KeyArt.None, name, "", KeyState.IDLE, "$name. Opens the app",
        )
        return keyCard(cardWidth(width), listOf(listOf(key)))
    }
    val narrow = width < NARROW_BELOW
    fun SavedRoom.scenes() = keys.filterNot { it.hidden }.map { state.scene(it, now) }
    // Keep Bridge names and explicit edits intact. Only relabel the widget.
    fun SavedRoom.forWidget(): SavedRoom {
        if (nameEdited) return this
        if (!name.trim().equals("bathroom", true)) return this
        if (listOfNotNull(setup.first, setup.second).any { it.id != id && it.name.equals("WC", true) }) return this
        return copy(name = "WC")
    }
    // A room saved before its name had an emoji of its own: don't wait for the next read of the Bridge.
    // Only for the Bridge's own name: a room renamed here keeps what its editor shows.
    fun SavedRoom.withEmoji() =
        if (nameEdited || emojiEdited || emoji != PLAIN_EMOJI) this else copy(emoji = defaultEmoji(name))
    val first = setup.first?.withEmoji()?.forWidget()
    val second = setup.second?.withEmoji()?.forWidget()
    val scenes = second?.scenes().orEmpty()
    val rows = scenes.chunked(if (narrow) 2 else scenes.size.coerceAtLeast(1)).map { Row(SCENES, it) } +
        listOfNotNull(
            first?.let { Row(FIRST_ROOM, listOf(state.room(it, now)) + if (narrow) emptyList() else it.scenes()) },
            second?.let { Row(SECOND_ROOM, listOfNotNull(state.room(it, now), state.dim(it, now).takeUnless { narrow })) },
            Row(CONTROLS, listOf(state.timer(now), state.allOff(now))),
        )
    return arrange(rows, width, height)
}
