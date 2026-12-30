package design.youcancallmeben.huewidget

private const val ZWJ = 0x200D
private const val VARIATION = 0xFE0F
private val skinTones = 0x1F3FB..0x1F3FF
private val flagLetters = 0x1F1E6..0x1F1FF
private val emojiTags = 0xE0020..0xE007F

/** Splits into characters as a person sees them: an emoji keeps its skin tone and joined parts. */
private fun graphemes(text: String): List<String> {
    val cps = text.codePoints().toArray()
    val result = mutableListOf<String>()
    var start = 0
    while (start < cps.size) {
        var end = start + 1
        if (cps[start] in flagLetters && end < cps.size && cps[end] in flagLetters) end++
        while (end < cps.size) {
            val cp = cps[end]
            val extends = cp == VARIATION || cp in skinTones || cp in emojiTags ||
                Character.getType(cp) == Character.NON_SPACING_MARK.toInt() ||
                Character.getType(cp) == Character.ENCLOSING_MARK.toInt()
            if (extends) end++
            else if (cp == ZWJ && end + 1 < cps.size) end += 2
            else break
        }
        result += String(cps, start, end - start)
        start = end
    }
    return result
}

internal fun lastGrapheme(text: String): String = graphemes(text).lastOrNull().orEmpty()

internal fun isSingleEmoji(value: String): Boolean =
    graphemes(value).singleOrNull()?.codePoints()?.anyMatch {
        it == VARIATION || it == 0x20E3 || it in 0x1F000..0x1FAFF || it in 0x2190..0x21FF ||
            it in 0x2300..0x23FF || it in 0x2600..0x27BF || it in 0x2B00..0x2BFF
    } == true
