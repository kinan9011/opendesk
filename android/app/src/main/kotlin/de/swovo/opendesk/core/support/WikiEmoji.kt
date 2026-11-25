package de.swovo.opendesk.core.support

/**
 * A page icon is exactly one emoji as Unicode spells them (contracts/wiki.md "Icons"): a pictographic character with an optional variation
 * selector and skin tone, several joined by ZWJ, a flag (two regional indicators, or a black flag with tag characters), or a keycap.
 * Anything else (letters, bidi controls, zero-width characters other than the joiner, combining marks, two emoji) is not an icon.
 * One pass over the code points, bounded by [MAX_UNITS].
 */
object WikiEmoji {
    const val MAX_UNITS = 32

    /** An icon that may be drawn or sent; the empty string (no icon) is [okOrEmpty]. */
    fun valid(text: String?): Boolean {
        if (text == null || text.isEmpty() || text.length > MAX_UNITS) return false
        val cps = text.codePoints().toArray()
        return keycap(cps) || flag(cps) || tagFlag(cps) || sequence(cps)
    }

    fun okOrEmpty(text: String?): Boolean = text.isNullOrEmpty() || valid(text)

    private fun regional(cp: Int) = cp in 0x1F1E6..0x1F1FF
    private fun tone(cp: Int) = cp in 0x1F3FB..0x1F3FF

    private fun keycap(cps: IntArray): Boolean {
        if (cps.size !in 2..3) return false
        val base = cps[0]
        if (!(base in '0'.code..'9'.code || base == '#'.code || base == '*'.code)) return false
        return cps.last() == 0x20E3 && (cps.size == 2 || cps[1] == 0xFE0F)
    }

    private fun flag(cps: IntArray) = cps.size == 2 && regional(cps[0]) && regional(cps[1])

    private fun tagFlag(cps: IntArray): Boolean {
        if (cps.size < 3 || cps[0] != 0x1F3F4 || cps.last() != 0xE007F) return false
        return (1 until cps.size).all { cps[it] in 0xE0020..0xE007F }
    }

    private fun pictographic(cp: Int): Boolean = when {
        regional(cp) || tone(cp) -> false
        cp == 0xA9 || cp == 0xAE || cp == 0x203C || cp == 0x2049 || cp == 0x2122 || cp == 0x2139 -> true
        cp in 0x2194..0x21AA || cp in 0x231A..0x23FF || cp == 0x24C2 || cp in 0x25AA..0x25FE -> true
        cp in 0x2600..0x27BF || cp == 0x2934 || cp == 0x2935 || cp in 0x2B05..0x2B55 -> true
        cp == 0x3030 || cp == 0x303D || cp == 0x3297 || cp == 0x3299 -> true
        cp in 0x1F000..0x1FAFF -> true
        else -> false
    }

    /** `element (ZWJ element)*` with an element = pictographic, optional VS16, optional skin tone. */
    private fun sequence(cps: IntArray): Boolean {
        var i = 0
        while (true) {
            if (i >= cps.size || !pictographic(cps[i])) return false
            i++
            if (i < cps.size && cps[i] == 0xFE0F) i++
            if (i < cps.size && tone(cps[i])) i++
            if (i == cps.size) return true
            if (cps[i] != 0x200D) return false
            i++
        }
    }
}
