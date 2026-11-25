package de.swovo.opendesk.core.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentPolicyTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private val text = "hello".toByteArray()

    @Test fun executablesByExtensionAreRefused() {
        for (n in listOf("a.exe", "A.EXE", "run.sh", "x.APK", "evil.jar", "a.b.js", "x.ps1", "setup.msi", "m.dmg", "x.appimage", "payload.bin", "x.hta", "t.scr", "q.command"))
            assertTrue(n, AttachmentPolicy.isExecutable(text, n))
        for (n in listOf("report.pdf", "photo.jpg", "notes.txt", "archive.zip", "noext", "a.exe.txt", "x.docx")) assertFalse(n, AttachmentPolicy.isExecutable(text, n))
    }

    @Test fun executablesByMagicAreRefusedEvenWithADocumentName() {
        val heads = mapOf(
            "pe" to "MZ\u0090\u0000".toByteArray(), "elf" to b(0x7f, 0x45, 0x4c, 0x46), "script" to "#!/bin/sh\n".toByteArray(), "dex" to "dex\n035\u0000".toByteArray(),
            "macho" to b(0xcf, 0xfa, 0xed, 0xfe), "universal" to b(0xca, 0xfe, 0xba, 0xbe), "wasm" to b(0x00, 0x61, 0x73, 0x6d), "lnk" to b(0x4c, 0, 0, 0),
        )
        for ((kind, head) in heads) assertTrue(kind, AttachmentPolicy.isExecutable(head, "invoice.pdf"))
    }

    @Test fun oleDocumentWithDocExtensionIsAllowed() {
        val ole = b(0xd0, 0xcf, 0x11, 0xe0)
        assertFalse(AttachmentPolicy.isExecutable(ole, "letter.doc")); assertFalse(AttachmentPolicy.isExecutable(ole, "sheet.XLS"))
        assertTrue("an OLE container named like anything else may be an installer", AttachmentPolicy.isExecutable(ole, "setup.dat"))
        assertTrue(AttachmentPolicy.isExecutable(ole, "noname"))
    }

    @Test fun cleanFilenameTable() {
        val table = mapOf(
            "../../etc/passwd" to "passwd", "..\\..\\win\\x.txt" to "x.txt", "a\u0000b.txt" to "ab.txt", "‮gpj.exe" to "gpj.exe", "" to "file", "." to "file", "..." to "file",
            "  spaced name.pdf  " to "spaced name.pdf", ".hidden" to "hidden", "dir/" to "dir", "a:b*c?d\"e<f>g|h.txt" to "abcdefgh.txt", "tab\tname.txt" to "tabname.txt",
            "emoji 😀.png" to "emoji 😀.png", "ümlaut.pdf" to "ümlaut.pdf", "file." to "file", "/" to "file",
        )
        for ((raw, want) in table) assertEquals(raw, want, AttachmentPolicy.cleanFilename(raw))
        val long = AttachmentPolicy.cleanFilename("x".repeat(300) + ".pdf")
        assertEquals(200, long.codePointCount(0, long.length))
        val emoji = AttachmentPolicy.cleanFilename("😀".repeat(300))
        assertEquals(200, emoji.codePointCount(0, emoji.length))
    }

    @Test fun activeTypesBecomeTextOrBinary() {
        assertEquals(AttachmentPolicy.Safe.Text, AttachmentPolicy.safeType("text/html; charset=utf-8", text, "a.html"))
        assertEquals(AttachmentPolicy.Safe.Text, AttachmentPolicy.safeType("text/xml", text, "a.xml"))
        assertEquals(AttachmentPolicy.Safe.Binary, AttachmentPolicy.safeType("image/svg+xml", "<svg onload=x>".toByteArray(), "a.svg"))
        assertEquals(AttachmentPolicy.Safe.Binary, AttachmentPolicy.safeType("application/javascript", text, "a.js"))
        assertEquals(AttachmentPolicy.Safe.Binary, AttachmentPolicy.safeType("application/xhtml+xml", text, "a.xhtml"))
        assertEquals("text/plain", AttachmentPolicy.shareType(AttachmentPolicy.Safe.Text))
        assertEquals("application/octet-stream", AttachmentPolicy.shareType(AttachmentPolicy.Safe.Binary))
    }

    @Test fun rasterImageIsTheOnlyInlinePreview() {
        assertEquals(AttachmentPolicy.Safe.Raster("image/png"), AttachmentPolicy.safeType("application/octet-stream", b(0x89, 0x50, 0x4e, 0x47, 0x0d), "x.bin2"))
        assertEquals(AttachmentPolicy.Safe.Raster("image/jpeg"), AttachmentPolicy.safeType("text/html", b(0xff, 0xd8, 0xff, 0xe0), "x.html"))
        assertEquals(AttachmentPolicy.Safe.Raster("image/gif"), AttachmentPolicy.safeType("", "GIF89a".toByteArray(), "x"))
        assertEquals(AttachmentPolicy.Safe.Raster("image/webp"), AttachmentPolicy.safeType("", "RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1), "x"))
        assertEquals("a type claim alone never makes an image", AttachmentPolicy.Safe.Binary, AttachmentPolicy.safeType("image/png", text, "x.png"))
        assertEquals(AttachmentPolicy.Safe.Pdf, AttachmentPolicy.safeType("application/octet-stream", "%PDF-1.7".toByteArray(), "x"))
    }

    @Test fun uploadsAreJudgedBeforeTheNetwork() {
        assertEquals(AttachmentPolicy.Upload.Ok("a.pdf"), AttachmentPolicy.checkUpload("a.pdf", 100, "%PDF".toByteArray(), 0, 0))
        assertEquals(AttachmentPolicy.Upload.TooLarge, AttachmentPolicy.checkUpload("a.pdf", AttachmentPolicy.MAX_BYTES + 1, text, 0, 0))
        assertEquals(AttachmentPolicy.Upload.TooLarge, AttachmentPolicy.checkUpload("a.pdf", 10, text, 1, AttachmentPolicy.MAX_TOTAL))
        assertEquals(AttachmentPolicy.Upload.TooMany, AttachmentPolicy.checkUpload("a.pdf", 10, text, AttachmentPolicy.MAX_FILES, 0))
        assertEquals(AttachmentPolicy.Upload.Executable, AttachmentPolicy.checkUpload("a.exe", 10, text, 0, 0))
        assertEquals(AttachmentPolicy.Upload.Executable, AttachmentPolicy.checkUpload("a.pdf", 10, "MZ..".toByteArray(), 0, 0))
        assertEquals(AttachmentPolicy.Upload.Ok("x.txt"), AttachmentPolicy.checkUpload("../x.txt", AttachmentPolicy.MAX_BYTES, text, 19, 0))
    }
}
