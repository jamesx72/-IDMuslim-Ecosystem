package com.example.security

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * Hardware-backed key manager for the SQLCipher Digital Wallet database.
 * Generates a 256-bit (64-hex-char) passphrase and wraps it at rest using
 * AndroidKeyStore AES-256-GCM via [CryptoManager].
 *
 * Vault PINs use salted PBKDF2-HMAC-SHA256 (120,000 iterations) with lockout protection.
 */
object WalletVaultKeyManager {
    private const val PREFS_NAME = "idmuslim_sqlcipher_wallet_prefs"
    private const val KEY_WRAPPED_PASSPHRASE = "wrapped_sqlcipher_passphrase_v1"
    private const val KEY_ROTATED_AT = "sqlcipher_key_rotated_at"
    private const val KEY_VAULT_PIN_HASH = "wallet_pin_pbkdf2_v2"
    private const val KEY_VAULT_PIN_SALT = "wallet_pin_salt"
    private const val KEY_VAULT_PIN_FAILED_COUNT = "wallet_pin_failed_count"
    private const val KEY_VAULT_PIN_LOCKOUT_UNTIL = "wallet_pin_lockout_until"
    private const val PIN_PBKDF2_ITERATIONS = 120_000
    private const val PIN_KEY_LENGTH_BITS = 256
    private const val MAX_FAILED_ATTEMPTS = 5
    private const val LOCKOUT_DURATION_MS = 60_000L

    private val HEX_64_REGEX = Regex("^[0-9a-f]{64}$")

    @Synchronized
    fun getPassphraseHex(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val crypto = CryptoManager.getInstance()
        val storedEncrypted = prefs.getString(KEY_WRAPPED_PASSPHRASE, null)

        if (!storedEncrypted.isNullOrBlank()) {
            val decrypted = crypto.decrypt(storedEncrypted)
                ?: throw SecurityException("Unable to decrypt existing wallet SQLCipher passphrase.")
            if (!HEX_64_REGEX.matches(decrypted)) {
                throw SecurityException("Stored wallet SQLCipher passphrase format is invalid.")
            }
            return decrypted
        }

        val freshHex = generateRandom256BitHex()
        val wrapped = crypto.encryptOrThrow(freshHex)
        val now = System.currentTimeMillis()
        val saved = prefs.edit()
            .putString(KEY_WRAPPED_PASSPHRASE, wrapped)
            .putLong(KEY_ROTATED_AT, now)
            .commit()
        if (!saved) {
            throw SecurityException("Failed to persist wrapped wallet SQLCipher passphrase.")
        }
        return freshHex
    }

    /**
     * Returns a fresh UTF-8 byte array copy suitable for [net.zetetic.database.sqlcipher.SupportOpenHelperFactory].
     */
    fun getPassphraseBytes(context: Context): ByteArray {
        return getPassphraseHex(context).toByteArray(Charsets.UTF_8)
    }

    /**
     * Persists a validated rotated 256-bit hex passphrase wrapped under AndroidKeyStore.
     */
    @Synchronized
    fun commitRotatedPassphraseHex(context: Context, newHex: String) {
        require(HEX_64_REGEX.matches(newHex)) { "Rotated SQLCipher key must be 64 lowercase hex characters." }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val crypto = CryptoManager.getInstance()
        val wrapped = crypto.encryptOrThrow(newHex)
        val saved = prefs.edit()
            .putString(KEY_WRAPPED_PASSPHRASE, wrapped)
            .putLong(KEY_ROTATED_AT, System.currentTimeMillis())
            .commit()
        if (!saved) {
            throw SecurityException("Failed to commit rotated wallet SQLCipher passphrase.")
        }
    }

    fun generateRandom256BitHex(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return try {
            bytes.joinToString("") { "%02x".format(it) }
        } finally {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun getKeyFingerprintSha256(context: Context): String {
        val bytes = getPassphraseHex(context).toByteArray(Charsets.UTF_8)
        return try {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            digest.take(12).joinToString(":") { "%02X".format(it) }
        } finally {
            Arrays.fill(bytes, 0.toByte())
        }
    }

    fun getKeyLastRotatedAt(context: Context): Long {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ts = prefs.getLong(KEY_ROTATED_AT, 0L)
        return if (ts > 0L) ts else System.currentTimeMillis()
    }

    fun hasCustomVaultPin(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_VAULT_PIN_HASH, null).isNullOrBlank()
    }

    fun setCustomVaultPin(context: Context, pin: String) {
        require(pin.length >= 4) { "Le code PIN du coffre-fort doit contenir au moins 4 caractères." }
        val saltBytes = ByteArray(16)
        SecureRandom().nextBytes(saltBytes)
        val saltB64 = Base64.encodeToString(saltBytes, Base64.NO_WRAP)
        val hashB64 = derivePinPbkdf2(pin, saltBytes)
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_VAULT_PIN_SALT, saltB64)
            .putString(KEY_VAULT_PIN_HASH, hashB64)
            .putInt(KEY_VAULT_PIN_FAILED_COUNT, 0)
            .putLong(KEY_VAULT_PIN_LOCKOUT_UNTIL, 0L)
            .commit()
    }

    fun verifyCustomVaultPin(context: Context, pin: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lockoutUntil = prefs.getLong(KEY_VAULT_PIN_LOCKOUT_UNTIL, 0L)
        if (lockoutUntil > now) {
            return false
        }

        val saltB64 = prefs.getString(KEY_VAULT_PIN_SALT, null) ?: return false
        val expectedHashB64 = prefs.getString(KEY_VAULT_PIN_HASH, null) ?: return false
        val saltBytes = try {
            Base64.decode(saltB64, Base64.NO_WRAP)
        } catch (_: Exception) {
            return false
        }
        val actualHashB64 = derivePinPbkdf2(pin, saltBytes)
        val matches = MessageDigest.isEqual(
            expectedHashB64.toByteArray(Charsets.UTF_8),
            actualHashB64.toByteArray(Charsets.UTF_8)
        )

        if (matches) {
            prefs.edit()
                .putInt(KEY_VAULT_PIN_FAILED_COUNT, 0)
                .putLong(KEY_VAULT_PIN_LOCKOUT_UNTIL, 0L)
                .apply()
        } else {
            val fails = prefs.getInt(KEY_VAULT_PIN_FAILED_COUNT, 0) + 1
            val editor = prefs.edit().putInt(KEY_VAULT_PIN_FAILED_COUNT, fails)
            if (fails >= MAX_FAILED_ATTEMPTS) {
                editor.putLong(KEY_VAULT_PIN_LOCKOUT_UNTIL, now + LOCKOUT_DURATION_MS)
            }
            editor.apply()
        }
        return matches
    }

    private fun derivePinPbkdf2(pin: String, salt: ByteArray): String {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, PIN_PBKDF2_ITERATIONS, PIN_KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val derived = factory.generateSecret(spec).encoded
            try {
                Base64.encodeToString(derived, Base64.NO_WRAP)
            } finally {
                Arrays.fill(derived, 0.toByte())
            }
        } finally {
            spec.clearPassword()
            Arrays.fill(chars, '\u0000')
        }
    }
}
