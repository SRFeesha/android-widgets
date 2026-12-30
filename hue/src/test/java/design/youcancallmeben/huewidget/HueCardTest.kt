package design.youcancallmeben.huewidget

import design.youcancallmeben.widgetkit.CardLayout
import design.youcancallmeben.widgetkit.CardSpec
import design.youcancallmeben.widgetkit.KEY_HEIGHT
import design.youcancallmeben.widgetkit.KeyArt
import design.youcancallmeben.widgetkit.KeyFaceColor
import design.youcancallmeben.widgetkit.KeySpec
import design.youcancallmeben.widgetkit.KeyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

private val NOW = LocalDateTime.of(2026, 12, 25, 23, 40).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

private fun key(id: String, name: String, emoji: String, hidden: Boolean = false, bound: Boolean = true) =
    SceneKey(id, name, emoji, hidden, if (bound) BoundScene("s-$id", name) else null)

private val SETUP = Setup(
    SavedRoom("bed", "Bedroom", "🛏️", "g-bed", keys = listOf(key("low", "Low", "🌙"))),
    SavedRoom(
        "top", "Upstairs", "⬆️", "g-top",
        keys = listOf(
            key("chill", "Chill", "🛋️"), key("gaming", "Gaming", "🎮"),
            key("film", "Film", "🎬"), key("productivity", "Productivity", "💻"),
        ),
    ),
    "g-all",
)

class HueCardTest {
    private val state = HueState(setup = SETUP, roomsOn = mapOf("top" to true))

    private fun card(
        state: HueState = this.state, connected: Boolean = true, now: Long = NOW, width: Float = 226f, height: Float = 339f,
    ) = hueCard(state, connected, now, width, height)
    private fun at(width: Float, height: Float, state: HueState = this.state) = card(state, width = width, height = height)
    private fun CardSpec.placed(width: Float, height: Float) = CardLayout(width, height, this).keys
    private fun CardSpec.ids() = rows.map { row -> row.map { it.id } }
    private fun CardSpec.key(id: String): KeySpec = rows.flatten().first { it.id == id }
    private fun HueState.event(id: String, kind: KeyKind, text: String, at: Long = NOW) =
        copy(keys = keys + (id to KeyEvent(kind, text, at)))

    private fun hidden(vararg ids: String) = state.copy(
        setup = SETUP.copy(
            first = SETUP.first!!.copy(keys = SETUP.first!!.keys.map { it.copy(hidden = it.id in ids) }),
            second = SETUP.second!!.copy(keys = SETUP.second!!.keys.map { it.copy(hidden = it.id in ids) }),
        ),
    )

    @Test fun roomLabelsRespectEditsAndKeepKitchen() {
        val setup = SETUP.copy(first = SETUP.first!!.copy(name = "Bathroom"), second = SETUP.second!!.copy(name = "Kitchen"))
        val keys = card(state.copy(setup = setup))
        assertEquals("WC", keys.key("room:bed").name)
        assertEquals("Kitchen", keys.key("room:top").name)
        val edited = setup.copy(first = setup.first!!.copy(nameEdited = true))
        assertEquals("Bathroom", card(state.copy(setup = edited)).key("room:bed").name)
    }

    /** The setup is stored as the Bridge named it, so an update changes only what the widget computes. */
    @Test fun anUpstairsRoomIsShownAsTheBridgeNamesItAndATypedNameWins() {
        fun room(setup: Setup) = card(state.copy(setup = setup)).key("room:top")
        assertEquals("Upstairs", room(SETUP).name)
        val typed = renameRoom(SETUP, "top", "Greenhouse", "⬆️")
        assertEquals("Greenhouse", room(typed).name)
        assertEquals(room(SETUP).art, room(typed).art)
    }

