package design.youcancallmeben.robowidget

import design.youcancallmeben.robowidget.core.Labels
import design.youcancallmeben.robowidget.core.RoutineEntry
import org.junit.Assert.*
import org.junit.Test
import design.youcancallmeben.widgetkit.Area
import design.youcancallmeben.widgetkit.KEY_HEIGHT

class WidgetGridTest {
    private fun names(grid: WidgetGrid) = grid.keys.map { it.action }
    private val controls = listOf(KeyAction.Roborock, KeyAction.PlayPause, KeyAction.Dock)
    private fun routines(count: Int) = List(count) { KeyAction.Routine(it) }

    @Test fun theRealWidthPicksTheLayout() {
        assertEquals(CardSize.NARROW, WidgetGrid(199f, 281f, 4, false).size)
        assertEquals(CardSize.DEFAULT, WidgetGrid(200f, 281f, 4, false).size)
        assertEquals(CardSize.DEFAULT, WidgetGrid(226f, 281f, 4, false).size)
        assertEquals(CardSize.WIDE, WidgetGrid(301f, 421f, 4, false).size)
    }

    private val rows = { width: Float, height: Float -> WidgetGrid(width, height, 4, false).rows }

    @Test fun theHeightPicksHowManyRows() {
        val full = listOf(routines(4), controls)
        // Real launcher sizes: three by two, three by one, four by three, five by two.
        assertEquals(full, rows(226f, 281f))
        assertEquals(listOf(controls), rows(226f, 140f))
        assertEquals(full, rows(301f, 421f))
        assertEquals(full, rows(376f, 281f))
        assertEquals(listOf(controls), rows(301f, 140f))
        assertEquals(full, rows(226f, 176f))
        assertEquals(listOf(controls), rows(226f, 175f))
    }

    @Test fun aNarrowWidgetKeepsPlayPauseAndDockAtEveryHeight() {
        val two = listOf(listOf(KeyAction.PlayPause), listOf(KeyAction.Roborock, KeyAction.Dock))
        assertEquals(two, rows(150f, 281f))
        val one = WidgetGrid(150f, 140f, 4, false)
        assertEquals(listOf(listOf(KeyAction.PlayPause, KeyAction.Dock)), one.rows)
        // Side by side, the two are equally wide: each stays easy to hit.
        val (play, dock) = one.keys.map { it.drawn.width }
        assertEquals(play, dock, .01f)
        for (key in one.keys) assertTrue("$key", key.zone.width >= 47 && key.zone.height >= 47)
    }

    @Test fun keysKeepTheSameHeightWhateverTheWidgetSize() {
        for ((width, height) in listOf(150f to 140f, 150f to 281f, 226f to 140f, 226f to 281f, 301f to 421f, 376f to 281f, 500f to 140f)) {
            val grid = WidgetGrid(width, height, 4, false)
            assertEquals("$width x $height", 1f, grid.scale)
            for (key in grid.keys) assertEquals("$width x $height $key", KEY_HEIGHT, key.drawn.height, .01f)
        }
    }

    @Test fun theCardTakesTheWidthItNeedsAndIsCentred() {
        // Wider keys, never shrunk ones.
        val phone = WidgetGrid(301f, 421f, 4, false)
        assertEquals(301f, phone.card.width, .01f)
        assertEquals(176f, phone.card.height, .01f)
        assertEquals((421f - 176f) / 2, phone.card.top, .01f)
        val roomy = WidgetGrid(250f, 281f, 4, false)
        assertEquals(Area(12f, 52.5f, 238f, 228.5f), roomy.card)
        val huge = WidgetGrid(500f, 281f, 4, false)
        assertEquals(356f, huge.card.width, .01f)
    }

    @Test fun onlyAWideWidgetNamesItsKeys() {
        val faces = mapOf<KeyAction, KeyFace>(KeyAction.Dock to KeyFace("Dock"))
        fun name(width: Float) = WidgetGrid(width, 281f, 4, false).spec(faces).rows.flatten().single { it.id == "dock" }.name
        assertEquals("", name(226f))
        assertEquals("Dock", name(301f))
    }

    @Test fun eachZoneBelongsToItsOwnKeyAtEverySize() {
        for (width in 100..500 step 7) for (height in 60..460 step 7) for (count in 0..6) for (openApp in listOf(false, true)) {
            val grid = WidgetGrid(width.toFloat(), height.toFloat(), count, openApp)
            val two = height >= 176
            val expected = when {
                grid.size == CardSize.NARROW ->
                    if (two) listOf(KeyAction.PlayPause, KeyAction.Roborock, KeyAction.Dock)
                    else listOf(KeyAction.PlayPause, KeyAction.Dock)
                !two -> controls
                openApp -> listOf(KeyAction.OpenApp) + controls
                else -> routines(count.coerceAtMost(4)) + controls
            }
            assertEquals("$grid", expected, names(grid))
            for ((i, key) in grid.keys.withIndex()) {
                // The zone contains exactly the middle of its own drawn key.
                for ((j, other) in grid.keys.withIndex()) {
                    val x = grid.card.left + (other.drawn.left + other.drawn.right) / 2 * grid.scale
                    val y = grid.card.top + (other.drawn.top + other.drawn.bottom) / 2 * grid.scale
                    val inside = x > key.zone.left && x < key.zone.right && y > key.zone.top && y < key.zone.bottom
                    assertEquals("$grid ${key.action} holds ${other.action}", i == j, inside)
                }
                val zone = key.zone
                assertTrue("$grid $key leaves the card", zone.left >= grid.card.left - .01f && zone.right <= grid.card.right + .01f &&
                    zone.top >= grid.card.top - .01f && zone.bottom <= grid.card.bottom + .01f)
                for (other in grid.keys.drop(i + 1).map { it.zone }) {
                    val overlap = minOf(zone.right, other.right) - maxOf(zone.left, other.left) > .01f &&
                        minOf(zone.bottom, other.bottom) - maxOf(zone.top, other.top) > .01f
                    assertFalse("$grid $key overlaps $other", overlap)
                }
            }
        }
    }

