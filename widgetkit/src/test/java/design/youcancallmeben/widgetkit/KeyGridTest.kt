package design.youcancallmeben.widgetkit

import org.junit.Assert.assertEquals
import org.junit.Test

/** The size both widgets share: docs/spec.md, "Look". */
class KeyGridTest {
    private fun key(id: String) = KeySpec(id, 1, KeyArt.None, "", "", KeyState.IDLE, id)

    @Test fun theHeightSaysHowManyRowsFit() {
        assertEquals(listOf(1, 1, 1, 1, 2, 2, 3, 3, 4, 5), listOf(40f, 94.5f, 140f, 175.9f, 176f, 257f, 257.5f, 281f, 339f, 421f).map(::rowsThatFit))
    }

    @Test fun theWidthPicksTheCardAndNeverWidensPastIt() {
        val widths = listOf(100f, 110f, 130f, 150f, 199f, 200f, 210f, 226f, 299f, 301f, 356f, 500f)
        assertEquals(listOf(116f, 116f, 130f, 146f, 146f, 200f, 210f, 226f, 226f, 301f, 356f, 356f), widths.map(::cardWidth))
    }

    @Test fun aKeyIsTheSameHeightHoweverManyRowsThereAre() {
        for (rows in 1..5) {
            val card = keyCard(226f, List(rows) { listOf(key("k$it")) })
            val layout = CardLayout(226f, 600f, card)
            assertEquals(1f, layout.scale)
            for (placed in layout.keys) assertEquals(KEY_HEIGHT, placed.drawn.height, .01f)
        }
        // Robo's two rows are the card it always had.
        assertEquals(176f, keyCard(226f, listOf(listOf(key("a")), listOf(key("b")))).height, .01f)
    }

    @Test fun aWidgetTooShortForOneRowScalesTheCardDown() {
        val layout = CardLayout(226f, 63f, keyCard(226f, listOf(listOf(key("a")))))
        assertEquals(63f / 94.5f, layout.scale, .001f)
    }
}
