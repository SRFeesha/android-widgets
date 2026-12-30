package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSetup

private val EMOJI = mapOf(
    "bedroom" to "🛏️", "upstairs" to "⬆️", "low" to "🌙", "chill" to "🛋️",
    "gaming" to "🎮", "film" to "🎬", "productivity" to "💻",
)

/** For a name without an emoji of its own. */
internal const val PLAIN_EMOJI = "💡"

fun defaultEmoji(name: String): String = EMOJI[name.trim().lowercase()] ?: PLAIN_EMOJI

/** The rooms to preselect, for the first and second place on the card. */
private val ROOMS = listOf("Bedroom", "Upstairs")

/** The scene keys under each of them. A key's id is its first name, in lower case. */
private val KEYS = listOf(listOf("Low"), listOf("Chill", "Gaming", "Film", "Productivity"))

/** The choice offered after connecting: only what is recognised by name. */
fun defaultSetup(bridge: BridgeSetup): Setup =
    ROOMS.foldIndexed(Setup(null, null, bridge.allLightsId)) { place, setup, name ->
        val room = bridge.rooms.firstOrNull { it.name.equals(name, ignoreCase = true) }
        if (room == null) setup else chooseRoom(setup, place, room.id, bridge)
    }

/**
 * Puts another room in [place] (0 or 1). Its keys stay as they are, each bound to the new room's
 * scene of the same name as the one it had, or else as the key itself, or else to none.
 */
fun chooseRoom(setup: Setup, place: Int, roomId: String, bridge: BridgeSetup): Setup {
    val room = bridge.rooms.firstOrNull { it.id == roomId } ?: return setup
    val old = if (place == 0) setup.first else setup.second
    if (old?.id == roomId) return setup
    fun named(name: String) = bridge.scenes
        .firstOrNull { it.roomId == roomId && it.name.equals(name, ignoreCase = true) }
        ?.let { BoundScene(it.id, it.name) }
    val keys = old?.keys ?: KEYS[place].map { SceneKey(it.lowercase(), it, defaultEmoji(it)) }
    val chosen = SavedRoom(
        room.id, room.name, defaultEmoji(room.name), room.groupedLightId,
        keys = keys.map { key -> key.copy(scene = key.scene?.let { named(it.name) } ?: named(key.name)) },
    )
    return if (place == 0) setup.copy(first = chosen) else setup.copy(second = chosen)
}

private fun Setup.mapRooms(change: (SavedRoom) -> SavedRoom) =
    copy(first = first?.let(change), second = second?.let(change))

private fun Setup.mapKey(placeId: String, change: (SavedRoom, SceneKey) -> SceneKey) = mapRooms { room ->
    room.copy(keys = room.keys.map { if (it.id == placeId) change(room, it) else it })
}

/** Binds a scene of the key's own room, or none with a null [sceneId]. */
fun bindScene(setup: Setup, placeId: String, sceneId: String?, bridge: BridgeSetup): Setup =
    setup.mapKey(placeId) { room, key ->
        if (sceneId == null) return@mapKey key.copy(scene = null)
        val scene = bridge.scenes.firstOrNull { it.id == sceneId && it.roomId == room.id } ?: return@mapKey key
        key.copy(scene = BoundScene(scene.id, scene.name))
    }

fun hideKey(setup: Setup, placeId: String, hidden: Boolean): Setup =
    setup.mapKey(placeId) { _, key -> key.copy(hidden = hidden) }

fun renameKey(setup: Setup, placeId: String, name: String, emoji: String): Setup =
    setup.mapKey(placeId) { _, key -> key.copy(name = name, emoji = emoji) }

/** What is changed here survives a refresh. */
fun renameRoom(setup: Setup, roomId: String, name: String, emoji: String): Setup = setup.mapRooms {
    if (it.id != roomId) it else it.copy(
        name = name,
        emoji = emoji,
        nameEdited = it.nameEdited || name != it.name,
        emojiEdited = it.emojiEdited || emoji != it.emoji,
    )
}

/**
 * [setup] brought up to date with the Bridge. Keys and edited room names stay, and a deleted scene
 * is marked as missing. A deleted room stays as it was.
 */
fun refresh(setup: Setup, bridge: BridgeSetup): Setup = setup.mapRooms { saved ->
    val room = bridge.rooms.firstOrNull { it.id == saved.id }
    saved.copy(
        name = if (saved.nameEdited) saved.name else room?.name ?: saved.name,
        emoji = if (saved.emojiEdited || room == null) saved.emoji else defaultEmoji(room.name),
        groupedLightId = room?.groupedLightId ?: saved.groupedLightId,
        keys = saved.keys.map { key ->
            val bound = key.scene ?: return@map key
            val scene = bridge.scenes.firstOrNull { it.id == bound.id && it.roomId == saved.id }
            key.copy(scene = if (scene == null) bound.copy(missing = true) else BoundScene(scene.id, scene.name))
        },
    )
}.copy(allLightsId = bridge.allLightsId)