    @Test fun routineTargetsAreAboveTheControls() {
        for (width in listOf(226f, 356f)) {
            val grid = WidgetGrid(width, 281f, 4, false)
            val split = grid.height / 2
            for (key in grid.keys) {
                if (key.action is KeyAction.Routine) assertTrue(key.zone.bottom <= split + .01f)
                else assertTrue(key.zone.top >= split - .01f)
            }
        }
    }

    @Test fun zonesAreLargeEnoughToTapAtThePhonesSizes() {
        for ((width, height) in listOf(150f to 140f, 226f to 281f, 301f to 421f, 376f to 281f)) {
            for (key in WidgetGrid(width, height, 4, false).keys) {
                assertTrue("$width x $height $key", key.zone.width >= 47 && key.zone.height >= 47)
            }
        }
    }

    @Test fun onlyTheFirstFourRoutinesGetAKeyAndFewerShareTheRow() {
        assertEquals(routines(4), names(WidgetGrid(226f, 176f, 7, false)).dropLast(3))
        val three = WidgetGrid(226f, 176f, 3, false).keys.dropLast(3).map { it.drawn }
        assertEquals(11f, three.first().left, .01f)
        assertEquals(215f, three.last().right, .01f)
        assertEquals((204f - 10) / 3, three[1].width, .01f)
    }

    @Test fun theWidgetNameLeavesOutTheRoutinesOwnEmoji() {
        fun shown(label: String) = RoutineEntry("d", "VM 🧑🏻‍🍳", label, "🧑", labelEdited = true)
            .let { Labels.widgetName(it, listOf(it)) }
        assertEquals("Kitchen", shown("Kitchen🧑🏻‍🍳"))
        assertEquals("Kitchen", shown("Kitchen 🧑‍🍳"))
        assertEquals("Kitchen 🍝", shown("Kitchen 🍝"))
        assertEquals("🧑🏻‍🍳", shown("🧑🏻‍🍳"))
    }

    @Test fun namesThatCollideKeepTheirEmojiOnTheWidget() {
        val routines = listOf(
            RoutineEntry("a", "VM 🧑‍🍳", "Kitchen", "🧑‍🍳", labelEdited = false),
            RoutineEntry("b", "VM 👨‍🍳", "Kitchen", "👨‍🍳", labelEdited = false),
        )
        assertEquals(listOf("VM 🧑‍🍳", "VM 👨‍🍳"), routines.map { Labels.widgetName(it, routines) })
    }

    private val saved = listOf("a", "b", "c", "d").map { RoutineEntry(it, "VM $it", "", "🧹") }
    private fun keys(loggedIn: Boolean = true, states: Map<String, WidgetState> = emptyMap(), routines: List<RoutineEntry> = saved) =
        widgetKeys(226f, 176f, routines, states, loggedIn, now = 100_000).zones

    @Test fun eachKeyCarriesItsOwnTarget() {
        assertEquals(
            listOf(
                KeyTap.Send("routine:a"), KeyTap.Send("routine:b"), KeyTap.Send("routine:c"), KeyTap.Send("routine:d"),
                KeyTap.Roborock, KeyTap.Send("playpause"), KeyTap.Send("dock"),
            ),
            keys().values.map { it.tap },
        )
    }

    @Test fun theLoggedOutKeyOpensTheApp() {
        val key = keys(loggedIn = false).getValue(KeyAction.OpenApp)
        assertEquals(KeyTap.OpenApp, key.tap)
        assertEquals("Log in", key.face.name)
        assertEquals("Log in", key.description)
    }

    @Test fun aSendingLeftTooLongReadsAsCheckVacuum() {
        val key = keys(states = mapOf("playpause" to WidgetState.sending(0))).getValue(KeyAction.PlayPause)
        assertEquals("Check vacuum", key.face.status.label)
        assertEquals("Play or pause vacuum, Check vacuum", key.description)
    }

    @Test fun aKeyIsReadOutByItsWholeName() {
        val named = RoutineEntry("a", "VM", "Pets 🐶", "🐶", labelEdited = true, iconEdited = true)
        val key = keys(routines = listOf(named)).getValue(KeyAction.Routine(0))
        assertEquals("Pets", key.face.name)
        assertEquals("Start Pets 🐶", key.description)
    }

    @Test fun editingMarksOnlyWhatChangedAsBensOwn() {
        val stored = RoutineEntry("a", "VM corridor", "Corridor", "🚪", labelEdited = false)
        assertEquals(stored, Labels.edited(stored, "Corridor", "Corridor", "🚪"))
        assertEquals(stored.copy(icon = "🧽", iconEdited = true), Labels.edited(stored, "Corridor", "Corridor", "🧽"))
        assertEquals(stored.copy(label = "Hall", labelEdited = true), Labels.edited(stored, "Corridor", " Hall ", "🚪"))
    }

    @Test fun anEmojiIsOneCharacterAsAPersonSeesIt() {
        for (one in listOf("🚪", "⬆️", "🧑🏻‍🍳", "🇮🇹", "1️⃣")) assertTrue(one, Labels.isSingleEmoji(one))
        for (other in listOf("", "a", "🚪🚽", "🚪 ")) assertFalse(other, Labels.isSingleEmoji(other))
    }
}
