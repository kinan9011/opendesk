package de.swovo.opendesk.core.files

/**
 * What the app does with a file a customer or a teammate sent, and with a file it sends: the
 * client's twin of the server's `hd.IsExecutable`, `hd.CleanFilename` and `hd.DetectType`
 * (internal/helpdesk/hd/attachments.go). Programs are never written, active document types are
 * only ever plain text or opaque bytes, and a file is shared or saved, never opened by an app
 * chosen from what the file says it is.
 */
object AttachmentPolicy {
    const val MAX_BYTES = 25L shl 20
    const val MAX_FILES = 20
    const val MAX_TOTAL = 25L shl 20
    const val HEAD_BYTES = 512

    private val executableExt = setOf(
        ".exe", ".dll", ".com", ".bat", ".cmd", ".msi", ".msp", ".scr", ".pif", ".cpl", ".hta", ".jar", ".js", ".jse",
        ".vbs", ".vbe", ".wsf", ".wsh", ".ps1", ".psm1", ".sh", ".bash", ".zsh", ".csh", ".ksh", ".app", ".apk", ".deb", ".rpm",
        ".lnk", ".reg", ".scf", ".gadget", ".msc", ".dmg", ".pkg", ".elf", ".bin", ".run", ".command", ".appimage", ".sys", ".drv", ".ocx",
    )
    private val oleDocuments = setOf(".doc", ".xls", ".ppt", ".msg", ".vsd", ".pub")
    private val activeTypes = setOf("text/html", "image/svg+xml", "application/xhtml+xml", "text/xml", "application/xml", "text/javascript", "application/javascript")

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private val magic: List<ByteArray> = listOf(
        "MZ".toByteArray(), bytes(0x7f, 'E'.code, 'L'.code, 'F'.code),
        bytes(0xfe, 0xed, 0xfa, 0xce), bytes(0xfe, 0xed, 0xfa, 0xcf), bytes(0xce, 0xfa, 0xed, 0xfe), bytes(0xcf, 0xfa, 0xed, 0xfe),
        bytes(0xca, 0xfe, 0xba, 0xbe), "#!".toByteArray(), bytes(0x00, 0x61, 0x73, 0x6d), "dex\n".toByteArray(), bytes(0x4c, 0x00, 0x00, 0x00),
    )
    private val ole = bytes(0xd0, 0xcf, 0x11, 0xe0)

    private fun ext(name: String): String = name.substringAfterLast('/').substringAfterLast('\\').let { n -> if ('.' in n) "." + n.substringAfterLast('.') else "" }.lowercase()

    /** Whether the first bytes or the name say the file is a program. */
    fun isExecutable(head: ByteArray, filename: String): Boolean {
        if (ext(filename) in executableExt) return true
        if (magic.any { head.startsWith(it) }) return true
        // The legacy office container is also what installers use: only a document name lets it through.
        return head.startsWith(ole) && ext(filename) !in oleDocuments
    }

    private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    /** The base name without control, format or path characters, at most 200 characters; `file` when nothing is left. */
    fun cleanFilename(name: String): String {
        val base = name.replace('\\', '/').trimEnd('/').substringAfterLast('/')
        val kept = StringBuilder()
        base.codePoints().forEach { cp ->
            val type = Character.getType(cp)
            val drop = Character.isISOControl(cp) || type == Character.FORMAT.toInt() || (cp < 128 && cp.toChar() in "/\\:*?\"<>|")
            if (!drop) kept.appendCodePoint(cp)
        }
        val trimmed = kept.toString().trim().trim('.').trim()
        if (trimmed.isEmpty()) return "file"
        val points = trimmed.codePointCount(0, trimmed.length)
        return if (points <= 200) trimmed else trimmed.substring(0, trimmed.offsetByCodePoints(0, 200))
    }

    sealed interface Safe {
        /** A raster image whose bytes say so: the only thing shown in the app. */
        data class Raster(val mime: String) : Safe
        data object Pdf : Safe
        data object Text : Safe
        data object Binary : Safe
    }

    /** What a file is treated as: decided from its bytes first, its declared type second, never from its name alone. */
    fun safeType(declared: String, head: ByteArray, filename: String): Safe {
        raster(head)?.let { return Safe.Raster(it) }
        if (head.startsWith("%PDF-".toByteArray())) return Safe.Pdf
        val base = declared.substringBefore(';').trim().lowercase()
        if (base in activeTypes) return if (base.startsWith("text/")) Safe.Text else Safe.Binary
        return if (base.startsWith("text/") && !isExecutable(head, filename)) Safe.Text else Safe.Binary
    }

    private fun raster(h: ByteArray): String? = when {
        h.startsWith(bytes(0x89, 'P'.code, 'N'.code, 'G'.code)) -> "image/png"
        h.startsWith(bytes(0xff, 0xd8, 0xff)) -> "image/jpeg"
        h.startsWith("GIF8".toByteArray()) -> "image/gif"
        h.size >= 12 && h.startsWith("RIFF".toByteArray()) && String(h, 8, 4, Charsets.ISO_8859_1) == "WEBP" -> "image/webp"
        h.startsWith("BM".toByteArray()) && h.size > 14 -> "image/bmp"
        h.size >= 12 && String(h, 4, 8, Charsets.ISO_8859_1) in setOf("ftypavif", "ftypavis") -> "image/avif"
        else -> null
    }

    /** The type a share or a save carries: ours, so an activity is never picked by what the sender claimed. */
    fun shareType(safe: Safe): String = when (safe) {
        is Safe.Raster -> safe.mime
        Safe.Pdf -> "application/pdf"
        Safe.Text -> "text/plain"
        Safe.Binary -> "application/octet-stream"
    }

    sealed interface Upload {
        data class Ok(val name: String) : Upload
        data object TooLarge : Upload
        data object Executable : Upload
        data object TooMany : Upload
    }

    /** Whether a file may go up, judged before any byte leaves the phone. */
    fun checkUpload(name: String, size: Long, head: ByteArray, alreadyAttached: Int, totalSoFar: Long): Upload = when {
        alreadyAttached >= MAX_FILES -> Upload.TooMany
        size > MAX_BYTES || totalSoFar + size > MAX_TOTAL -> Upload.TooLarge
        isExecutable(head, name) -> Upload.Executable
        else -> Upload.Ok(cleanFilename(name))
    }
}
