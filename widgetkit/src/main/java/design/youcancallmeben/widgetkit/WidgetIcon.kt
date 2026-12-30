package design.youcancallmeben.widgetkit

// Keep the stored emoji as the editor's choice. Only substitute art on the widget.
fun widgetIcon(emoji: String): KeyArt {
    val symbol = emoji.replace("\uFE0F", "").replace(skinTone, "")
    return outlines[if (symbol in otherUps) "⬆" else symbol] ?: KeyArt.Emoji(emoji)
}

private val otherUps = setOf("🔼", "⏫", "🔝", "☝")
private val skinTone = Regex("[🏻-🏿]")
private fun outline(data: String) = KeyArt.Icon(listOf(IconPath(data, 2f)), 12f, 12f, 24f)

private val kitchen = outline("M4 3V9Q4 12 8 12Q12 12 12 9V3M8 3V21M19 21V3Q15 6 15 13H19")
private val outlines = mapOf(
    "🛏" to outline("M2 19V5M2 16H22V19M2 12H22V16M11 12V8H19Q22 8 22 12M6 9h1"),
    "🌙" to outline("M20 15A9 9 0 0 1 9 3A9 9 0 1 0 20 15Z"),
    "⬆" to outline("M12 21V3M4 11L12 3L20 11"),
    "🛋" to outline("M5 11V8Q5 5 8 5H16Q19 5 19 8V11M6 14H18V12A2 2 0 0 1 22 12V18H2V12A2 2 0 0 1 6 12ZM5 18V20M19 18V20"),
    "🎮" to outline("M8 16L5 19Q1 21 2 15L4 8Q5 5 8 6H16Q19 5 20 8L22 15Q23 21 19 19L16 16ZM6 11H10M8 9V13M15 12H15.2M18 10H18.2"),
    "🎬" to outline("M3 10H21V20H3ZM3 10L2 6L20 2L21 6ZM8 5L11 8M14 4L17 7"),
    "💻" to outline("M4 16V5H20V16M2 17H22L20 20H4Z"),
    "🚪" to outline("M3 21H21M6 21V3H18V21M14 12H14.5"),
    "🚽" to outline("M3 3H8V11H3ZM3 11H21Q20 17 14 17L15 21H6L7 17Q4 16 3 11"),
    "🧑‍🍳" to kitchen, "👨‍🍳" to kitchen, "👩‍🍳" to kitchen,
)
