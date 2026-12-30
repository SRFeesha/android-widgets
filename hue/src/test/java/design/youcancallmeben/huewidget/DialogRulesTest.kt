package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.Room
import design.youcancallmeben.huewidget.core.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogRulesTest {
    private val rooms = listOf(Room("b", "Bedroom", "gb"), Room("o", "Office", "go"))
    private val saved = SavedRoom("b", "Sleep", "😴", "gb", nameEdited = true, emojiEdited = true)

    private fun draft(picked: String? = null, name: String? = null, emoji: String? = null, known: List<Room>? = rooms) =
        roomDraft(saved, known, picked, name, emoji)

    @Test fun theRoomDialogStartsWithTheSavedNameAndEmoji() {
        assertEquals(RoomDraft("b", "Sleep", "😴", canSave = true), draft())
        // Also while the Bridge can't be asked.
        assertEquals(RoomDraft("b", "Sleep", "😴", canSave = true), draft(known = null))
    }

    @Test fun anotherRoomBringsItsOwnNameAndDefaultEmoji() {
        assertEquals(RoomDraft("o", "Office", "💡", canSave = true), draft(picked = "o"))
        assertEquals(RoomDraft("b", "Sleep", "😴", canSave = true), draft(picked = "b"))
    }

    @Test fun aRoomCannotBeSavedWithoutANameAndOneEmoji() {
        assertFalse(draft(name = "  ").canSave)
        assertFalse(draft(emoji = "").canSave)
        assertFalse(draft(emoji = "a").canSave)
        assertFalse(roomDraft(null, rooms, null, null, null).canSave)
        assertTrue(roomDraft(null, rooms, "o", null, null).canSave)
    }

    @Test fun aPickedRoomThatIsGoneCannotBeSaved() {
        assertFalse(draft(picked = "o", name = "Study", emoji = "📚", known = rooms.take(1)).canSave)
        assertFalse(draft(picked = "o", name = "Study", emoji = "📚", known = null).canSave)
    }

    private val scenes = listOf(Scene("1", "Relax", "b"), Scene("2", "Read", "b"), Scene("3", "Relax", "b"))

    @Test fun aChosenSceneThatDisappearedCannotBeSaved() {
        assertTrue(canSaveKey("Film", "🎬", changed = true, chosen = "2", scenes))
        assertFalse(canSaveKey("Film", "🎬", changed = true, chosen = "gone", scenes))
        assertFalse(canSaveKey("Film", "🎬", changed = true, chosen = "2", emptyList()))
        // "No scene", and leaving the scene alone, need no list.
        assertTrue(canSaveKey("Film", "🎬", changed = true, chosen = null, emptyList()))
        assertTrue(canSaveKey("Film", "🎬", changed = false, chosen = null, emptyList()))
        assertFalse(canSaveKey(" ", "🎬", changed = false, chosen = null, scenes))
        assertFalse(canSaveKey("Film", "x", changed = false, chosen = null, scenes))
    }

    @Test fun scenesWithTheSameNameAreNumberedInTheList() {
        assertEquals(listOf("Relax", "Read", "Relax (2)"), listNames(scenes))
        val taken = listOf(Scene("1", "Relax", "b"), Scene("2", "Relax", "b"), Scene("3", "Relax (2)", "b"))
        assertEquals(listOf("Relax", "Relax (3)", "Relax (2)"), listNames(taken))
    }
}
