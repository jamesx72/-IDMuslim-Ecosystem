package com.example.utils

import android.content.Context

@Deprecated(
    message = "Utilisez com.example.security.BiometricHelper comme source unique.",
    replaceWith = ReplaceWith("com.example.security.BiometricHelper")
)
object BiometricHelper {
    suspend fun authenticate(context: Context): Boolean {
        return com.example.security.BiometricHelper.authenticate(
            context = context,
            title = "Accès Digital ID",
            subtitle = "Authentifiez-vous pour accéder à votre identité sécurisée"
        )
    }
}
