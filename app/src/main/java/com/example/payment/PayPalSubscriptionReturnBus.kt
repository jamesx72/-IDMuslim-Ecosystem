package com.example.payment

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PayPalReturnEvent(
    val subscriptionId: String? = null,
    val canceled: Boolean = false,
    val trackingId: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * In-memory event holder bridging Android deep-link return intents and Custom Tabs
 * resume events directly to the active Waqf subscription screen.
 * Never activates entitlements on its own — always triggers server verification.
 */
object PayPalSubscriptionReturnBus {
    private const val TAG = "PayPalReturnBus"
    private val _pendingReturn = MutableStateFlow<PayPalReturnEvent?>(null)
    val pendingReturn: StateFlow<PayPalReturnEvent?> = _pendingReturn.asStateFlow()

    @Volatile
    var awaitingSubscriptionId: String? = null

    @Volatile
    var awaitingTrackingId: String? = null

    fun notifyReturn(
        subscriptionId: String?,
        canceled: Boolean,
        trackingId: String? = null
    ): Boolean {
        val cleanTracking = trackingId?.trim()?.takeIf { it.isNotEmpty() }
        val expectedTracking = awaitingTrackingId?.trim()?.takeIf { it.isNotEmpty() }
        if (expectedTracking != null && cleanTracking != null && cleanTracking != expectedTracking) {
            Log.w(TAG, "Ignoring PayPal return intent with mismatched tracking ID.")
            return false
        }

        val resolvedSubscriptionId = subscriptionId?.trim()?.takeIf { it.isNotEmpty() } ?: awaitingSubscriptionId
        val resolvedTrackingId = cleanTracking ?: expectedTracking
        if (canceled) {
            clearAwaiting()
        }
        _pendingReturn.value = PayPalReturnEvent(
            subscriptionId = resolvedSubscriptionId,
            canceled = canceled,
            trackingId = resolvedTrackingId
        )
        return true
    }

    fun hasPendingReturn(): Boolean = _pendingReturn.value != null

    fun clearAwaiting() {
        awaitingSubscriptionId = null
        awaitingTrackingId = null
    }

    fun consume() {
        _pendingReturn.value = null
    }
}
