package design.youcancallmeben.widgetkit

import org.junit.Assert.*
import org.junit.Test

class WidgetIconTest {
    @Test fun outlinesUseKeyInkAndKeepCustomChoices() {
        val choices = listOf("🛏️", "🌙", "⬆️", "🛋️", "🎮", "🎬", "💻", "🚪", "🚽", "🧑🏻‍🍳")
        val icons = choices.map { widgetIcon(it) as KeyArt.Icon }
        assertEquals(choices.size, icons.distinct().size)
        assertTrue(icons.all { it.color == null && it.paths.single().stroke == 2f })
        assertEquals(widgetIcon("⬆"), widgetIcon("⬆️"))
        assertEquals(widgetIcon("🧑🏻‍🍳"), widgetIcon("👩🏿‍🍳"))
        assertEquals(KeyArt.Emoji("🐈"), widgetIcon("🐈"))
    }

    @Test fun otherUpEmojiDrawTheSameArrow() {
        val arrow = widgetIcon("⬆️")
        for (up in listOf("🔼", "⏫", "⏫\uFE0F", "🔝", "☝️", "☝🏽")) assertEquals(up, arrow, widgetIcon(up))
    }
}