    @Test fun scenesAboveRoomsAndWholeHomeControls() {
        val card = card()
        assertEquals(listOf(226f, 339f, 11f, 5f, 9f), listOf(card.width, card.height, card.margin, card.gap, card.rowGap))
        assertEquals(
            listOf(
                listOf("scene:chill", "scene:gaming", "scene:film", "scene:productivity"),
                listOf("room:bed", "scene:low"),
                listOf("room:top", "dim:top"),
                listOf("timer", "alloff"),
            ),
            card.ids(),
        )
        assertEquals(listOf(listOf(1, 1, 1, 1), listOf(3, 1), listOf(3, 1), listOf(2, 2)), card.rows.map { row -> row.map { it.span } })
    }

    @Test fun everyTapZoneAtFullSizeIsAtLeast44dp() {
        val card = card()
        for (placed in CardLayout(card.width, card.height, card).keys) {
            assertTrue("${placed.key.id} is ${placed.zone.width}x${placed.zone.height}", placed.zone.width >= 44f && placed.zone.height >= 44f)
        }
    }

    @Test fun theSecondRoomHasADimKey() {
        val idle = card().key("dim:top")
        assertEquals("", idle.label)
        assertEquals("Dim Upstairs. Sets 25, 50 or 75 percent", idle.description)
        val done = card(state.event("dim:top", KeyKind.DONE, "50%")).key("dim:top")
        assertEquals("50%", done.label)
        assertEquals("Dim Upstairs, 50%. Sets 25, 50 or 75 percent", done.description)
    }

    @Test fun anUpstairsRoomSavedWithoutAnEmojiHasTheArrowToo() {
        // As saved before "Upstairs" had an emoji of its own.
        val saved = SETUP.second!!.copy(emoji = "💡")
        fun art(room: SavedRoom) = card(state.copy(setup = SETUP.copy(second = room))).key("room:top").art
        val arrow = card().key("room:top").art
        assertTrue(arrow is KeyArt.Icon)
        assertEquals(arrow, art(saved))
        assertEquals("a chosen emoji stays", KeyArt.Emoji("💡"), art(saved.copy(emojiEdited = true)))
        assertEquals(KeyArt.Emoji("💡"), art(saved.copy(name = "Office")))
        // Its default follows the Bridge's name, as in the editor and after a refresh.
        assertEquals("a renamed room keeps its emoji", KeyArt.Emoji("💡"), art(saved.copy(nameEdited = true)))
    }

    @Test fun aRoomKeyNamesTheRoomAndSaysOnOrOff() {
        val off = card().key("room:bed")
        assertEquals(listOf("Bedroom", "Off"), listOf(off.name, off.label))
        assertTrue(off.art is KeyArt.Icon)
        assertTrue(off.sideBySide)
        assertEquals(KeyFaceColor.Wallpaper, off.face)
        assertEquals("Bedroom, off. Turns on", off.description)

        val on = card().key("room:top")
        assertEquals(listOf("Upstairs", "On"), listOf(on.name, on.label))
        assertEquals("Upstairs, on. Turns off", on.description)
    }

    @Test fun aRoomThatIsOnIsWarmYellowWithReadableInk() {
        val face = card().key("room:top").face as KeyFaceColor.Fixed
        assertEquals(0xFFFFE3A3.toInt(), face.top)
        assertEquals(0xFFFFF3D2.toInt(), face.bottom)
        // The ink, and the orange of words after a success.
        for (ink in listOf(face.ink, 0xFF9A3A0C.toInt())) for (under in listOf(face.top, face.bottom)) {
            assertTrue(contrast(ink, under) >= 4.5)
        }
    }

    private fun contrast(a: Int, b: Int): Double {
        fun luminance(c: Int): Double {
            fun channel(shift: Int): Double {
                val v = ((c shr shift) and 0xFF) / 255.0
                return if (v <= .04045) v / 12.92 else Math.pow((v + .055) / 1.055, 2.4)
            }
            return .2126 * channel(16) + .7152 * channel(8) + .0722 * channel(0)
        }
        val (light, dark) = listOf(luminance(a), luminance(b)).sortedDescending()
        return (light + .05) / (dark + .05)
    }

