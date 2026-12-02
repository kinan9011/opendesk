package de.swovo.opendesk.core.settings.botlook

/** A colour as the screen draws it: opaque ARGB, or none (an unreadable value is drawn as nothing, never as a wrong colour). */
sealed interface ResolvedFill {
    data class Solid(val argb: Long) : ResolvedFill
    data class Radial(val from: Long, val to: Long) : ResolvedFill
}

object BotColors {
    /** Fully transparent: what a colour that is not `#rgb` or `#rrggbb` is drawn as. */
    const val NONE = 0x00000000L

    /** The opaque ARGB of `#rrggbb` or the scene's own short form `#rgb` (each digit doubled, as SVG reads it), or [NONE]. */
    fun argb(hex: String?): Long {
        if (hex == null || hex.isEmpty() || hex[0] != '#') return NONE
        val digits = hex.substring(1)
        if (digits.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return NONE
        val full = when (digits.length) { 6 -> digits; 3 -> digits.map { "$it$it" }.joinToString(""); else -> return NONE }
        return 0xFF000000L or full.toLong(16)
    }
}

/** What a screen has to be able to do; every colour is already resolved. */
interface BotSurface {
    fun path(part: String, fill: ResolvedFill, alpha: Float)
    fun emoji(text: String)
    fun face(a: Float, e: Float, f: Float, block: () -> Unit)
}

/** Walks a scene for a [BotSurface]: the one place where the scene's colours become the screen's. */
class ResolvingPainter(private val surface: BotSurface) : BotPainter {
    override fun path(part: String, paint: BotPaint, opacity: Float) {
        val fill = when (paint) {
            is BotPaint.Solid -> ResolvedFill.Solid(BotColors.argb(paint.hex))
            is BotPaint.Radial -> ResolvedFill.Radial(BotColors.argb(paint.from), BotColors.argb(paint.to))
        }
        surface.path(part, fill, opacity)
    }
    override fun emoji(text: String) = surface.emoji(text)
    override fun face(a: Float, e: Float, f: Float, block: () -> Unit) = surface.face(a, e, f, block)
}
