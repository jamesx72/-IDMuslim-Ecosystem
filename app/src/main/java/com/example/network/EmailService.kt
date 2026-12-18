package com.example.network

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Transactional email dispatcher routed strictly through Firebase Cloud Functions
 * (`sendTransactionalEmail` in `functions/index.js`).
 *
 * Security policy:
 * - Zero SendGrid API keys exist in the Android client APK or `BuildConfig`.
 * - No recipient emails or sensitive payloads are printed to logcat.
 */
object EmailService {
    private const val TAG = "EmailService"
    private const val CLOUD_CALL_TIMEOUT_MS = 10_000L

    @Suppress("UNUSED_PARAMETER")
    fun initialize(sessionManager: SessionManager) {
        // No client-side SendGrid Retrofit client or API key is initialized on device.
    }

    suspend fun sendConfirmationEmail(userEmail: String, eventTitle: String) {
        dispatchTemplate(
            templateType = "EVENT_CONFIRMATION",
            toEmail = userEmail,
            extra = mapOf("eventTitle" to eventTitle)
        )
    }

    suspend fun sendIdentityVerifiedEmail(userEmail: String, fullName: String) {
        dispatchTemplate(
            templateType = "IDENTITY_VERIFIED",
            toEmail = userEmail,
            extra = mapOf("fullName" to fullName)
        )
    }

    suspend fun sendVerificationEmail(userEmail: String, code: String) {
        dispatchTemplate(
            templateType = "VERIFICATION_CODE",
            toEmail = userEmail,
            extra = mapOf("code" to code)
        )
    }

    suspend fun sendWaitlistJoinedEmail(userEmail: String, eventTitle: String) {
        dispatchTemplate(
            templateType = "WAITLIST_JOINED",
            toEmail = userEmail,
            extra = mapOf("eventTitle" to eventTitle)
        )
    }

    suspend fun sendWaitlistPromotedEmail(userEmail: String, eventTitle: String) {
        dispatchTemplate(
            templateType = "WAITLIST_PROMOTED",
            toEmail = userEmail,
            extra = mapOf("eventTitle" to eventTitle)
        )
    }

    private suspend fun dispatchTemplate(
        templateType: String,
        toEmail: String,
        extra: Map<String, String>
    ) = withContext(Dispatchers.IO) {
        val cleanEmail = toEmail.trim()
        if (cleanEmail.isEmpty() || !cleanEmail.contains("@")) {
            return@withContext
        }
        if (!isFirebaseSignedIn()) {
            Log.w(TAG, "Email dispatch skipped ($templateType): user not authenticated.")
            return@withContext
        }

        val payload = hashMapOf<String, Any>(
            "templateType" to templateType,
            "toEmail" to cleanEmail
        ).apply {
            putAll(extra)
        }

        try {
            withTimeoutOrNull(CLOUD_CALL_TIMEOUT_MS) {
                FirebaseFunctions.getInstance()
                    .getHttpsCallable("sendTransactionalEmail")
                    .call(payload)
                    .awaitTask()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Cloud Function sendTransactionalEmail ($templateType) skipped (${e.javaClass.simpleName}).")
        }
    }

    private fun isFirebaseSignedIn(): Boolean = try {
        FirebaseAuth.getInstance().currentUser != null
    } catch (_: Throwable) {
        false
    }

    private suspend fun <T> Task<T>.awaitTask(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result ->
            if (cont.isActive) cont.resume(result)
        }
        addOnFailureListener { exc ->
            if (cont.isActive) cont.resumeWithException(exc)
        }
        addOnCanceledListener {
            if (cont.isActive) cont.cancel()
        }
    }
}
