package com.example.utils

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/**
 * Debug-only Firebase App Check installer.
 * Uses the Debug provider so local/emulator builds can obtain valid App Check tokens
 * once the logged debug token is registered in the Firebase Console.
 */
object AppCheckInstaller {
    private const val TAG = "AppCheckInstaller"

    fun install(context: Context) {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) return
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                DebugAppCheckProviderFactory.getInstance()
            )
            Log.d(TAG, "Installed DebugAppCheckProviderFactory for debug build.")
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to install debug App Check provider: ${e.javaClass.simpleName}")
        }
    }
}
