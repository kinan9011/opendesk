package de.swovo.opendesk.core.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.KeyGenerator

class AesGcmBoxTest {
    private fun key() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val box = key().let { k -> AesGcmBox { k } }
    private val aad = "rt.account".toByteArray()

    @Test fun roundTrip() {
        val sealed = box.seal("refresh-token".toByteArray(), aad)
        assertEquals("refresh-token", box.open(sealed, aad)!!.toString(Charsets.UTF_8))
    }

    @Test fun plaintextIsNotInTheSealedBytes() {
        val sealed = box.seal("refresh-token-value".toByteArray(), aad)
        assertFalse(sealed.toString(Charsets.ISO_8859_1).contains("refresh-token"))
    }

    @Test fun eachSealHasAFreshIv() {
        val a = box.seal("same".toByteArray(), aad)
        val b = box.seal("same".toByteArray(), aad)
        assertNotEquals(a.copyOfRange(0, 12).toList(), b.copyOfRange(0, 12).toList())
        assertNotEquals(a.toList(), b.toList())
    }

    @Test fun aadMismatchFails() {
        val sealed = box.seal("x".toByteArray(), aad)
        assertNull("a value cannot move to another record", box.open(sealed, "rt.other".toByteArray()))
    }

    @Test fun tamperFails() {
        val sealed = box.seal("x-secret".toByteArray(), aad)
        for (index in listOf(0, 12, sealed.size - 1)) {
            val copy = sealed.copyOf().also { it[index] = (it[index].toInt() xor 1).toByte() }
            assertNull("byte $index", box.open(copy, aad))
        }
    }

    @Test fun anotherKeyFailsAndTruncationFails() {
        val sealed = box.seal("x".toByteArray(), aad)
        val other = key().let { k -> AesGcmBox { k } }
        assertNull(other.open(sealed, aad))
        assertNull(box.open(ByteArray(5), aad))
        assertNull(box.open(sealed.copyOf(20), aad))
    }

    @Test fun emptyAndLargeValues() {
        assertArrayEquals(ByteArray(0), box.open(box.seal(ByteArray(0), aad), aad))
        val big = ByteArray(100_000) { it.toByte() }
        assertArrayEquals(big, box.open(box.seal(big, aad), aad))
    }
}