    @Test fun aSceneKeyShowsOnlyItsEmoji() {
        val low = card().key("scene:low")
        assertTrue(low.art is KeyArt.Icon)
        assertEquals(listOf("", ""), listOf(low.name, low.label))
        assertEquals("Low scene. Starts it", low.description)
    }

    @Test fun aSceneKeyWithNoSceneOrAMissingOneAsksForOne() {
        val none = SETUP.first!!.copy(keys = listOf(key("low", "Low", "🌙", bound = false)))
        val gone = SETUP.first!!.copy(keys = listOf(SceneKey("low", "Low", "🌙", scene = BoundScene("s", "Low", missing = true))))
        for (room in listOf(none, gone)) {
            val low = card(state.copy(setup = SETUP.copy(first = room))).key("scene:low")
            assertEquals("Choose scene", low.label)
            assertEquals("Low, no scene. Opens the app to choose one", low.description)
        }
    }

    @Test fun whatJustHappenedIsOnTheKey() {
        val low = card(state.event("scene:low", KeyKind.DONE, "Set")).key("scene:low")
        assertEquals(KeyState.SUCCEEDED, low.state)
        assertEquals("Set", low.label)
        assertEquals("Low scene, Set. Starts it", low.description)

        val sending = card(state.event("room:bed", KeyKind.SENDING, "")).key("room:bed")
        assertEquals(listOf("Bedroom", "Sending"), listOf(sending.name, sending.label))
        assertEquals(KeyState.SENDING, sending.state)
        assertEquals("Bedroom, off. Sending", sending.description)

        val failed = card(state.event("room:top", KeyKind.FAILED, "Check lights")).key("room:top")
        assertEquals(KeyState.FAILED, failed.state)
        assertEquals("Check lights", failed.label)
        assertEquals("Upstairs, on. Check lights. Turns off", failed.description)
    }

    @Test fun eventsLastAsLongAsAKeyStateDoes() {
        val done = state.event("scene:low", KeyKind.DONE, "Set")
        assertEquals("Set", card(done, now = NOW + 4_000).key("scene:low").label)
        assertEquals("", card(done, now = NOW + 4_001).key("scene:low").label)
        assertEquals(KeyState.IDLE, card(done, now = NOW + 4_001).key("scene:low").state)

        val failed = state.event("scene:low", KeyKind.FAILED, "Failed")
        assertEquals("Failed", card(failed, now = NOW + 60_000).key("scene:low").label)
        assertEquals("", card(failed, now = NOW + 60_001).key("scene:low").label)

        val stuck = state.event("scene:low", KeyKind.SENDING, "")
        val later = card(stuck, now = NOW + 30_001).key("scene:low")
        assertEquals(listOf("Check lights", "FAILED"), listOf(later.label, later.state.name))
        assertEquals("", card(stuck, now = NOW + 90_001).key("scene:low").label)
    }

    @Test fun theTimerKey() {
        val idle = card().key("timer")
        assertEquals("5 min", idle.name)
        assertEquals("Off in 5 min. Starts the timer", idle.description)
        assertTrue(idle.sideBySide)

        val running = state.copy(offAtMillis = NOW + 5 * 60_000)
        val at = card(running).key("timer")
        assertEquals("Off at 23:45", at.name)
        assertEquals("Off at 23:45. Cancels the timer", at.description)
        assertEquals("5 min", card(running, now = NOW + 5 * 60_000).key("timer").name)

        val cancelled = card(state.event("timer", KeyKind.DONE, "Cancelled")).key("timer")
        assertEquals(listOf("", "Cancelled"), listOf(cancelled.name, cancelled.label))
    }

    @Test fun allOff() {
        val key = card().key("alloff")
        assertEquals("All off", key.name)
        assertEquals("All off. Turns off every light", key.description)
        assertTrue(key.sideBySide)
    }

