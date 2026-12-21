package com.example.network

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

/**
 * Authentication Middleware (Interceptor)
 * Enforces HTTPS, rejects unverified members, and never forwards simulated/demo tokens.
 */
class AuthInterceptor(private val sessionManager: SessionManager) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        if (!originalRequest.url.isHttps) {
            throw IOException("Insecure cleartext HTTP blocked by AuthInterceptor.")
        }

        if (!sessionManager.isUserVerified()) {
            throw IOException("Access Denied: User is not verified. Cannot perform sensitive actions.")
        }

        val token = sessionManager.getAuthToken()
        val securedRequest = if (
            !token.isNullOrBlank() &&
            !SessionManager.isRejectedSimulatedToken(token) &&
            !originalRequest.url.host.contains("sendgrid.com")
        ) {
            originalRequest.newBuilder()
                .header("Authorization", "Bearer $token")
                .build()
        } else {
            originalRequest
        }

        return chain.proceed(securedRequest)
    }
}
