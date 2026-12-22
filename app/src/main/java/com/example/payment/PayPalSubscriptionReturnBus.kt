package com.example.payment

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
    private val _pendingReturn = MutableStateFlow<PayPalReturnEvent?>(null)
    val pendingReturn: StateFlow<PayPalReturnEvent?> = _pendingReturn.asStateFlow()

    @Volatile
    var awaitingSubscriptionId: String? = null

    fun notifyReturn(subscriptionId: String?, canceled: Boolean, trackingId: String? = null) {
        _pendingReturn.value = PayPalReturnEvent(
            subscriptionId = subscriptionId?.takeIf { it.isNotBlank() } ?: awaitingSubscriptionId,
            canceled = canceled,
            trackingId = trackingId
        )
    }

    fun consume() {
        _pendingReturn.value = null
    }
}
