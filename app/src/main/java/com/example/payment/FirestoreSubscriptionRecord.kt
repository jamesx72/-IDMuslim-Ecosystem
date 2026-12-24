package com.example.payment

/**
 * Immutable read-only projection of a server-written document in
 * `users/{uid}/subscriptions/{subId}`.
 *
 * Security note: Firestore rules deny all client writes to `subscriptions`.
 * Records are created and updated strictly by Firebase Cloud Functions and
 * verified PayPal/Stripe webhooks.
 */
data class FirestoreSubscriptionRecord(
    val id: String,
    val subscriptionId: String,
    val planId: String?,
    val type: String?,
    val tier: String?,
    val billingCycle: String?,
    val status: String,
    val paypalStatus: String?,
    val paymentConfirmed: Boolean,
    val autoRenew: Boolean,
    val refunded: Boolean,
    val priceMismatch: Boolean,
    val currency: String?,
    val amount: Double?,
    val lastPaymentAmount: Double?,
    val lastPaymentCurrency: String?,
    val lastTransactionId: String?,
    val nextRenewalTimestamp: Long?,
    val lastVerifiedAt: Long?,
    val updatedAt: Long?
)
