package com.example.utils

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.R
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore

object FirebaseHelper {
    private const val TAG = "FirebaseHelper"

    private val apiKeyRegex = Regex("^AIza[A-Za-z0-9_-]{31,41}$")
    private val appIdRegex = Regex("^1:\\d+:(android|web|ios):[A-Za-z0-9]+$")
    private val projectIdRegex = Regex("^[a-z][a-z0-9-]{4,29}$")
    private val digitsOnlyRegex = Regex("^\\d+$")

    @Volatile
    private var cachedDatabaseId: String? = null

    @Volatile
    private var appCheckInstalled: Boolean = false

    private fun ensureAppCheckInstalled(context: Context) {
        if (appCheckInstalled) return
        synchronized(this) {
            if (appCheckInstalled) return
            AppCheckInstaller.install(context.applicationContext)
            appCheckInstalled = true
        }
    }

    fun isValidFirebaseApiKey(apiKey: String): Boolean =
        apiKey.isNotBlank() &&
            !apiKey.contains("YOUR_FIREBASE", ignoreCase = true) &&
            apiKeyRegex.matches(apiKey.trim())

    fun isValidFirebaseAppId(appId: String): Boolean =
        appId.isNotBlank() &&
            !appId.contains("YOUR_FIREBASE", ignoreCase = true) &&
            appIdRegex.matches(appId.trim())

    fun isValidFirebaseProjectId(projectId: String): Boolean =
        projectId.isNotBlank() &&
            !projectId.contains("YOUR_FIREBASE", ignoreCase = true) &&
            projectIdRegex.matches(projectId.trim())

