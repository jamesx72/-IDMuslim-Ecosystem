package com.example.security

import android.content.Context
import android.util.Base64
import java.security.SecureRandom

object DatabaseKeyManager {
    private const val PREFS_NAME = "secure_db_prefs"
    private const val KEY_DB_PASSPHRASE = "db_key"

    @Synchronized
    fun getPassphrase(context: Context): ByteArray {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val encryptedKey = prefs.getString(KEY_DB_PASSPHRASE, null)
        val crypto = CryptoManager.getInstance()

        if (!encryptedKey.isNullOrBlank()) {
            val decryptedStr = crypto.decrypt(encryptedKey)
                ?: throw SecurityException("Unable to decrypt existing SQLCipher database key from AndroidKeyStore.")
            val decoded = try {
                Base64.decode(decryptedStr, Base64.NO_WRAP)
            } catch (e: IllegalArgumentException) {
                throw SecurityException("Stored SQLCipher database key is corrupted.", e)
            }
            if (decoded.size != 32) {
                throw SecurityException("Stored SQLCipher database key has invalid length.")
            }
            return decoded
        }

        // Generate new 256-bit cryptographically secure key and refuse plaintext storage
        val newKey = ByteArray(32)
        SecureRandom().nextBytes(newKey)

        val newKeyBase64 = Base64.encodeToString(newKey, Base64.NO_WRAP)
        val encryptedNewKey = crypto.encryptOrThrow(newKeyBase64)

        val saved = prefs.edit().putString(KEY_DB_PASSPHRASE, encryptedNewKey).commit()
        if (!saved) {
            newKey.fill(0)
            throw SecurityException("Failed to persist wrapped SQLCipher database key.")
        }

        return newKey
    }
}
