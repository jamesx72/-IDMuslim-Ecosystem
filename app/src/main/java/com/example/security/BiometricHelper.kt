package com.example.security

import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.nfc.ProfileApduService
import com.example.utils.HapticHelper
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Single canonical biometric authentication helper for IDMuslim.
 * Uses BIOMETRIC_STRONG or DEVICE_CREDENTIAL and fails closed whenever
 * hardware/credentials are unavailable or authentication is canceled/failed.
 */
object BiometricHelper {

    private const val ALLOWED_AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    fun canAuthenticate(context: Context): Boolean {
        val biometricManager = BiometricManager.from(context)
        return biometricManager.canAuthenticate(ALLOWED_AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS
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
            onError("Aucune authentification forte (biométrie ou code appareil) disponible.")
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

        biometricPrompt.authenticate(promptInfo)
    }

    suspend fun authenticate(
        context: Context,
        title: String = "Accès Sécurisé IDMuslim",
        subtitle: String = "Veuillez confirmer votre identité pour continuer"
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