    fun resolveResourceOptions(context: Context): FirebaseOptions? {
        return try {
            val opts = FirebaseOptions.fromResource(context.applicationContext) ?: return null
            val key = opts.apiKey.trim()
            val appId = opts.applicationId.trim()
            val projectId = opts.projectId?.trim().orEmpty()
            if (isValidFirebaseApiKey(key) && isValidFirebaseAppId(appId) && isValidFirebaseProjectId(projectId)) {
                opts
            } else {
                null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to read FirebaseOptions from resources: ${e.javaClass.simpleName}")
            null
        }
    }

    fun hasValidResourceConfiguration(context: Context): Boolean = resolveResourceOptions(context) != null

    fun isConfigured(context: Context): Boolean =
        FirebaseApp.getApps(context).isNotEmpty() || hasValidResourceConfiguration(context)

    fun resolveDatabaseId(context: Context? = null): String {
        context?.applicationContext?.let { appCtx ->
            val fromRes = try {
                appCtx.getString(R.string.firestore_database_id).trim()
            } catch (_: Throwable) {
                ""
            }
            if (fromRes.isNotBlank()) {
                cachedDatabaseId = fromRes
                return fromRes
            }
        }
        val cached = cachedDatabaseId?.trim().orEmpty()
        if (cached.isNotBlank()) {
            return cached
        }
        throw IllegalStateException("firestore_database_id resource is missing or FirebaseHelper was not initialized with a Context.")
    }

    fun getFirestore(context: Context? = null): FirebaseFirestore {
        val dbId = resolveDatabaseId(context)
        return FirebaseFirestore.getInstance(dbId)
    }

    /**
     * Validates Firebase client configuration without ever printing or exposing secret values.
     * Returns localized human-readable diagnostic lines when a field is missing or misformatted.
     */
    fun diagnoseConfiguration(
        apiKey: String,
        appId: String,
        projectId: String,
        language: String = "fr"
    ): List<String> {
        val isFrench = language.equals("fr", ignoreCase = true)
        val trimmedKey = apiKey.trim()
        val trimmedAppId = appId.trim()
        val trimmedProjectId = projectId.trim()
        val issues = mutableListOf<String>()

        if (!isValidFirebaseApiKey(trimmedKey)) {
            when {
                trimmedKey.isBlank() || trimmedKey.contains("YOUR_FIREBASE", ignoreCase = true) ->
                    issues.add(
                        if (isFrench) "FIREBASE_API_KEY est manquant (attendu : clé API Firebase commençant par AIza...)."
                        else "FIREBASE_API_KEY is missing (expected: Firebase API key starting with AIza...)."
                    )
                trimmedKey.length in 80..95 && trimmedKey.startsWith("B") ->
                    issues.add(
                        if (isFrench) "FIREBASE_API_KEY semble être une clé publique Web Push (VAPID, ${trimmedKey.length} car.) au lieu de la clé API Firebase (39 car., commence par AIza...)."
                        else "FIREBASE_API_KEY looks like a Web Push VAPID public key (${trimmedKey.length} chars) instead of the Firebase API key (39 chars, starts with AIza...)."
                    )
                else ->
                    issues.add(
                        if (isFrench) "FIREBASE_API_KEY a un format invalide (attendu : clé API Firebase commençant par AIza..., ~39 caractères)."
                        else "FIREBASE_API_KEY has an invalid format (expected: Firebase API key starting with AIza..., ~39 characters)."
                    )
            }
        }

        if (!isValidFirebaseAppId(trimmedAppId)) {
            when {
                trimmedAppId.isBlank() || trimmedAppId.contains("YOUR_FIREBASE", ignoreCase = true) ->
                    issues.add(
                        if (isFrench) "FIREBASE_APP_ID est manquant (attendu : 1:<numéro>:android:<hash>)."
                        else "FIREBASE_APP_ID is missing (expected: 1:<number>:android:<hash>)."
                    )
                digitsOnlyRegex.matches(trimmedAppId) ->
                    issues.add(
                        if (isFrench) "FIREBASE_APP_ID contient uniquement un numéro de projet / Sender ID au lieu de l'App ID complet (1:<numéro>:android:<hash>)."
                        else "FIREBASE_APP_ID contains only a project number / Sender ID instead of the full App ID (1:<number>:android:<hash>)."
                    )
                else ->
                    issues.add(
                        if (isFrench) "FIREBASE_APP_ID a un format invalide (attendu : 1:<numéro>:android:<hash>)."
                        else "FIREBASE_APP_ID has an invalid format (expected: 1:<number>:android:<hash>)."
                    )
            }
        }

        if (!isValidFirebaseProjectId(trimmedProjectId)) {
            issues.add(
                if (isFrench) "FIREBASE_PROJECT_ID est manquant ou invalide."
                else "FIREBASE_PROJECT_ID is missing or invalid."
            )
        }

        return issues
    }

    fun getConfigurationIssues(context: Context? = null, language: String = "fr"): List<String> {
        if (context != null && isConfigured(context)) {
            return emptyList()
        }
        return diagnoseConfiguration(
            apiKey = BuildConfig.FIREBASE_API_KEY,
            appId = BuildConfig.FIREBASE_APP_ID,
            projectId = BuildConfig.FIREBASE_PROJECT_ID,
            language = language
        )
    }

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        runCatching {
            val resDbId = appContext.getString(R.string.firestore_database_id).trim()
            if (resDbId.isNotBlank()) {
                cachedDatabaseId = resDbId
            }
        }

        if (FirebaseApp.getApps(appContext).isNotEmpty()) {
            ensureAppCheckInstalled(appContext)
            Log.d(TAG, "FirebaseApp already initialized.")
            return
        }

        // Primary source of truth: resources generated from app/google-services.json
        val resourceOptions = resolveResourceOptions(appContext)
        if (resourceOptions != null) {
            try {
                FirebaseApp.initializeApp(appContext, resourceOptions)
                ensureAppCheckInstalled(appContext)
                Log.d(TAG, "FirebaseApp initialized successfully from google-services.json resources.")
                return
            } catch (e: Exception) {
                Log.e(TAG, "Error initializing Firebase from resources: ${e.javaClass.simpleName}")
            }
        }

        // Fallback only when google-services.json resources are unavailable
        val apiKey = BuildConfig.FIREBASE_API_KEY.trim()
        val appId = BuildConfig.FIREBASE_APP_ID.trim()
        val projectId = BuildConfig.FIREBASE_PROJECT_ID.trim()

        val issues = diagnoseConfiguration(apiKey, appId, projectId, language = "en")
        if (issues.isNotEmpty()) {
            Log.w(
                TAG,
                "Skipping Firebase initialization due to invalid Secrets/.env configuration: ${issues.joinToString(" | ")}"
            )
            return
        }

        try {
            val options = FirebaseOptions.Builder()
                .setApiKey(apiKey)
                .setApplicationId(appId)
                .setProjectId(projectId)
                .setStorageBucket("$projectId.firebasestorage.app")
                .build()
            FirebaseApp.initializeApp(appContext, options)
            ensureAppCheckInstalled(appContext)
            Log.d(TAG, "FirebaseApp initialized successfully from BuildConfig fallback.")
        } catch (e: Exception) {
            Log.e(TAG, "Error initializing Firebase: ${e.javaClass.simpleName}")
        }
    }
}
