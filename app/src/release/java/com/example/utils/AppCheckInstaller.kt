package com.example.utils

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

/**
 * Release Firebase App Check installer.
 * Enforces hardware/OS attestation exclusively via Google Play Integrity API.
 */
object AppCheckInstaller {
    private const val TAG = "AppCheckInstaller"

    fun install(context: Context) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) return
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                PlayIntegrityAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "Installed PlayIntegrityAppCheckProviderFactory for release build.")
        } catch (e: Throwable) {
            Log.e(TAG, "Unable to install Play Integrity App Check provider: ${e.javaClass.simpleName}")
        }
    }
}