    @Test fun hiddenKeysGiveTheirSpaceToTheRestOfTheRow() {
        val card = card(hidden("gaming", "film"))
        assertEquals(listOf("scene:chill", "scene:productivity"), card.ids().first())
        assertEquals(339f, card.height, .01f)
        val wide = CardLayout(card.width, card.height, card).keys.first { it.key.id == "scene:chill" }
        assertEquals((204f - 5) / 2, wide.drawn.width, .01f)
    }

    @Test fun aRoomWithoutSceneKeysTakesTheWholeRow() {
        val card = card(hidden("low"))
        assertEquals(listOf("room:bed"), card.ids()[1])
        assertEquals(204f, CardLayout(card.width, card.height, card).keys.single { it.key.id == "room:bed" }.drawn.width, .01f)
    }

    private fun keyHeight(card: CardSpec) = CardLayout(card.width, card.height, card).keys[0].drawn.height

    @Test fun aRowWithoutKeysDisappearsAndTheCardGetsShorter() {
        val card = card(hidden("chill", "gaming", "film", "productivity"))
        assertEquals(listOf(listOf("room:bed", "scene:low"), listOf("room:top", "dim:top"), listOf("timer", "alloff")), card.ids())
        assertEquals(keyHeight(card()), keyHeight(card), .01f)
        assertEquals(339f - KEY_HEIGHT - 9, card.height, .01f)
    }

    @Test fun aMissingRoomLeavesOutItsRows() {
        val oneRoom = card(state.copy(setup = SETUP.copy(second = null)))
        assertEquals(listOf(listOf("room:bed", "scene:low"), listOf("timer", "alloff")), oneRoom.ids())
        assertEquals(keyHeight(card()), keyHeight(oneRoom), .01f)

        val noFirst = card(state.copy(setup = SETUP.copy(first = null)))
        assertEquals("room:top", noFirst.ids()[1][0])
        assertEquals(3, noFirst.rows.size)
    }

    @Test fun aDisconnectedCardOpensPairing() {
        val card = card(connected = false)
        assertEquals(listOf(listOf("connect")), card.ids())
        assertEquals("Connect Bridge", card.key("connect").name)
    }

    @Test fun aConnectedCardWithoutSetupOpensTheApp() {
        val card = card(HueState())
        assertEquals(listOf(listOf("connect")), card.ids())
        assertEquals("Open Hue Widget", card.key("connect").name)
    }

    @Test fun aConnectedCardWithoutRoomsStillControlsAllLights() {
        val card = card(HueState(setup = Setup(null, null, "g-all")))
        assertEquals(listOf(listOf("timer", "alloff")), card.ids())
        assertEquals(keyHeight(card()), keyHeight(card), .01f)
    }

    private val bedRow = listOf("room:bed", "scene:low")
    private val topRow = listOf("room:top", "dim:top")
    private val controlRow = listOf("timer", "alloff")
    private val scenes = listOf("scene:chill", "scene:gaming", "scene:film", "scene:productivity")

    @Test fun aShorterWidgetDropsSceneKeysFirstThenTheControlsThenRooms() {
        assertEquals(listOf(scenes, bedRow, topRow, controlRow), at(226f, 339f).ids())
        assertEquals(listOf(bedRow, topRow, controlRow), at(226f, 338f).ids())
        // Three by two on a phone.
        assertEquals(listOf(bedRow, topRow, controlRow), at(226f, 281f).ids())
        assertEquals(listOf(bedRow, topRow), at(226f, 176f).ids())
    }

    @Test fun oneRowKeepsBothRoomKeys() {
        val card = at(226f, 140f)
        assertEquals(listOf(listOf("room:bed", "room:top")), card.ids())
        val (bed, top) = card.placed(226f, 140f)
        assertEquals(bed.drawn.width, top.drawn.width, .01f)
        // With one room there is nothing to share the row with, so its side key stays.
        val oneRoom = state.copy(setup = SETUP.copy(second = null))
        assertEquals(listOf(bedRow), at(226f, 140f, oneRoom).ids())
    }

