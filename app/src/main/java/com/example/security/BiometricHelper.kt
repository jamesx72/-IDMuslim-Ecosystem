package com.example.security

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.nfc.ProfileApduService
import com.example.utils.HapticHelper
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume

enum class BiometricAvailability {
    READY,
    NONE_ENROLLED,
    UNAVAILABLE
}

/**
 * Single canonical biometric authentication helper for IDMuslim.
 * Supports fingerprint, face recognition (Class 2/3), or device credential (PIN/pattern/password)
 * and fails closed whenever hardware/credentials are unavailable or authentication is canceled/failed.
 */
object BiometricHelper {

    // Supports Class 3 fingerprint, Class 3/Class 2 face recognition, and device credential fallback.
    private const val ALLOWED_AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

    private const val DEFAULT_TIMEOUT_MILLIS = 5 * 60 * 1000L

    fun resolveAutoLockTimeoutMillis(timeoutLabel: String): Long? = when (timeoutLabel.trim()) {
        "Immédiat", "Immediate" -> 0L
        "1 min" -> 60_000L
        "5 min" -> 5 * 60_000L
        "15 min" -> 15 * 60_000L
        "Jamais", "Never" -> null
        else -> DEFAULT_TIMEOUT_MILLIS
    }

    fun shouldLockSession(
        isLockEnabled: Boolean,
        isAuthenticated: Boolean,
        lastActiveMillis: Long,
        nowMillis: Long,
        timeoutLabel: String,
        returningFromBackground: Boolean = false
    ): Boolean {
        if (!isLockEnabled || !isAuthenticated) return false
        val timeoutMs = resolveAutoLockTimeoutMillis(timeoutLabel) ?: return false
        if (timeoutMs == 0L) return returningFromBackground
        return (nowMillis - lastActiveMillis) >= timeoutMs
    }

    fun getBiometricStatus(context: Context): BiometricAvailability {
        val biometricManager = BiometricManager.from(context)
        return when (biometricManager.canAuthenticate(ALLOWED_AUTHENTICATORS)) {
            BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.READY
            BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> BiometricAvailability.NONE_ENROLLED
            else -> BiometricAvailability.UNAVAILABLE
        }
    }

    fun hasFingerprintHardware(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)

    fun hasFaceHardware(context: Context): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_FACE)

    fun getSupportedMethodsLabel(context: Context, isFrench: Boolean): String {
        val hasFp = hasFingerprintHardware(context)
        val hasFace = hasFaceHardware(context)
        return when {
            hasFp && hasFace -> if (isFrench) "Empreinte digitale, visage ou code" else "Fingerprint, Face or passcode"
            hasFp -> if (isFrench) "Empreinte digitale ou code appareil" else "Fingerprint or device passcode"
            hasFace -> if (isFrench) "Reconnaissance faciale ou code" else "Face recognition or passcode"
            else -> if (isFrench) "Biométrie ou code de l'appareil" else "Biometrics or device passcode"
        }
    }

    fun canAuthenticate(context: Context): Boolean {
        return getBiometricStatus(context) == BiometricAvailability.READY
    }

    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        if (!canAuthenticate(activity)) {
            HapticHelper.performAuthError(activity)
            onError("Aucune authentification sécurisée (empreinte, visage ou code appareil) disponible.")
            return
        }

        val executor: Executor = ContextCompat.getMainExecutor(activity)
        val biometricPrompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    HapticHelper.performAuthError(activity)
                    onError(errString.toString())
                }

                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    ProfileApduService.markFreshAuthenticationNow()
                    HapticHelper.performAuthSuccess(activity)
                    onSuccess()
                }

                override fun onAuthenticationFailed() {
                    super.onAuthenticationFailed()
                    // Keep prompt open for retry; do not prematurely terminate authentication flow
                    HapticHelper.performAuthError(activity)
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(ALLOWED_AUTHENTICATORS)
            .build()

        runCatching {
            biometricPrompt.authenticate(promptInfo)
        }.onFailure { err ->
            HapticHelper.performAuthError(activity)
            onError(err.localizedMessage ?: "Erreur lors du lancement de la biométrie.")
        }
    }

    suspend fun authenticate(
        context: Context,
        title: String = "Accès Sécurisé IDMuslim",
        subtitle: String = "Confirmez avec votre empreinte, visage ou code appareil"
    ): Boolean = suspendCancellableCoroutine { continuation ->
        val activity = context.findFragmentActivity()
        if (activity == null || !canAuthenticate(context)) {
            HapticHelper.performAuthError(context)
            if (continuation.isActive) continuation.resume(false)
            return@suspendCancellableCoroutine
        }

        authenticate(
            activity = activity,
            title = title,
            subtitle = subtitle,
            onSuccess = {
                if (continuation.isActive) continuation.resume(true)
            },
            onError = {
                if (continuation.isActive) continuation.resume(false)
            }
        )
    }

    private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
        is FragmentActivity -> this
        is ContextWrapper -> baseContext.findFragmentActivity()
        else -> null
    }
}
