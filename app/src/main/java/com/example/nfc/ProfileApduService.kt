package com.example.nfc

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.util.Log
import com.example.network.ApiClient
import com.example.security.BiometricHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ProfileApduService : HostApduService() {

    companion object {
        private const val TAG = "ProfileApduService"
        private const val MAX_PAYLOAD_BYTES = 4096
        private const val DEFAULT_PAYLOAD_TTL_MS = 60_000L

        // AID mapping corresponds to F0010203040506
        private val SELECT_APDU = byteArrayOf(
            0x00.toByte(), 0xA4.toByte(), 0x04.toByte(), 0x00.toByte(),
            0x07.toByte(), 0xF0.toByte(), 0x01.toByte(), 0x02.toByte(),
            0x03.toByte(), 0x04.toByte(), 0x05.toByte(), 0x06.toByte()
        )

        // ISO 7816-4 GET DATA / READ BINARY prefix checks
        private val SW_OK = byteArrayOf(0x90.toByte(), 0x00.toByte())
        private val SW_CONDITIONS_NOT_SATISFIED = byteArrayOf(0x69.toByte(), 0x85.toByte())
        private val SW_SECURITY_STATUS_NOT_SATISFIED = byteArrayOf(0x69.toByte(), 0x82.toByte())
        private val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D.toByte(), 0x00.toByte())
        private val SW_UNKNOWN = byteArrayOf(0x6F.toByte(), 0x00.toByte())

        @Volatile
        private var payloadBacking: String = "{}"

        @Volatile
        private var payloadExpiresAtMs: Long = 0L

        @Volatile
        private var lastAuthVerifiedAtMs: Long = 0L

        /**
         * Holds the ephemeral NFC identity payload. Automatically expires after 60 seconds
         * and rejects oversized payloads. Setting to "{}" immediately wipes the payload.
         */
        var activePayload: String
            get() {
                if (payloadBacking != "{}" && System.currentTimeMillis() > payloadExpiresAtMs) {
                    payloadBacking = "{}"
                    payloadExpiresAtMs = 0L
                }
                return payloadBacking
            }
            set(value) {
                val clean = value.trim()
                if (clean.isEmpty() || clean == "{}") {
                    clearActivePayload()
                } else if (clean.toByteArray(Charsets.UTF_8).size <= MAX_PAYLOAD_BYTES) {
                    payloadBacking = clean
                    payloadExpiresAtMs = System.currentTimeMillis() + DEFAULT_PAYLOAD_TTL_MS
                } else {
                    Log.w(TAG, "Rejected oversized NFC payload.")
                    clearActivePayload()
                }
            }

        fun markFreshAuthenticationNow() {
            lastAuthVerifiedAtMs = System.currentTimeMillis()
        }

        fun clearActivePayload() {
            payloadBacking = "{}"
            payloadExpiresAtMs = 0L
        }

        private fun isAuthFresh(biometricRequired: Boolean): Boolean {
            if (!biometricRequired) return true
            val now = System.currentTimeMillis()
            return lastAuthVerifiedAtMs > 0L && (now - lastAuthVerifiedAtMs) <= DEFAULT_PAYLOAD_TTL_MS
        }
    }

    @Volatile
    private var isAidSelected = false

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        if (commandApdu == null || commandApdu.size < 4) {
            return SW_UNKNOWN
        }

        if (commandApdu.contentEquals(SELECT_APDU)) {
            isAidSelected = true
            Log.d(TAG, "Application selected via NFC")

            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val dao = com.example.data.AppDatabase.getDatabase(this@ProfileApduService).activityLogDao()
                    dao.insertLog(
                        com.example.data.ActivityLogEntity(
                            timestamp = System.currentTimeMillis(),
                            actionType = "NFC_VERIFIED",
                            description = "Digital ID selected via NFC terminal",
                            location = "Borne d'Entrée / Lecteur NFC"
                        )
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed to log NFC event: ${e.javaClass.simpleName}")
                }
            }

            return SW_OK
        }

        // Require AID selection prior to serving any identity data
        if (!isAidSelected) {
            return SW_CONDITIONS_NOT_SATISFIED
        }

        // Only allow ISO 7816-4 READ BINARY (0xB0) or GET DATA (0xCA)
        val ins = commandApdu[1].toInt() and 0xFF
        if (ins != 0xB0 && ins != 0xCA) {
            return SW_INS_NOT_SUPPORTED
        }

        // Enforce fresh authentication when biometric lock is enabled
        val biometricRequired = try {
            ApiClient.getSessionManager().isBiometricLockEnabled() && BiometricHelper.canAuthenticate(this)
        } catch (_: Throwable) {
            false
        }
        if (!isAuthFresh(biometricRequired)) {
            clearActivePayload()
            return SW_SECURITY_STATUS_NOT_SATISFIED
        }

        val current = activePayload
        if (current == "{}") {
            return SW_CONDITIONS_NOT_SATISFIED
        }

        val response = current.toByteArray(Charsets.UTF_8)
        val finalResponse = ByteArray(response.size + 2)
        System.arraycopy(response, 0, finalResponse, 0, response.size)
        finalResponse[response.size] = 0x90.toByte()
        finalResponse[response.size + 1] = 0x00.toByte()
        return finalResponse
    }

    override fun onDeactivated(reason: Int) {
        isAidSelected = false
        clearActivePayload()
        Log.d(TAG, "Deactivated: $reason")
    }
}
