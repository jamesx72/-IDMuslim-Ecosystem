package com.example.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.example.data.DocumentEntity
import com.example.data.PrivateIdentity
import com.example.data.UserProfileEntity
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CryptoManager {

    companion object {
        private const val TAG = "CryptoManager"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val KEY_ALIAS = "IDMuslimMasterRoomKey"
        private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_LENGTH = 128
        const val ENCRYPTED_PREFIX = "ENC::"

        @Volatile
        private var INSTANCE: CryptoManager? = null

        fun getInstance(): CryptoManager {
            return INSTANCE ?: synchronized(this) {
                val instance = CryptoManager()
                INSTANCE = instance
                instance
            }
        }

        internal fun isHostJvmTestRuntime(): Boolean {
            return try {
                val fingerprint = android.os.Build.FINGERPRINT ?: ""
                fingerprint.equals("robolectric", ignoreCase = true) ||
                    System.getProperty("java.runtime.name")?.contains("OpenJDK", ignoreCase = true) == true &&
                    android.os.Build.MODEL.isNullOrBlank()
            } catch (_: Throwable) {
                true
            }
        }
    }

    @Volatile
    private var keyStore: KeyStore? = null
    @Volatile
    private var cachedSecretKey: SecretKey? = null
    @Volatile
    private var keyStoreInitAttempted: Boolean = false
    private var testFallbackKey: SecretKey? = null

    @Synchronized
    private fun ensureKeyStore(): KeyStore? {
        if (keyStoreInitAttempted) return keyStore
        keyStoreInitAttempted = true
        try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER)
            ks.load(null)
            keyStore = ks
        } catch (e: Throwable) {
            if (isHostJvmTestRuntime()) {
                Log.w(TAG, "AndroidKeyStore unavailable in JVM test runtime (${e.javaClass.simpleName}); using ephemeral test AES-256 key.")
                testFallbackKey = generateEphemeralAesKey()
            } else {
                Log.e(TAG, "AndroidKeyStore initialization failed on device: ${e.javaClass.simpleName}")
                keyStore = null
            }
        }
        return keyStore
    }

    private fun generateEphemeralAesKey(): SecretKey? {
        return try {
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES)
            kg.init(256)
            kg.generateKey()
        } catch (_: Throwable) {
            null
        }
    }

    private fun invalidateCachedKey() {
        cachedSecretKey = null
    }

    @Synchronized
    private fun getSecretKey(): SecretKey? {
        cachedSecretKey?.let { return it }

        val ks = ensureKeyStore()
        if (ks != null) {
            try {
                if (!ks.containsAlias(KEY_ALIAS)) {
                    val keyGenerator = KeyGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_AES,
                        KEYSTORE_PROVIDER
                    )
                    val keyGenParameterSpec = KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setRandomizedEncryptionRequired(true)
                        .setKeySize(256)
                        .build()

                    keyGenerator.init(keyGenParameterSpec)
                    keyGenerator.generateKey()
                }

                val entry = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
                if (entry != null) {
                    cachedSecretKey = entry.secretKey
                    return entry.secretKey
                }
            } catch (e: Throwable) {
                Log.e(TAG, "Failed retrieving key from AndroidKeyStore (${e.javaClass.simpleName}).")
                if (!isHostJvmTestRuntime()) {
                    return null
                }
            }
        }

        if (isHostJvmTestRuntime()) {
            if (testFallbackKey == null) {
                testFallbackKey = generateEphemeralAesKey()
            }
            cachedSecretKey = testFallbackKey
            return testFallbackKey
        }
        return null
    }

    /**
     * Encrypts plaintext with AES-256-GCM using a unique randomized 12-byte IV.
     * Fails closed by returning null if encryption cannot be completed (never returns plaintext).
     */
    fun encrypt(plainText: String?): String? {
        if (plainText.isNullOrEmpty()) return plainText
        if (plainText.startsWith(ENCRYPTED_PREFIX)) return plainText

        return try {
            val key = getSecretKey() ?: return null
            val cipher = Cipher.getInstance(AES_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv ?: ByteArray(GCM_IV_LENGTH).also { SecureRandom().nextBytes(it) }
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)

            val base64 = Base64.encodeToString(combined, Base64.NO_WRAP)
            "$ENCRYPTED_PREFIX$base64"
        } catch (e: Throwable) {
            if (e is java.security.InvalidKeyException || e is java.security.KeyStoreException) {
                invalidateCachedKey()
            }
            Log.e(TAG, "Encryption failed: ${e.javaClass.simpleName}")
            null
        }
    }

    fun encryptOrThrow(plainText: String): String {
        val result = encrypt(plainText)
        if (result == null || !result.startsWith(ENCRYPTED_PREFIX)) {
            throw SecurityException("AES-256-GCM encryption failed; refusing to persist plaintext data.")
        }
        return result
    }

    /**
     * Decrypts AES-256-GCM ciphertext prefixed with `ENC::`.
     * Fails closed by returning null if decryption/authentication fails (never strips prefix blindly).
     */
    fun decrypt(cipherText: String?): String? {
        if (cipherText.isNullOrEmpty()) return cipherText
        if (!cipherText.startsWith(ENCRYPTED_PREFIX)) return cipherText

        return try {
            val key = getSecretKey() ?: return null
            val rawBase64 = cipherText.removePrefix(ENCRYPTED_PREFIX)
            val combined = Base64.decode(rawBase64, Base64.NO_WRAP)

            if (combined.size <= GCM_IV_LENGTH + 16) return null

            val iv = ByteArray(GCM_IV_LENGTH)
            val cipherBytes = ByteArray(combined.size - GCM_IV_LENGTH)

            System.arraycopy(combined, 0, iv, 0, GCM_IV_LENGTH)
            System.arraycopy(combined, GCM_IV_LENGTH, cipherBytes, 0, cipherBytes.size)

            val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
            val cipher = Cipher.getInstance(AES_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, spec)

            val decryptedBytes = cipher.doFinal(cipherBytes)
            String(decryptedBytes, Charsets.UTF_8)
        } catch (e: Throwable) {
            if (e is java.security.InvalidKeyException || e is java.security.KeyStoreException) {
                invalidateCachedKey()
            }
            Log.e(TAG, "Decryption failed: ${e.javaClass.simpleName}")
            null
        }
    }
}

