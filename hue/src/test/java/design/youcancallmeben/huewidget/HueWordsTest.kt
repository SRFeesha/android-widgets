package design.youcancallmeben.huewidget

import android.app.Application
import design.youcancallmeben.widgetkit.CardLayout
import design.youcancallmeben.widgetkit.KeyArtwork
import design.youcancallmeben.widgetkit.KeyLine
import design.youcancallmeben.widgetkit.WidgetAppearance
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId

/** What is written on the keys, at every size a widget can be, at default text scale. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HueWordsTest {
    private val artwork = KeyArtwork(RuntimeEnvironment.getApplication(), WidgetAppearance(1f, 420))
    private val now = LocalDateTime.of(2026, 12, 25, 17, 55).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val idle = HueState(setup = testSetup, roomsOn = mapOf("top" to true))

    private fun HueState.event(id: String, kind: KeyKind, text: String) = copy(keys = keys + (id to KeyEvent(kind, text, now)))

    private val widths = (100..420) + listOf(500, 600, 800)
    private val heights = listOf(100, 140, 176, 225, 281, 339, 421)

    /** Calls [check] with what each key of [state] called [id] says, at every size that shows it. */
    private fun everywhere(state: HueState, id: String, check: (where: String, width: Int, lines: List<KeyLine>) -> Unit) {
        for (width in widths) for (height in heights) {
            val card = hueCard(state, connected = true, now, width.toFloat(), height.toFloat())
            for (placed in CardLayout(width.toFloat(), height.toFloat(), card).keys.filter { it.key.id == id }) {
                check("$width x $height $id", width, artwork.lettering(card, placed.key, placed.drawn.width).lines)
            }
        }
    }

    /** Every character is drawn, and no word is broken in two. */
    private fun KeyLine.inFull(): Boolean = with(text) {
        (0 until lineCount).all { getEllipsisCount(it) == 0 } && getLineEnd(lineCount - 1) >= text.length &&
            (0 until lineCount - 1).all { text[getLineEnd(it) - 1] == ' ' }
    }

    /** As drawn: one that was cut ends in "…". */
    private fun List<KeyLine>.words() = map { it.text.text.toString().trimEnd('\uFEFF') }

    private fun startsAs(drawn: String, name: String) = drawn == name || drawn.endsWith("…") && name.startsWith(drawn.dropLast(1)) && drawn.length > 4

    /** Below this even a small name may have to end in "…". */
    private val everyNameFits = 130

    /** "Greenhouse" is a few dp wider than that leaves room for. */
    private val longNameFits = 133

    @Test fun aRoomKeyAlwaysShowsItsNameAndWhatItIs() {
        val states = listOf(
            "Off" to idle,
            "Sending" to idle.event("room:bed", KeyKind.SENDING, ""),
            "Check lights" to idle.event("room:bed", KeyKind.FAILED, "Check lights"),
        )
        for ((label, state) in states) everywhere(state, "room:bed") { where, width, lines ->
            assertTrue("$where $label: ${lines.words()}", lines.size == 2 && startsAs(lines.words()[0], "Bedroom"))
            assertTrue("$where $label cut", width < everyNameFits || lines.words() == listOf("Bedroom", label) && lines.all { it.inFull() })
        }
        val long = idle.copy(setup = renameRoom(testSetup, "top", "Greenhouse", "⬆️"))
        everywhere(long, "room:top") { where, width, lines ->
            assertTrue("$where: ${lines.words()}", lines.size == 2 && startsAs(lines.words()[0], "Greenhouse") && lines.words()[1] == "On")
            assertTrue("$where cut", width < longNameFits || lines.words()[0] == "Greenhouse" && lines.all { it.inFull() })
        }
    }

    @Test fun theScheduledTimeIsAlwaysReadInFull() {
        val running = idle.copy(offAtMillis = now + 5 * 60_000)
        for (state in listOf(running, running.event("timer", KeyKind.DONE, "Off at 18:00"))) {
            everywhere(state, "timer") { where, _, lines ->
                assertTrue("$where: ${lines.words()}", lines.words() == listOf("Off at 18:00"))
                assertTrue("$where cut", lines.single().inFull())
            }
        }
    }
}
