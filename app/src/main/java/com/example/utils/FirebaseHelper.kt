package com.example.utils

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions

object FirebaseHelper {
    fun initialize(context: Context) {
        if (FirebaseApp.getApps(context).isNotEmpty()) {
            Log.d("FirebaseHelper", "FirebaseApp already initialized.")
            return
        }

        val apiKey = BuildConfig.FIREBASE_API_KEY.trim()
        val appId = BuildConfig.FIREBASE_APP_ID.trim()
        val projectId = BuildConfig.FIREBASE_PROJECT_ID.trim()

        if (apiKey.isBlank() || apiKey.contains("YOUR_FIREBASE", ignoreCase = true) ||
            appId.isBlank() || appId.contains("YOUR_FIREBASE", ignoreCase = true) ||
            projectId.isBlank() || projectId.contains("YOUR_FIREBASE", ignoreCase = true)
        ) {
            Log.w("FirebaseHelper", "Firebase configuration missing in Secrets/.env; skipping initialization (no dummy key embedded).")
            return
        }

        try {
            val options = FirebaseOptions.Builder()
                .setApiKey(apiKey)
                .setApplicationId(appId)
                .setProjectId(projectId)
                .setStorageBucket("$projectId.firebasestorage.app")
                .build()
            FirebaseApp.initializeApp(context, options)
            Log.d("FirebaseHelper", "FirebaseApp initialized successfully.")
        } catch (e: Exception) {
            Log.e("FirebaseHelper", "Error initializing Firebase: ${e.javaClass.simpleName}")
        }
    }
}