private fun encryptFieldOrThrow(value: String, cryptoManager: CryptoManager): String {
    if (value.isEmpty()) return value
    return cryptoManager.encrypt(value)
        ?: throw SecurityException("Failed to encrypt sensitive identity field.")
}

private fun encryptOptionalField(value: String?, cryptoManager: CryptoManager): String? {
    if (value.isNullOrEmpty()) return value
    return cryptoManager.encrypt(value)
        ?: throw SecurityException("Failed to encrypt sensitive identity field.")
}

fun UserProfileEntity.encrypted(cryptoManager: CryptoManager = CryptoManager.getInstance()): UserProfileEntity {
    return this.copy(
        fullName = encryptFieldOrThrow(fullName, cryptoManager),
        dob = encryptFieldOrThrow(dob, cryptoManager),
        residency = encryptFieldOrThrow(residency, cryptoManager),
        passportNumber = encryptFieldOrThrow(passportNumber, cryptoManager),
        licenseNumber = encryptFieldOrThrow(licenseNumber, cryptoManager),
        docType = encryptFieldOrThrow(docType, cryptoManager),
        docNumber = encryptFieldOrThrow(docNumber, cryptoManager),
        issuingCountry = encryptFieldOrThrow(issuingCountry, cryptoManager)
    )
}

fun UserProfileEntity.decrypted(cryptoManager: CryptoManager = CryptoManager.getInstance()): UserProfileEntity {
    return this.copy(
        fullName = cryptoManager.decrypt(fullName) ?: "",
        dob = cryptoManager.decrypt(dob) ?: "",
        residency = cryptoManager.decrypt(residency) ?: "",
        passportNumber = cryptoManager.decrypt(passportNumber) ?: "",
        licenseNumber = cryptoManager.decrypt(licenseNumber) ?: "",
        docType = cryptoManager.decrypt(docType) ?: "",
        docNumber = cryptoManager.decrypt(docNumber) ?: "",
        issuingCountry = cryptoManager.decrypt(issuingCountry) ?: ""
    )
}

fun DocumentEntity.encrypted(cryptoManager: CryptoManager = CryptoManager.getInstance()): DocumentEntity {
    return this.copy(
        name = encryptFieldOrThrow(name, cryptoManager),
        url = encryptFieldOrThrow(url, cryptoManager),
        docType = encryptFieldOrThrow(docType, cryptoManager)
    )
}

fun DocumentEntity.decrypted(cryptoManager: CryptoManager = CryptoManager.getInstance()): DocumentEntity {
    return this.copy(
        name = cryptoManager.decrypt(name) ?: "",
        url = cryptoManager.decrypt(url) ?: "",
        docType = cryptoManager.decrypt(docType) ?: ""
    )
}

fun PrivateIdentity.encrypted(cryptoManager: CryptoManager = CryptoManager.getInstance()): PrivateIdentity {
    return this.copy(
        dob = encryptFieldOrThrow(dob, cryptoManager),
        residency = encryptFieldOrThrow(residency, cryptoManager),
        passportNumber = encryptFieldOrThrow(passportNumber, cryptoManager),
        licenseNumber = encryptFieldOrThrow(licenseNumber, cryptoManager),
        docType = encryptFieldOrThrow(docType, cryptoManager),
        docNumber = encryptFieldOrThrow(docNumber, cryptoManager),
        issuingCountry = encryptFieldOrThrow(issuingCountry, cryptoManager)
    )
}

fun PrivateIdentity.decrypted(cryptoManager: CryptoManager = CryptoManager.getInstance()): PrivateIdentity {
    return this.copy(
        dob = cryptoManager.decrypt(dob) ?: "",
        residency = cryptoManager.decrypt(residency) ?: "",
        passportNumber = cryptoManager.decrypt(passportNumber) ?: "",
        licenseNumber = cryptoManager.decrypt(licenseNumber) ?: "",
        docType = cryptoManager.decrypt(docType) ?: "",
        docNumber = cryptoManager.decrypt(docNumber) ?: "",
        issuingCountry = cryptoManager.decrypt(issuingCountry) ?: ""
    )
}
