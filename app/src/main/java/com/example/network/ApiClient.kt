package com.example.network

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

object ApiClient {
    private var retrofit: Retrofit? = null
    private var sessionManager: SessionManager? = null

    fun initialize(context: Context) {
        val appContext = context.applicationContext
        if (sessionManager == null) {
            sessionManager = SessionManager(appContext)
        }

        if (retrofit == null) {
            val loggingInterceptor = HttpLoggingInterceptor().apply {
                level = if (com.example.BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
                redactHeader("Authorization")
            }

            val authInterceptor = AuthInterceptor(sessionManager!!)

            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(20, TimeUnit.SECONDS)
                .addInterceptor(authInterceptor)
                .addInterceptor(loggingInterceptor)
                .build()

            retrofit = Retrofit.Builder()
                // Placeholder REST base URL; production backend operations execute via Firebase Cloud Functions.
                .baseUrl("https://api.idmuslim.backend.com/")
                .client(client)
                .addConverterFactory(
                    MoshiConverterFactory.create(
                        com.squareup.moshi.Moshi.Builder()
                            .add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory())
                            .build()
                    )
                )
                .build()
        }
    }

    val backendApi: BackendApi by lazy {
        retrofit?.create(BackendApi::class.java)
            ?: throw IllegalStateException("ApiClient not initialized. Call initialize(context) first.")
    }

    fun getSessionManager(): SessionManager {
        return sessionManager ?: throw IllegalStateException("ApiClient not initialized.")
    }
}
