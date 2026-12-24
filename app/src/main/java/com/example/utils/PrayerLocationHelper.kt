package com.example.utils

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.os.Build
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

enum class PrayerLocationSource {
    GPS,
    LAST_KNOWN,
    MANUAL,
    DEFAULT
}

data class ResolvedPrayerLocation(
    val latitude: Double,
    val longitude: Double,
    val label: String,
    val source: PrayerLocationSource
)

object PrayerLocationHelper {

    fun hasLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocation(
        context: Context,
        fusedLocationClient: FusedLocationProviderClient,
        fallbackLat: Double = 48.8566,
        fallbackLng: Double = 2.3522,
        fallbackLabel: String = "Paris, France"
    ): ResolvedPrayerLocation {
        if (!hasLocationPermission(context)) {
            return ResolvedPrayerLocation(
                latitude = fallbackLat,
                longitude = fallbackLng,
                label = fallbackLabel,
                source = PrayerLocationSource.DEFAULT
            )
        }

        val freshLocation = getFreshLocation(fusedLocationClient)
        if (freshLocation != null) {
            val city = reverseGeocodeLabel(context, freshLocation.latitude, freshLocation.longitude)
            return ResolvedPrayerLocation(
                latitude = freshLocation.latitude,
                longitude = freshLocation.longitude,
                label = city ?: formatCoords(freshLocation.latitude, freshLocation.longitude),
                source = PrayerLocationSource.GPS
            )
        }

        val lastLocation = getLastKnownLocation(fusedLocationClient)
        if (lastLocation != null) {
            val city = reverseGeocodeLabel(context, lastLocation.latitude, lastLocation.longitude)
            return ResolvedPrayerLocation(
                latitude = lastLocation.latitude,
                longitude = lastLocation.longitude,
                label = city ?: formatCoords(lastLocation.latitude, lastLocation.longitude),
                source = PrayerLocationSource.LAST_KNOWN
            )
        }

        return ResolvedPrayerLocation(
            latitude = fallbackLat,
            longitude = fallbackLng,
            label = fallbackLabel,
            source = PrayerLocationSource.DEFAULT
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun getFreshLocation(client: FusedLocationProviderClient): Location? =
        suspendCancellableCoroutine { cont ->
            val cts = CancellationTokenSource()
            cont.invokeOnCancellation { cts.cancel() }
            try {
                client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                    .addOnSuccessListener { location ->
                        if (cont.isActive) cont.resume(location)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
                    .addOnCanceledListener {
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (_: SecurityException) {
                if (cont.isActive) cont.resume(null)
            }
        }

    @SuppressLint("MissingPermission")
    private suspend fun getLastKnownLocation(client: FusedLocationProviderClient): Location? =
        suspendCancellableCoroutine { cont ->
            try {
                client.lastLocation
                    .addOnSuccessListener { location ->
                        if (cont.isActive) cont.resume(location)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (_: SecurityException) {
                if (cont.isActive) cont.resume(null)
            }
        }

    private suspend fun reverseGeocodeLabel(
        context: Context,
        latitude: Double,
        longitude: Double
    ): String? = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) return@withContext null
        val geocoder = Geocoder(context, Locale.getDefault())
        try {
            val address = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine<Address?> { cont ->
                    geocoder.getFromLocation(
                        latitude,
                        longitude,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                if (cont.isActive) cont.resume(addresses.firstOrNull())
                            }

                            override fun onError(errorMessage: String?) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
            }
            if (address != null) {
                val city = address.locality ?: address.subAdminArea ?: address.adminArea
                val country = address.countryName
                listOfNotNull(city, country)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .joinToString(", ")
                    .ifBlank { null }
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun formatCoords(lat: Double, lng: Double): String {
        val latDir = if (lat >= 0) "N" else "S"
        val lngDir = if (lng >= 0) "E" else "W"
        return String.format(Locale.US, "%.4f° %s, %.4f° %s", kotlin.math.abs(lat), latDir, kotlin.math.abs(lng), lngDir)
    }
}
