package com.example.sos

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.functions.FirebaseFunctions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.tasks.await
import kotlin.coroutines.resume

sealed class SosDispatchResult {
    data class Sent(
        val alertId: String,
        val locationAttached: Boolean,
        val notifiedModerators: Int
    ) : SosDispatchResult()

    data class Failed(val message: String) : SosDispatchResult()
}

/**
 * Real SOS emergency dispatcher backed by Firebase Cloud Functions (`triggerSosAlert`),
 * Firestore (`emergency_declarations`), and real device GPS (`FusedLocationProviderClient`).
 *
 * - Never sends hardcoded/fake GPS coordinates.
 * - Never reports success unless the backend persists the alert.
 */
object SosAlertManager {

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    @SuppressLint("MissingPermission")
    private suspend fun getBestAvailableLocation(context: Context): Location? {
        if (!hasLocationPermission(context)) return null
        return try {
            val client = LocationServices.getFusedLocationProviderClient(context)
            val fresh = suspendCancellableCoroutine<Location?> { cont ->
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation { cts.cancel() }
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
            if (fresh != null) return fresh

            suspendCancellableCoroutine { cont ->
                client.lastLocation
                    .addOnSuccessListener { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(null)
                    }
            }
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun sendSosAlert(
        context: Context,
        message: String = "Alerte SOS silencieuse déclenchée depuis la carte IDMuslim.",
        includeMedicalInfo: Boolean = false
    ): SosDispatchResult {
        val user = FirebaseAuth.getInstance().currentUser
            ?: return SosDispatchResult.Failed(
                "Connexion requise pour envoyer une alerte SOS."
            )

        if (user.uid.isBlank()) {
            return SosDispatchResult.Failed("Session utilisateur invalide.")
        }

        val location = getBestAvailableLocation(context.applicationContext)
        val payload = hashMapOf<String, Any?>(
            "latitude" to location?.latitude,
            "longitude" to location?.longitude,
            "accuracyMeters" to location?.accuracy?.toDouble(),
            "message" to message.trim().take(1000),
            "includeMedicalInfo" to includeMedicalInfo
        )

        return try {
            val resp = FirebaseFunctions.getInstance()
                .getHttpsCallable("triggerSosAlert")
                .call(payload)
                .await()

            @Suppress("UNCHECKED_CAST")
            val data = resp.data as? Map<String, Any?>
            val alertId = (data?.get("alertId") as? String).orEmpty()
            if (alertId.isBlank()) {
                SosDispatchResult.Failed("Réponse serveur SOS incomplète.")
            } else {
                val locationAttached = data?.get("locationAttached") as? Boolean ?: false
                val notifiedModerators = (data?.get("notifiedModerators") as? Number)?.toInt() ?: 0
                SosDispatchResult.Sent(
                    alertId = alertId,
                    locationAttached = locationAttached,
                    notifiedModerators = notifiedModerators
                )
            }
        } catch (e: Exception) {
            val detail = e.localizedMessage?.take(180) ?: e.javaClass.simpleName
            SosDispatchResult.Failed("Échec de l'envoi SOS : $detail")
        }
    }
}
