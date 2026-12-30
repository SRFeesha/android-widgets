package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSetup
import design.youcancallmeben.huewidget.core.Room
import design.youcancallmeben.huewidget.core.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupRulesTest {
    private val bridge = BridgeSetup(
        rooms = listOf(
            Room("k", "Kitchen", "gk"), Room("m", "UPSTAIRS", "gm"), Room("b", "bedroom", "gb"),
            Room("o", "Office", "go"),
        ),
        scenes = listOf(
            Scene("p", "Productivity", "m"), Scene("f", "Film", "m"), Scene("x", "Relax", "m"),
            Scene("g", "gaming", "m"), Scene("l", "Low", "b"), Scene("kl", "Chill", "k"),
            Scene("ox", "relax", "o"), Scene("og", "Gaming", "o"),
        ),
        allLightsId = "all",
    )

    private val setup = defaultSetup(bridge)

    private fun Setup.places() = rooms.flatMap { it.keys }
    private fun Setup.key(id: String) = places().single { it.id == id }
    private fun Setup.faces() = places().map { Triple(it.id, it.name, it.emoji) }

    private val fiveFaces = listOf(
        Triple("low", "Low", "🌙"), Triple("chill", "Chill", "🛋️"), Triple("gaming", "Gaming", "🎮"),
        Triple("film", "Film", "🎬"), Triple("productivity", "Productivity", "💻"),
    )

    @Test fun thereAreFivePlacesAndEachGetsTheSceneOfItsNameInItsRoom() {
        assertEquals("b" to "m", setup.first?.id to setup.second?.id)
        assertEquals(fiveFaces, setup.faces())
        // Chill has none: the only scene of that name is in the kitchen.
        assertEquals(listOf("l", null, "g", "f", "p"), setup.places().map { it.scene?.id })
        assertEquals("gaming", setup.key("gaming").scene?.name)
        assertEquals("all", setup.allLightsId)
    }

    @Test fun aRoomThatIsNotFoundLeavesItsPlaceEmpty() {
        val only = defaultSetup(bridge.copy(rooms = listOf(Room("m", "Upstairs", "gm"))))
        assertNull(only.first)
        assertEquals(listOf("chill", "gaming", "film", "productivity"), only.places().map { it.id })
    }

    @Test fun defaultEmojiFollowTheName() {
        val expected = mapOf(
            "Bedroom" to "🛏️", "upstairs" to "⬆️", "LOW" to "🌙", "Chill" to "🛋️", "Gaming" to "🎮",
            "Film" to "🎬", "Productivity" to "💻", "Relax" to "💡",
        )
        assertEquals(expected, expected.keys.associateWith(::defaultEmoji))
    }

    @Test fun bindingChangesOnlyTheSceneAndTwoKeysMayShareOne() {
        val bound = bindScene(bindScene(setup, "chill", "x", bridge), "film", "x", bridge)
        assertEquals("x" to "x", bound.key("chill").scene?.id to bound.key("film").scene?.id)
        assertEquals(fiveFaces, bound.faces())
        assertNull(bindScene(bound, "chill", null, bridge).key("chill").scene)
    }

    @Test fun onlyASceneOfTheKeysOwnRoomCanBeBound() {
        assertEquals(setup, bindScene(setup, "film", "l", bridge))
        assertEquals(setup, bindScene(setup, "film", "nope", bridge))
        assertEquals(setup, bindScene(setup, "nope", "x", bridge))
    }

    @Test fun hidingKeepsEverythingElse() {
        val hidden = hideKey(setup, "film", true)
        assertEquals(setup.key("film").copy(hidden = true), hidden.key("film"))
        assertEquals(setup, hideKey(hidden, "film", false))
    }

    @Test fun renamingChangesTheKeysFaceAndNotItsScene() {
        val renamed = renameKey(setup, "film", "Cinema", "🍿")
        assertEquals(setup.key("film").copy(name = "Cinema", emoji = "🍿"), renamed.key("film"))
    }

    @Test fun aRenamedRoomKeepsItsNameAndEmojiThroughARefresh() {
        val renamed = renameRoom(setup, "b", "Cave", "🦇")
        val after = refresh(renamed, bridge.copy(rooms = listOf(Room("b", "Bed", "gb2"))))
        assertEquals(listOf("Cave", "🦇", "gb2"), after.first!!.let { listOf(it.name, it.emoji, it.groupedLightId) })
        // Saving without changing anything is not an edit.
        assertEquals(setup, renameRoom(setup, "b", "bedroom", "🛏️"))
    }

    @Test fun anotherRoomKeepsTheKeysAndOnlySameNamedScenes() {
        val mine = renameKey(hideKey(bindScene(setup, "chill", "x", bridge), "film", true), "film", "Cinema", "🍿")
        val moved = chooseRoom(mine, 1, "o", bridge)
        assertEquals("Office" to "go", moved.second?.name to moved.second?.groupedLightId)
        assertEquals(mine.first, moved.first)
        assertEquals(mine.faces(), moved.faces())
        assertEquals(true, moved.key("film").hidden)
        // Chill was bound to Relax and finds it there; Gaming finds Gaming; the others have none.
        assertEquals(listOf("ox", "og", null, null), moved.second!!.keys.map { it.scene?.id })
    }

    @Test fun choosingARoomForAnEmptyPlaceBindsByTheKeysName() {
        val empty = Setup(first = null, second = null, allLightsId = "all")
        val chosen = chooseRoom(chooseRoom(empty, 0, "b", bridge), 1, "m", bridge)
        assertEquals(setup.places(), chosen.places())
        assertEquals(setup, chooseRoom(setup, 1, "m", bridge))
        assertEquals(setup, chooseRoom(setup, 1, "nope", bridge))
    }

    @Test fun refreshFollowsTheBridgeWithoutTouchingTheKeys() {
        val after = refresh(
            setup,
            bridge.copy(
                rooms = listOf(Room("m", "Upstairs", "gm2"), Room("b", "Bed", "gb2")),
                scenes = bridge.scenes.filterNot { it.id == "f" }.map { it.copy(name = "New ${it.name}") },
                allLightsId = "all2",
            ),
        )
        assertEquals(listOf("Upstairs", "gm2"), after.second!!.let { listOf(it.name, it.groupedLightId) })
        assertEquals(fiveFaces, after.faces())
        assertEquals(BoundScene("g", "New gaming"), after.key("gaming").scene)
        assertEquals(BoundScene("f", "Film", missing = true), after.key("film").scene)
        assertNull(after.key("chill").scene)
        assertEquals("all2", after.allLightsId)
        assertEquals(BoundScene("f", "Film"), refresh(after, bridge).key("film").scene)
    }
}
