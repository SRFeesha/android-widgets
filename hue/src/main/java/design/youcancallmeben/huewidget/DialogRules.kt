package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.Room
import design.youcancallmeben.huewidget.core.Scene

/** What the room dialog shows. */
internal data class RoomDraft(val roomId: String?, val name: String, val emoji: String, val canSave: Boolean)

/**
 * The dialog for the place that holds [current], with [picked] from [rooms] and what was typed.
 * A field nobody typed in follows the room, so that a read that renames it isn't undone by Save.
 */
internal fun roomDraft(
    current: SavedRoom?,
    rooms: List<Room>?,
    picked: String?,
    typedName: String?,
    typedEmoji: String?,
): RoomDraft {
    val roomId = picked ?: current?.id
    val another = roomId != current?.id
    val room = rooms?.firstOrNull { it.id == roomId }
    val name = typedName ?: if (another) room?.name.orEmpty() else current?.name.orEmpty()
    val emoji = typedEmoji ?: if (another) room?.let { defaultEmoji(it.name) }.orEmpty() else current?.emoji.orEmpty()
    val there = roomId != null && (!another || room != null)
    return RoomDraft(roomId, name, emoji, there && name.isNotBlank() && isSingleEmoji(emoji))
}

/** A scene that was [chosen] and has since left the list can't be saved: something else must be picked. */
internal fun canSaveKey(name: String, emoji: String, changed: Boolean, chosen: String?, scenes: List<Scene>) =
    name.isNotBlank() && isSingleEmoji(emoji) && (!changed || chosen == null || scenes.any { it.id == chosen })

/** The scenes' names as listed, telling apart those the Bridge has twice: "Relax", "Relax (2)". */
internal fun listNames(scenes: List<Scene>): List<String> {
    val taken = scenes.map { it.name }.toMutableSet()
    val seen = mutableSetOf<String>()
    return scenes.map { scene ->
        if (seen.add(scene.name)) return@map scene.name
        var number = 2
        while (!taken.add("${scene.name} ($number)")) number++
        "${scene.name} ($number)"
    }
}
