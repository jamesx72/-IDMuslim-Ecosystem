package com.example.network

import android.content.Context

/**
 * Central access point for [SessionManager].
 * Legacy placeholder REST backend (`api.idmuslim.backend.com`) has been removed;
 * all backend calls execute exclusively through authenticated, App Check-enforced
 * Firebase Cloud Functions.
 */
object ApiClient {
    private var sessionManager: SessionManager? = null

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        if (sessionManager == null) {
            sessionManager = SessionManager(appContext)
        }
    }

    @Deprecated(
        message = "Legacy placeholder REST API removed. Use Firebase Cloud Functions.",
        level = DeprecationLevel.ERROR
    )
    val backendApi: BackendApi
        get() = throw UnsupportedOperationException(
            "Legacy REST backend removed. Use Firebase Cloud Functions (registerForEvent, etc.)."
        )

    fun getSessionManager(): SessionManager {
        return sessionManager ?: throw IllegalStateException("ApiClient not initialized.")
    }
}