    @Test fun aWideShortWidgetPutsRowsSideBySideInsteadOfDroppingThem() {
        // Five cells by two.
        assertEquals(listOf(scenes + bedRow, topRow + controlRow), at(376f, 281f).ids())
        assertEquals(listOf(scenes + bedRow, topRow + controlRow), at(376f, 176f).ids())
        // The whole width of a Pixel 7a.
        assertEquals(listOf(scenes + bedRow, topRow + controlRow), at(355f, 225f).ids())
        // Five by one: the rooms, each with its side key.
        assertEquals(listOf(bedRow + topRow), at(376f, 140f).ids())
        // Wide and tall enough for one column: no need.
        assertEquals(listOf(scenes, bedRow, topRow, controlRow), at(376f, 339f).ids())
    }

    @Test fun groupsSideBySideShareTheWidthEquallyHoweverManyKeysTheyHave() {
        val card = at(376f, 176f, hidden("gaming", "film", "low"))
        val keys = card.placed(376f, 176f).associateBy { it.key.id }
        val half = (376f - 22 - 5) / 2
        assertEquals((half - 5) / 2, keys.getValue("scene:chill").drawn.width, .01f)
        assertEquals(half, keys.getValue("room:bed").drawn.width, .01f)
        assertEquals(keys.getValue("room:bed").drawn.left, keys.getValue("timer").drawn.left, .01f)
    }

    @Test fun aNarrowWidgetDropsTheSideKeysAndWrapsTheScenes() {
        val tall = at(150f, 421f)
        assertEquals(
            listOf(scenes.take(2), scenes.drop(2), listOf("room:bed"), listOf("room:top"), controlRow),
            tall.ids(),
        )
        assertEquals(146f, tall.width, .01f)
        assertEquals(listOf(scenes.take(2), listOf("room:bed"), listOf("room:top"), controlRow), at(150f, 339f).ids())
        assertEquals(listOf(listOf("room:bed"), listOf("room:top")), at(150f, 176f).ids())
        assertEquals(listOf(listOf("room:bed", "room:top")), at(150f, 140f).ids())
    }

    @Test fun keysKeepTheSharedHeightAtRealLauncherSizes() {
        for ((width, height) in listOf(150f to 140f, 150f to 421f, 226f to 140f, 226f to 281f, 301f to 421f, 355f to 225f, 376f to 281f, 376f to 140f)) {
            val card = at(width, height)
            assertEquals("$width x $height", 1f, CardLayout(width, height, card).scale)
            for (placed in card.placed(width, height)) {
                assertEquals("$width x $height ${placed.key.id}", KEY_HEIGHT, placed.drawn.height, .01f)
                assertTrue("$width x $height ${placed.key.id} ${placed.zone.width}", placed.zone.width >= 39f)
            }
        }
    }

    @Test fun onlyTheShownKeysCanBeTappedAndNoneOverlap() {
        for (width in 100..800 step 11) for (height in 60..600 step 11) {
            val card = at(width.toFloat(), height.toFloat())
            val placed = card.placed(width.toFloat(), height.toFloat())
            assertEquals(card.rows.flatten().map { it.id }, placed.map { it.key.id })
            assertTrue("$width x $height", "room:bed" in placed.map { it.key.id })
            for ((i, a) in placed.withIndex()) for (b in placed.drop(i + 1)) {
                val overlap = minOf(a.zone.right, b.zone.right) - maxOf(a.zone.left, b.zone.left) > .01f &&
                    minOf(a.zone.bottom, b.zone.bottom) - maxOf(a.zone.top, b.zone.top) > .01f
                assertTrue("$width x $height ${a.key.id} over ${b.key.id}", !overlap)
            }
        }
    }
}
