package com.example.ads

import android.content.Context
import android.util.Log
import com.example.utils.FirebaseHelper
import com.example.utils.FirestoreOperationType
import com.example.utils.handleFirestoreError
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Collections
import java.util.LinkedHashMap
import java.util.UUID

/**
 * Handles non-PII ad telemetry, Firestore audit logging, and idempotent transaction tracking
 * to prevent duplicate reward attributions.
 *
 * Security note: client logs are strictly informational/audit records. They never grant
 * monetary balances, withdrawals, or paid subscription entitlements.
 */
class AdsEventLogger(private val context: Context) {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val consumedTransactions: MutableSet<String> = Collections.synchronizedSet(
        LinkedHashMap<String, Boolean>(MAX_TRACKED_TX, 0.75f, false).keys
    )

    private val _recentEvents = MutableStateFlow<List<AdsTelemetryEvent>>(emptyList())
    val recentEvents: StateFlow<List<AdsTelemetryEvent>> = _recentEvents.asStateFlow()

    init {
        val persisted = prefs.getStringSet(KEY_CONSUMED_TX, emptySet()).orEmpty()
        synchronized(consumedTransactions) {
            consumedTransactions.addAll(persisted.take(MAX_TRACKED_TX))
        }
    }

    /**
     * Atomically reserves a unique reward transaction ID so the same reward callback
     * cannot be redeemed twice.
     */
    fun tryMarkTransactionConsumed(transactionId: String): Boolean {
        if (transactionId.isBlank()) return false
        val added = synchronized(consumedTransactions) {
            if (consumedTransactions.contains(transactionId)) {
                false
            } else {
                if (consumedTransactions.size >= MAX_TRACKED_TX) {
                    val oldest = consumedTransactions.firstOrNull()
                    if (oldest != null) consumedTransactions.remove(oldest)
                }
                consumedTransactions.add(transactionId)
                true
            }
        }
        if (added) {
            persistConsumedTransactions()
        }
        return added
    }

    fun isTransactionConsumed(transactionId: String): Boolean =
        synchronized(consumedTransactions) { consumedTransactions.contains(transactionId) }

    fun logEvent(
        eventType: String,
        provider: AdProviderType,
        placementTag: String,
        transactionId: String? = null,
        rewardType: String? = null,
        rewardAmount: Int = 0,
        errorCode: Int? = null
    ) {
        val safePlacement = placementTag.take(64).replace(Regex("[^a-zA-Z0-9_\\-]"), "_")
        val event = AdsTelemetryEvent(
            eventId = UUID.randomUUID().toString(),
            eventType = eventType.take(48),
            provider = provider.wireName,
            placementTag = safePlacement,
            transactionId = transactionId?.take(80),
            rewardType = rewardType?.take(48),
            rewardAmount = rewardAmount.coerceAtLeast(0),
            errorCode = errorCode,
            timestampMs = System.currentTimeMillis()
        )

        _recentEvents.value = (listOf(event) + _recentEvents.value).take(MAX_RECENT_EVENTS)
        persistEventToFirestoreIfAuthenticated(event)
    }

    private fun persistEventToFirestoreIfAuthenticated(event: AdsTelemetryEvent) {
        if (event.eventType !in FIRESTORE_AUDITED_EVENT_TYPES) return
        if (FirebaseApp.getApps(context).isEmpty()) return
        val uid = runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull() ?: return
        val docPath = "users/$uid/ad_events/${event.eventId}"
        runCatching {
            val payload = hashMapOf<String, Any>(
                "eventType" to event.eventType,
                "provider" to event.provider,
                "placementTag" to event.placementTag,
                "rewardAmount" to event.rewardAmount,
                "timestampMs" to event.timestampMs
            )
            event.transactionId?.let { payload["transactionId"] = it }
            event.rewardType?.let { payload["rewardType"] = it }
            event.errorCode?.let { payload["errorCode"] = it }

            FirebaseHelper.getFirestore(context)
                .collection("users")
                .document(uid)
                .collection("ad_events")
                .document(event.eventId)
                .set(payload)
                .addOnFailureListener { e ->
                    handleFirestoreError(e, FirestoreOperationType.CREATE, docPath)
                }
        }.onFailure { e ->
            Log.w(TAG, "Unable to log ad telemetry to Firestore: ${e.message}")
        }
    }

    private fun persistConsumedTransactions() {
        val snapshot = synchronized(consumedTransactions) {
            consumedTransactions.toList().takeLast(MAX_TRACKED_TX).toSet()
        }
        prefs.edit().putStringSet(KEY_CONSUMED_TX, snapshot).apply()
    }

    companion object {
        private const val TAG = "AdsEventLogger"
        private const val PREFS_NAME = "idmuslim_ads_telemetry"
        private const val KEY_CONSUMED_TX = "consumed_reward_tx_ids"
        private const val MAX_TRACKED_TX = 200
        private const val MAX_RECENT_EVENTS = 50

        const val EVENT_INIT_OK = "AD_INIT_OK"
        const val EVENT_INIT_FAILED = "AD_INIT_FAILED"
        const val EVENT_LOAD_OK = "AD_LOAD_OK"
        const val EVENT_LOAD_FAILED = "AD_LOAD_FAILED"
        const val EVENT_SHOW_STARTED = "AD_SHOW_STARTED"
        const val EVENT_SHOW_FAILED = "AD_SHOW_FAILED"
        const val EVENT_REWARD_CONFIRMED = "AD_REWARD_CONFIRMED"
        const val EVENT_REWARD_DUPLICATE_BLOCKED = "AD_REWARD_DUPLICATE_BLOCKED"
        const val EVENT_CLOSED_NO_REWARD = "AD_CLOSED_NO_REWARD"
        const val EVENT_ELIGIBILITY_SKIPPED = "AD_ELIGIBILITY_SKIPPED"

        private val FIRESTORE_AUDITED_EVENT_TYPES = setOf(
            EVENT_INIT_FAILED,
            EVENT_SHOW_STARTED,
            EVENT_SHOW_FAILED,
            EVENT_REWARD_CONFIRMED,
            EVENT_REWARD_DUPLICATE_BLOCKED,
            EVENT_CLOSED_NO_REWARD
        )
    }
}
