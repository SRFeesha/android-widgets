package design.youcancallmeben.robowidget

import design.youcancallmeben.robowidget.core.UserMessages
import design.youcancallmeben.widgetkit.ButtonSnapshot.TileState
import design.youcancallmeben.widgetkit.CardLayout
import design.youcancallmeben.widgetkit.CardSpec
import design.youcancallmeben.widgetkit.IconPath
import design.youcancallmeben.widgetkit.KeyArt
import design.youcancallmeben.widgetkit.widgetIcon
import design.youcancallmeben.widgetkit.KeyFaceColor
import design.youcancallmeben.widgetkit.KeySpec

/** What just happened to a key; [label] is empty when nothing did. */
internal data class KeyStatus(val state: TileState, val label: String) {
    companion object {
        val Idle = KeyStatus(TileState.IDLE, "")
    }
}

internal fun WidgetState?.keyStatus(now: Long): KeyStatus {
    if (this == null) return KeyStatus.Idle
    val effective = snapshot.effective(now)
    return when {
        effective == TileState.IDLE -> KeyStatus.Idle
        snapshot.state == TileState.SENDING && effective == TileState.FAILED -> KeyStatus(effective, UserMessages.CHECK_VACUUM)
        label == "Log in" -> KeyStatus(effective, "Log in again")
        else -> KeyStatus(effective, label.trimEnd('…'))
    }
}

/** What a key shows. [emoji] is for routines; [name] appears under the icon in the wide card. */
internal data class KeyFace(val name: String = "", val emoji: String = "", val status: KeyStatus = KeyStatus.Idle)

internal val KeyAction.id: String
    get() = when (this) {
        KeyAction.PlayPause -> "playpause"
        KeyAction.Dock -> "dock"
        is KeyAction.Routine -> "routine:$index"
        KeyAction.Roborock -> "roborock"
        KeyAction.OpenApp -> "openapp"
    }

/** The card for the kit to draw: this grid's keys, each with what [faces] puts on it. */
internal fun WidgetGrid.spec(faces: Map<KeyAction, KeyFace>, description: (KeyAction) -> String = { "" }): CardSpec =
    card { keySpec(it, size, faces[it] ?: KeyFace(), description(it)) }

internal fun WidgetGrid.layout(faces: Map<KeyAction, KeyFace> = emptyMap()) = CardLayout(width, height, spec(faces))

internal fun keySpec(action: KeyAction, size: CardSize, face: KeyFace = KeyFace(), description: String = "") = KeySpec(
    id = action.id,
    span = when (action) {
        KeyAction.PlayPause -> 2
        KeyAction.OpenApp -> 4
        else -> 1
    },
    art = when (action) {
        KeyAction.PlayPause -> PLAY_PAUSE_ICON
        KeyAction.Dock -> DOCK_ICON
        is KeyAction.Routine -> widgetIcon(face.emoji)
        KeyAction.Roborock -> LOGO
        KeyAction.OpenApp -> KeyArt.None
    },
    // Only the wide card has room for names. The logo key never says anything.
    name = if (action != KeyAction.Roborock && (size == CardSize.WIDE || action == KeyAction.OpenApp)) face.name else "",
    label = face.status.label,
    state = face.status.state,
    description = description,
    face = if (action == KeyAction.Roborock) ROBOROCK_RED else KeyFaceColor.Wallpaper,
    // Routines sit back a little behind the controls.
)

private val WHITE = 0xFFFFFFFF.toInt()
private val ROBOROCK_RED = KeyFaceColor.Fixed(top = 0xFFE90027.toInt(), bottom = 0xFFC90022.toInt(), ink = WHITE, edge = 0xFF84091B.toInt())

private val PLAY_PAUSE_ICON = KeyArt.Icon(
    listOf(
        IconPath("M2.6 6.5c0-1.5 1.6-2.4 2.9-1.6l5 3.3c1.2.8 1.2 2.7 0 3.5l-5 3.3c-1.3.8-2.9-.1-2.9-1.6z", 2f),
        IconPath("M14.4 5v10M18.2 5v10", 2.5f),
    ),
)

private val DOCK_ICON = KeyArt.Icon(
    listOf(IconPath("M3.6 9.7c0-.9.4-1.7 1.1-2.2l3.6-2.8c1-.8 2.4-.8 3.4 0l3.6 2.8c.7.5 1.1 1.3 1.1 2.2v3.7c0 1.6-1.2 2.8-2.8 2.8H6.4c-1.6 0-2.8-1.2-2.8-2.8z", 2f)),
)

/** Roborock's mark, 3430 path units for a little more than the size of an icon, y upwards. */
private val LOGO = KeyArt.Icon(
    listOf(IconPath("M1485 3839 c-91 -89 -165 -165 -165 -170 0 -5 414 -9 943 -9 l942 -1 -171 -167 c-166 -163 -679 -662 -959 -932 -183 -177 -388 -376 -979 -951 -93 -90 -181 -175 -194 -189 -89 -91 -58 -235 61 -285 56 -23 3138 -23 3194 0 119 50 150 194 61 285 -13 14 -266 264 -563 555 -296 292 -550 542 -563 558 -36 38 -34 39 -170 -96 l-123 -122 153 -150 c84 -82 275 -270 424 -417 l272 -268 -1087 0 -1086 0 145 142 c136 134 241 236 620 603 85 83 236 229 335 325 99 96 313 303 475 460 162 157 365 353 450 436 85 83 181 175 214 205 115 107 130 217 39 300 -54 50 -33 49 -1099 49 l-1004 0 -165 -161z")),
    centerX = 2565f,
    centerY = 2560f,
    units = 343 * 10 / (1.05f * .95f),
    flipped = true,
    color = WHITE,
)
