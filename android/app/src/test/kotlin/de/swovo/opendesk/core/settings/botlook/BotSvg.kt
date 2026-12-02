package de.swovo.opendesk.core.settings.botlook

/**
 * The scene as the SVG the server and the web draw (`RenderSVG` of render.go, `renderBotSvg` of botlook.ts), byte for byte: it exists in the TEST code only, to prove that the scene the app paints
 * is the scene they draw (`BotLookFixtureTest`). The app never builds or parses SVG.
 */
object BotSvg {
    private const val EMOJI_FONT = "Apple Color Emoji,Segoe UI Emoji,Noto Color Emoji,sans-serif"
    private val escaper = listOf("&" to "&amp;", "<" to "&lt;", ">" to "&gt;", "\"" to "&quot;")

    private fun path(l: SceneLayer) = buildString {
        append("<path d=\"").append(BotParts.all.getValue(l.part)).append('"')
        if (l.fill != null) append(" fill=\"").append(l.fill).append('"')
        if (l.opacity != null) append(" opacity=\"").append(l.opacity).append('"')
        append("/>")
    }

    private fun group(sb: StringBuilder, cls: String, fill: String, layers: List<SceneLayer>) {
        sb.append("<g class=\"").append(cls).append('"')
        if (fill.isNotEmpty()) sb.append(" fill=\"").append(fill).append('"')
        sb.append('>')
        layers.forEach { sb.append(path(it)) }
        sb.append("</g>")
    }

    fun of(look: BotLook): String {
        val s = BotScenes.of(look)
        val sb = StringBuilder(4096)
        sb.append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 64 64\" class=\"odb\">")
        var body = s.color
        if (s.gradient) {
            val id = "odb-g-" + s.color.removePrefix("#") + "-" + s.to.removePrefix("#")
            sb.append("<defs><radialGradient id=\"$id\" gradientUnits=\"userSpaceOnUse\" cx=\"22\" cy=\"16\" r=\"50\"><stop offset=\"0\" stop-color=\"${s.color}\"/><stop offset=\"1\" stop-color=\"${s.to}\"/></radialGradient></defs>")
            body = "url(#$id)"
        }
        s.background?.let { sb.append(path(it)) }
        sb.append("<g class=\"odb-bob\">")
        if (s.transform.isNotEmpty()) sb.append("<g transform=\"").append(s.transform).append("\">")
        sb.append("<path class=\"odb-body\" d=\"").append(BotParts.all.getValue(s.body)).append("\" fill=\"").append(body).append("\"/>")
        val emoji = s.emoji
        if (emoji != null) {
            sb.append("<text x=\"32\" y=\"33.5\" text-anchor=\"middle\" dominant-baseline=\"central\" font-size=\"31\" font-family=\"$EMOJI_FONT\">")
            sb.append(escaper.fold(emoji) { acc, (from, to) -> acc.replace(from, to) })
            sb.append("</text>")
        } else {
            s.features.forEach { sb.append(path(it)) }
            group(sb, "odb-eyes", s.ink, s.eyes)
            if (s.mouth.isNotEmpty()) group(sb, "odb-mouth", s.ink, s.mouth)
            if (s.accessory.isNotEmpty()) group(sb, "odb-acc", "", s.accessory)
        }
        if (s.transform.isNotEmpty()) sb.append("</g>")
        sb.append("</g></svg>")
        return sb.toString()
    }
}
