package de.swovo.opendesk.core.support

/** The attributes of one start tag, read in one pass: `name`, `name=value`, `name="value"` or `name='value'` separated by whitespace; anything else is not accepted (null). Values are as written (entities not decoded). */
object HtmlAttributes {
    fun parse(raw: String): Map<String, String>? {
        val result = linkedMapOf<String, String>()
        var i = 0
        val n = raw.length
        while (true) {
            while (i < n && raw[i].isWhitespace()) i++
            if (i >= n) return result
            val start = i
            if (!(raw[i].isLetter() || raw[i] == '_' || raw[i] == ':')) return null
            while (i < n && (raw[i].isLetterOrDigit() || raw[i] == '-' || raw[i] == '_' || raw[i] == ':' || raw[i] == '.')) i++
            val key = raw.substring(start, i).lowercase()
            var j = i
            while (j < n && raw[j].isWhitespace()) j++
            var value = ""
            if (j < n && raw[j] == '=') {
                j++
                while (j < n && raw[j].isWhitespace()) j++
                if (j >= n) return null
                when (raw[j]) {
                    '"', '\'' -> {
                        val quote = raw[j]
                        val end = raw.indexOf(quote, j + 1)
                        if (end < 0) return null
                        value = raw.substring(j + 1, end)
                        j = end + 1
                    }
                    else -> {
                        val s = j
                        while (j < n && !raw[j].isWhitespace() && raw[j] !in "\"'=<>`") j++
                        if (j == s) return null
                        value = raw.substring(s, j)
                    }
                }
                i = j
            }
            result[key] = value
        }
    }
}
