package com.example.utils

import android.content.Context
import androidx.fragment.app.FragmentActivity

@Deprecated(
    message = "Utilisez com.example.security.BiometricHelper comme source unique.",
    replaceWith = ReplaceWith("com.example.security.BiometricHelper")
)
object BiometricUtils {
    fun authenticate(
        activity: FragmentActivity,
        title: String = "Authentification requise",
        subtitle: String = "Veuillez vérifier votre identité pour afficher votre carte d'identité numérique.",
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        com.example.security.BiometricHelper.authenticate(
            activity = activity,
            title = title,
            subtitle = subtitle,
            onSuccess = onSuccess,
            onError = onError
        )
    }

    fun isBiometricAvailable(context: Context): Boolean {
        return com.example.security.BiometricHelper.canAuthenticate(context)
    }
}
