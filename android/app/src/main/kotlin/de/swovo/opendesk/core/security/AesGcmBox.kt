package de.swovo.opendesk.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM sealing. A sealed value is `iv (12 bytes) || ciphertext || tag`; the associated data
 * (the record's name) is authenticated, so a sealed value cannot be moved to another record. The
 * key comes from [key]: on a device the Android Keystore's non-exportable key ([keystore]).
 */
class AesGcmBox(private val key: () -> SecretKey) {
    fun seal(plain: ByteArray, aad: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad)
        val body = cipher.doFinal(plain)
        return cipher.iv + body
    }

    /** The plain bytes, or null when the value is malformed, was sealed under another key or name, or was changed. */
    fun open(sealed: ByteArray, aad: ByteArray): ByteArray? {
        if (sealed.size < IV_BYTES + TAG_BYTES) return null
        return try {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BYTES * 8, sealed, 0, IV_BYTES))
            cipher.updateAAD(aad)
            cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

    companion object {
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BYTES = 16
        private const val PROVIDER = "AndroidKeyStore"

        /** A box with a key made in memory and kept nowhere: the demo's, which must never touch the Keystore. */
        fun inMemory(): AesGcmBox {
            val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            return AesGcmBox { key }
        }

        /**
         * The device's box: an AES-256 key generated inside the Keystore (StrongBox where the phone
         * has it), never exportable, usable without a screen unlock so a push can refresh a session.
         */
        fun keystore(alias: String = "od.vault.v1"): AesGcmBox {
            val lock = Any()
            var cached: SecretKey? = null
            return AesGcmBox {
                synchronized(lock) {
                    cached ?: loadOrCreate(alias).also { cached = it }
                }
            }
        }

        private fun loadOrCreate(alias: String): SecretKey {
            val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
            (store.getKey(alias, null) as? SecretKey)?.let { return it }
            return try {
                generate(alias, strongBox = true)
            } catch (_: java.security.ProviderException) {
                // No StrongBox on this phone (StrongBoxUnavailableException, or a provider that reports it otherwise).
                generate(alias, strongBox = false)
            }
        }

        private fun generate(alias: String, strongBox: Boolean): SecretKey {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .setIsStrongBoxBacked(strongBox)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
        }
    }
}
