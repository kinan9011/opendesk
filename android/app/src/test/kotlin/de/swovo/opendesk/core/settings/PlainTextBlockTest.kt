package de.swovo.opendesk.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** W5d A0: text the server sent that has lines (an instruction, an answer, a check's reason) shown as text: newlines kept, everything `clean` drops dropped, bounded, linear. */
class PlainTextBlockTest {
    @Test fun keepsNewlinesAndDropsControlsAndBidiOverrides() {
        assertEquals("a\nb\n\nc", PlainText.block("a\r\nb\n\n\n\nc"))
        assertEquals("abc d", PlainText.block("a‮b​c\u0007d"))
        assertEquals("x\ny", PlainText.block("  x  \n  y  "))
        assertEquals("a b", PlainText.block("a\tb"))
        assertEquals("", PlainText.block(null))
        assertEquals("<script>alert(1)</script>", PlainText.block("<script>alert(1)</script>"))
        assertEquals("a\nb", PlainText.block("a\rb"))
    }

    @Test fun isBoundedAndLinear() {
        val out = PlainText.block("x".repeat(10_000), 100)
        assertEquals(101, out.length)
        assertTrue(out.endsWith("…"))
        val start = System.nanoTime()
        assertEquals("", PlainText.block("\n".repeat(5_000_000)))
        assertTrue(PlainText.block("‮".repeat(5_000_000) + "tail").length <= PlainText.BLOCK_MAX + 1)
        assertTrue(PlainText.block("a\n".repeat(2_000_000)).length <= PlainText.BLOCK_MAX + 1)
        assertTrue("a million hostile characters are looked at only up to a bound", System.nanoTime() - start < 2_000_000_000L)
    }

    @Test fun theArabicLetterMarkAndTheDeprecatedFormatCharactersAreNeverShown() {
        val hidden = listOf('\u061C') + ('\u206A'..'\u206F').toList() + ('\u200B'..'\u200F').filter { it != '\u200D' } + ('\u202A'..'\u202E').toList() + ('\u2066'..'\u2069').toList() + listOf('\u2060', '\uFEFF', '\u00AD')
        for (c in hidden) {
            assertEquals("clean drops U+%04X".format(c.code), "ab", PlainText.clean("a${c}b"))
            assertEquals("block drops U+%04X".format(c.code), "ab", PlainText.block("a${c}b"))
        }
    }

    @Test fun aCutNeverLeavesHalfOfAPair() {
        val face = "\uD83D\uDE00"
        for (max in 2..6) {
            for (shown in listOf(PlainText.clean("a".repeat(max - 1) + face + "tail", max), PlainText.block("a".repeat(max - 1) + face + "tail", max))) {
                assertTrue("no lone high surrogate at the end of '$shown'", shown.none { it.isHighSurrogate() } || shown.indexOfFirst { it.isHighSurrogate() }.let { shown.getOrNull(it + 1)?.isLowSurrogate() == true })
                assertTrue(shown.trimEnd('…').lastOrNull()?.isHighSurrogate() != true)
            }
        }
        assertEquals("a$face", PlainText.clean("a${face}bcd", 3).trimEnd('…'))
    }

    /** Every Unicode format character (Cf) is dropped from what is shown, but a zero-width joiner, which Go's `plainText` allows (`unicode.In(r, unicode.Cf) && r != '\u200d'`) and which joins an emoji sequence. */
    @Test fun everyFormatCharacterIsDroppedThroughCleanAndBlockExceptTheJoiner() {
        val cf = listOf('\u180E'.code) + (0x2061..0x2064) + (0xFFF9..0xFFFB) + (0xE0020..0xE007F) + (0x0600..0x0605) + listOf(0x06DD, 0x070F, 0x08E2, 0x110BD, 0x1D173, 0x1D17A, 0xE0001)
        for (cp in cf) {
            assertEquals("Character.getType of U+%04X is FORMAT".format(cp), Character.FORMAT.toInt(), Character.getType(cp))
            val text = "a" + String(Character.toChars(cp)) + "b"
            assertEquals("clean drops U+%04X".format(cp), "ab", PlainText.clean(text))
            assertEquals("block drops U+%04X".format(cp), "ab", PlainText.block(text))
        }
    }

    @Test fun theJoinerStaysSoAnEmojiSequenceIsWholeAndTheNonJoinerGoes() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(family, PlainText.clean(family))
        assertEquals(family, PlainText.block(family))
        assertEquals("ab", PlainText.clean("a\u200Cb"))
    }

    @Test fun aTagCharacterCutNeverLeavesHalfOfAPair() {
        val tag = String(Character.toChars(0xE0041))
        for (max in 2..5) assertTrue(PlainText.clean("a".repeat(max - 1) + "\uD83D\uDE00" + tag + "tail", max).trimEnd('…').lastOrNull()?.isHighSurrogate() != true)
        assertEquals("ab", PlainText.clean("a" + tag.repeat(40) + "b"))
    }
}
