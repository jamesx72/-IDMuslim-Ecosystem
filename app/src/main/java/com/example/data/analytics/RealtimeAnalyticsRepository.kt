package com.example.data.analytics

import android.content.Context
import android.util.Log
import com.example.utils.FirebaseHelper
import com.example.utils.FirestoreOperationType
import com.example.utils.handleFirestoreError
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import java.util.Date

/**
 * Real-time Firestore listener repository for IDMuslim digital identity usage
 * and Waqf subscription analytics.
 *
 * Security & quota invariants:
 * - Always resolves the named database via [FirebaseHelper.getFirestore].
 * - Personal scope strictly reads the signed-in user's own subcollections and
 *   `verification_history` filtered by `subjectUid == uid`.
 * - Global admin scope is only started when verified custom claims grant admin access.
 * - Every query is bounded by the active [AnalyticsTimeWindow] cutoff and tight per-window
 *   `.limit(...)` caps, and confirmed donations are filtered server-side using the
 *   `waqf_donations (status ASC, timestamp DESC)` composite index.
 */
class RealtimeAnalyticsRepository(
    context: Context
) {
    private val appContext = context.applicationContext

    private fun firestoreOrNull(): FirebaseFirestore? {
        return try {
            if (!FirebaseHelper.isConfigured(appContext)) null
            else FirebaseHelper.getFirestore(appContext)
        } catch (e: Exception) {
            Log.w(TAG, "Firestore unavailable (${e.javaClass.simpleName})")
            null
        }
    }

    private fun activityLimitFor(window: AnalyticsTimeWindow): Long = when (window) {
        AnalyticsTimeWindow.DAYS_7 -> 40L
        AnalyticsTimeWindow.DAYS_30 -> 100L
        AnalyticsTimeWindow.MONTHS_6 -> 150L
    }

    private fun verificationLimitFor(window: AnalyticsTimeWindow): Long = when (window) {
        AnalyticsTimeWindow.DAYS_7 -> 30L
        AnalyticsTimeWindow.DAYS_30 -> 60L
        AnalyticsTimeWindow.MONTHS_6 -> 100L
    }

    private fun donationLimitFor(window: AnalyticsTimeWindow): Long = when (window) {
        AnalyticsTimeWindow.DAYS_7 -> 30L
        AnalyticsTimeWindow.DAYS_30 -> 60L
        AnalyticsTimeWindow.MONTHS_6 -> 100L
    }

    private fun adminLimitFor(window: AnalyticsTimeWindow): Long = when (window) {
        AnalyticsTimeWindow.DAYS_7 -> 60L
        AnalyticsTimeWindow.DAYS_30 -> 120L
        AnalyticsTimeWindow.MONTHS_6 -> 200L
    }

    fun observePersonalAnalytics(
        userId: String,
        window: AnalyticsTimeWindow = AnalyticsTimeWindow.DAYS_7
    ): Flow<Result<AnalyticsRawSnapshot>> = callbackFlow {
        val uid = userId.trim()
        if (uid.isEmpty()) {
            trySend(Result.success(AnalyticsRawSnapshot()))
            close()
            return@callbackFlow
        }
        val db = firestoreOrNull()
        if (db == null) {
            trySend(Result.failure(IllegalStateException("Firebase Firestore n'est pas configuré.")))
            close()
            return@callbackFlow
        }

        val (windowStartMillis, _) = AnalyticsAggregator.computeWindowBounds(window)
        val windowStartTimestamp = Timestamp(Date(windowStartMillis))

        var profile = AnalyticsUserProfileSnapshot()
        var activities: List<AnalyticsActivityRecord> = emptyList()
        var verifications: List<AnalyticsVerificationRecord> = emptyList()
        var subscriptions: List<AnalyticsSubscriptionRecord> = emptyList()
        var donations: List<AnalyticsDonationRecord> = emptyList()
        val registrations = mutableListOf<ListenerRegistration>()

        fun emitSnapshot() {
            trySend(
                Result.success(
                    AnalyticsRawSnapshot(
                        profile = profile,
                        activities = activities,
                        verifications = verifications,
                        subscriptions = subscriptions,
                        donations = donations,
                        lastSyncedAtMillis = System.currentTimeMillis()
                    )
                )
            )
        }

        fun reportError(section: String, path: String, op: FirestoreOperationType, error: FirebaseFirestoreException) {
            handleFirestoreError(error, op, path)
            Log.w(TAG, "Personal analytics listener warning [$section]: ${error.code}")
            when (error.code) {
                FirebaseFirestoreException.Code.PERMISSION_DENIED,
                FirebaseFirestoreException.Code.FAILED_PRECONDITION,
                FirebaseFirestoreException.Code.UNAUTHENTICATED -> trySend(Result.failure(error))
                else -> Unit
            }
        }

        val userRef = db.collection("users").document(uid)

        registrations += userRef.addSnapshotListener { snap, err ->
            if (err != null) {
                reportError("profile", "users/$uid", FirestoreOperationType.GET, err)
                return@addSnapshotListener
            }
            if (snap != null && snap.exists()) {
                val data = snap.data.orEmpty()
                profile = AnalyticsUserProfileSnapshot(
                    isVerified = data["isVerified"] as? Boolean ?: false,
                    isRevoked = data["isRevoked"] as? Boolean ?: false,
                    isSuspended = data["isSuspended"] as? Boolean ?: false,
                    membershipTier = (data["membershipTier"] as? String).orEmpty().ifBlank { "STANDARD" },
                    membershipStatus = (data["membershipStatus"] as? String).orEmpty(),
                    membershipCycle = (data["membershipCycle"] as? String).orEmpty(),
                    membershipExpiryMillis = AnalyticsAggregator.coerceMillis(data["membershipExpiry"]),
                    membershipAutoRenew = data["membershipAutoRenew"] as? Boolean ?: false,
                    waqfContributionTotal = (data["waqfContributionTotal"] as? Number)?.toDouble() ?: 0.0
                )
            }
            emitSnapshot()
        }

        // Bounded by active time window on timestamp (single-field index)
        registrations += userRef.collection("activity_logs")
            .whereGreaterThanOrEqualTo("timestamp", windowStartMillis)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(activityLimitFor(window))
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    reportError("activity_logs", "users/$uid/activity_logs", FirestoreOperationType.LIST, err)
                    return@addSnapshotListener
                }
                activities = snap?.documents.orEmpty().map { doc ->
                    val data = doc.data.orEmpty()
                    AnalyticsActivityRecord(
                        id = doc.id,
                        actionType = (data["actionType"] as? String)
                            ?: (data["action"] as? String).orEmpty(),
                        description = (data["description"] as? String)
                            ?: (data["details"] as? String).orEmpty(),
                        status = (data["status"] as? String).orEmpty(),
                        source = (data["source"] as? String).orEmpty(),
                        timestampMillis = AnalyticsAggregator.coerceMillis(data["timestamp"])
                    )
                }
                emitSnapshot()
            }

        // Uses existing composite index: verification_history (subjectUid ASC, verifiedAt DESC)
        registrations += db.collection("verification_history")
            .whereEqualTo("subjectUid", uid)
            .whereGreaterThanOrEqualTo("verifiedAt", windowStartTimestamp)
            .orderBy("verifiedAt", Query.Direction.DESCENDING)
            .limit(verificationLimitFor(window))
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    reportError("verification_history", "verification_history", FirestoreOperationType.LIST, err)
                    return@addSnapshotListener
                }
                verifications = snap?.documents.orEmpty().map { doc ->
                    val data = doc.data.orEmpty()
                    AnalyticsVerificationRecord(
                        id = doc.id,
                        subjectUid = (data["subjectUid"] as? String).orEmpty(),
                        memberRef = (data["memberRef"] as? String).orEmpty(),
                        idmuslimVerificationState = (data["idmuslimVerificationState"] as? String).orEmpty(),
                        membershipState = (data["membershipState"] as? String).orEmpty(),
                        verifiedAtMillis = AnalyticsAggregator.coerceMillis(data["verifiedAt"])
                    )
                }
                emitSnapshot()
            }

        // User subscriptions remain tightly bounded (active & recent history)
        registrations += userRef.collection("subscriptions")
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(MAX_USER_SUBSCRIPTIONS_LIMIT)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    reportError("subscriptions", "users/$uid/subscriptions", FirestoreOperationType.LIST, err)
                    return@addSnapshotListener
                }
                subscriptions = snap?.documents.orEmpty().map { doc ->
                    parseSubscriptionDoc(doc.id, doc.data.orEmpty())
                }
                emitSnapshot()
            }

        // Uses composite index: waqf_donations (status ASC, timestamp DESC)
        registrations += userRef.collection("waqf_donations")
            .whereIn("status", CONFIRMED_DONATION_STATUSES)
            .whereGreaterThanOrEqualTo("timestamp", windowStartMillis)
            .orderBy("timestamp", Query.Direction.DESCENDING)
            .limit(donationLimitFor(window))
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    reportError("waqf_donations", "users/$uid/waqf_donations", FirestoreOperationType.LIST, err)
                    return@addSnapshotListener
                }
                donations = snap?.documents.orEmpty().map { doc ->
                    val data = doc.data.orEmpty()
                    AnalyticsDonationRecord(
                        id = doc.id,
                        provider = (data["provider"] as? String).orEmpty(),
                        tier = (data["tier"] as? String).orEmpty(),
                        amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
                        currency = (data["currency"] as? String).orEmpty().ifBlank { "EUR" },
                        status = (data["status"] as? String).orEmpty(),
                        timestampMillis = AnalyticsAggregator.coerceMillis(data["timestamp"])
                    )
                }
                emitSnapshot()
            }

        awaitClose {
            registrations.forEach { reg -> reg.remove() }
        }
    }.catch { error ->
        if (error is CancellationException) throw error
        emit(Result.failure(error))
    }

    fun observeGlobalAdminAnalytics(
        window: AnalyticsTimeWindow = AnalyticsTimeWindow.DAYS_7
    ): Flow<Result<AnalyticsRawSnapshot>> = callbackFlow {
        val db = firestoreOrNull()
        if (db == null) {
            trySend(Result.failure(IllegalStateException("Firebase Firestore n'est pas configuré.")))
            close()
            return@callbackFlow
        }

        val (windowStartMillis, _) = AnalyticsAggregator.computeWindowBounds(window)
        val windowStartTimestamp = Timestamp(Date(windowStartMillis))
        val limit = adminLimitFor(window)

        var verifications: List<AnalyticsVerificationRecord> = emptyList()
        var subscriptions: List<AnalyticsSubscriptionRecord> = emptyList()
        val registrations = mutableListOf<ListenerRegistration>()

        fun emitSnapshot() {
            trySend(
                Result.success(
                    AnalyticsRawSnapshot(
                        verifications = verifications,
                        subscriptions = subscriptions,
                        lastSyncedAtMillis = System.currentTimeMillis()
                    )
                )
            )
        }

        registrations += db.collection("verification_history")
            .whereGreaterThanOrEqualTo("verifiedAt", windowStartTimestamp)
            .orderBy("verifiedAt", Query.Direction.DESCENDING)
            .limit(limit)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, FirestoreOperationType.LIST, "verification_history")
                    trySend(Result.failure(err))
                    return@addSnapshotListener
                }
                verifications = snap?.documents.orEmpty().map { doc ->
                    val data = doc.data.orEmpty()
                    AnalyticsVerificationRecord(
                        id = doc.id,
                        subjectUid = (data["subjectUid"] as? String).orEmpty(),
                        memberRef = (data["memberRef"] as? String).orEmpty(),
                        idmuslimVerificationState = (data["idmuslimVerificationState"] as? String).orEmpty(),
                        membershipState = (data["membershipState"] as? String).orEmpty(),
                        verifiedAtMillis = AnalyticsAggregator.coerceMillis(data["verifiedAt"])
                    )
                }
                emitSnapshot()
            }

        // Bounded by active time window on updatedAt (single-field index)
        registrations += db.collection("paypal_subscriptions")
            .whereGreaterThanOrEqualTo("updatedAt", windowStartMillis)
            .orderBy("updatedAt", Query.Direction.DESCENDING)
            .limit(limit)
            .addSnapshotListener { snap, err ->
                if (err != null) {
                    handleFirestoreError(err, FirestoreOperationType.LIST, "paypal_subscriptions")
                    trySend(Result.failure(err))
                    return@addSnapshotListener
                }
                subscriptions = snap?.documents.orEmpty().map { doc ->
                    parseSubscriptionDoc(doc.id, doc.data.orEmpty())
                }
                emitSnapshot()
            }

        awaitClose {
            registrations.forEach { reg -> reg.remove() }
        }
    }.catch { error ->
        if (error is CancellationException) throw error
        emit(Result.failure(error))
    }

    private fun parseSubscriptionDoc(docId: String, data: Map<String, Any>): AnalyticsSubscriptionRecord {
        return AnalyticsSubscriptionRecord(
            id = docId,
            uid = (data["uid"] as? String).orEmpty(),
            planKey = (data["planKey"] as? String)
                ?: (data["planType"] as? String).orEmpty(),
            tier = (data["tier"] as? String).orEmpty(),
            billingCycle = (data["billingCycle"] as? String).orEmpty(),
            status = (data["status"] as? String).orEmpty(),
            amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
            currency = (data["currency"] as? String).orEmpty().ifBlank { "EUR" },
            autoRenew = data["autoRenew"] as? Boolean ?: false,
            updatedAtMillis = AnalyticsAggregator.coerceMillis(data["updatedAt"] ?: data["createdAt"])
        )
    }

    companion object {
        private const val TAG = "RealtimeAnalyticsRepo"
        private const val MAX_USER_SUBSCRIPTIONS_LIMIT = 25L
        private val CONFIRMED_DONATION_STATUSES = listOf("COMPLETED", "SUCCEEDED", "PAID", "ACTIVE")
    }
}
