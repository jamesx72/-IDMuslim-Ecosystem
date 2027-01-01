package com.example.ui.viewmodels

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.EventEntity
import com.example.data.EventRepository
import com.example.data.TicketEntity
import com.example.network.EmailService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.UUID

import android.net.Uri
import android.content.Context
import com.example.utils.FirebaseHelper
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.storage.FirebaseStorage

import com.example.security.CryptoManager
import com.example.security.encrypted
import com.example.security.decrypted
import kotlinx.coroutines.flow.map
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.content.Intent
import androidx.core.content.FileProvider
import com.example.data.EncryptedLocalIdBackup
import com.example.data.LocalBackupPublicSummary
import com.example.data.DecryptedIdentityPayload

@OptIn(ExperimentalCoroutinesApi::class)
class EventViewModel(application: Application) : AndroidViewModel(application) {
    private val cryptoManager = CryptoManager.getInstance()
    private val databaseDeferred = CompletableDeferred<AppDatabase>()
    private val databaseReady = MutableStateFlow<AppDatabase?>(null)
    private suspend fun awaitDb(): AppDatabase = databaseDeferred.await()
    private suspend fun awaitRepository(): EventRepository = EventRepository(awaitDb().eventDao())
    private suspend fun awaitActivityLogDao(): com.example.data.ActivityLogDao = awaitDb().activityLogDao()
    private suspend fun awaitCommunityPostDao(): com.example.data.CommunityPostDao = awaitDb().communityPostDao()
    private suspend fun awaitUserProfileDao(): com.example.data.UserProfileDao = awaitDb().userProfileDao()
    private suspend fun awaitDocumentDao(): com.example.data.DocumentDao = awaitDb().documentDao()
    private suspend fun awaitCachedPlaceDao(): com.example.data.CachedPlaceDao = awaitDb().cachedPlaceDao()

    val communityMapRepository = com.example.data.CommunityMapRepository()
    private val googlePlacesMapService = com.example.data.GooglePlacesMapService()
    val cachedCommunityPlaces: StateFlow<List<com.example.data.CommunityPlace>>
    private val _isMapPlacesCached = MutableStateFlow(false)
    val isMapPlacesCached: StateFlow<Boolean> = _isMapPlacesCached.asStateFlow()
    private val _liveGooglePlaces = MutableStateFlow<List<com.example.data.CommunityPlace>>(emptyList())
    val liveGooglePlaces: StateFlow<List<com.example.data.CommunityPlace>> = _liveGooglePlaces.asStateFlow()
    private val _placesFetchState = MutableStateFlow<com.example.data.PlacesFetchState>(com.example.data.PlacesFetchState.Idle)
    val placesFetchState: StateFlow<com.example.data.PlacesFetchState> = _placesFetchState.asStateFlow()
    private val _mapSearchRadiusMeters = MutableStateFlow(com.example.data.GooglePlacesMapService.DEFAULT_RADIUS_METERS)
    val mapSearchRadiusMeters: StateFlow<Double> = _mapSearchRadiusMeters.asStateFlow()
    private var lastPlacesQueryKey: String? = null

    val cachedDocuments: StateFlow<List<com.example.data.DocumentEntity>>
    val cachedUserProfile: StateFlow<com.example.data.UserProfileEntity?>
    val communityPosts: StateFlow<List<com.example.data.CommunityPostEntity>>
    val activityLogs: StateFlow<List<com.example.data.ActivityLogEntity>>

    data class FirestoreActivityLog(val id: String = "", val timestamp: Long = 0, val actionType: String = "", val description: String = "", val location: String = "Lieu non spécifié")
    private val _userActivityLogs = MutableStateFlow<List<FirestoreActivityLog>>(emptyList())
    val userActivityLogs: StateFlow<List<FirestoreActivityLog>> = _userActivityLogs.asStateFlow()

    private val _isUserVerified = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isUserVerified())
    val isUserVerified: StateFlow<Boolean> = _isUserVerified.asStateFlow()

    private val _verificationStatus = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getVerificationStatus())
    val verificationStatus: StateFlow<String> = _verificationStatus.asStateFlow()

    private val _isAccountSuspended = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isAccountSuspended())
    val isAccountSuspended: StateFlow<Boolean> = _isAccountSuspended.asStateFlow()

    private val _isDeviceCompromised = MutableStateFlow(false)
    val isDeviceCompromised: StateFlow<Boolean> = _isDeviceCompromised.asStateFlow()

    private val _verificationStep = MutableStateFlow("")
    val verificationStep: StateFlow<String> = _verificationStep.asStateFlow()

    private val _usersList = MutableStateFlow<List<com.example.data.UserDto>>(emptyList())
    val usersList: StateFlow<List<com.example.data.UserDto>> = _usersList.asStateFlow()

    private val _profilePhotoBase64 = MutableStateFlow<String?>(null)
    val profilePhotoBase64: StateFlow<String?> = _profilePhotoBase64.asStateFlow()

    private val _cardTheme = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getCardTheme())
    val cardTheme: StateFlow<Int> = _cardTheme.asStateFlow()

    private val _cardFontScale = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getCardFontScale())
    val cardFontScale: StateFlow<Float> = _cardFontScale.asStateFlow()

    private val _isSolarAdaptiveTheme = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isSolarAdaptiveThemeEnabled())
    val isSolarAdaptiveTheme: StateFlow<Boolean> = _isSolarAdaptiveTheme.asStateFlow()

    private val _solarSimulationOverride = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getSolarSimulationOverride())
    val solarSimulationOverride: StateFlow<String> = _solarSimulationOverride.asStateFlow()

    private var cachedAladhanTimings: com.example.data.Timings? = null

    private val _solarState = MutableStateFlow(
        run {
            val (lat, lng, city) = com.example.network.ApiClient.getSessionManager().getLastSolarLocation()
            com.example.utils.SolarThemeHelper.computeSolarState(
                latitude = lat,
                longitude = lng,
                locationName = city ?: "Position Locale",
                aladhanTimings = null,
                overrideSimulation = com.example.network.ApiClient.getSessionManager().getSolarSimulationOverride()
            )
        }
    )
    val solarState: StateFlow<com.example.utils.SolarState> = _solarState.asStateFlow()

    private val _language = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getLanguage())
    val language: StateFlow<String> = _language.asStateFlow()

    private val _prayerNotifications = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getPrayerNotifications())
    val prayerNotifications: StateFlow<Boolean> = _prayerNotifications.asStateFlow()

    private val _prayerCalculationMethod = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getPrayerCalculationMethod())
    val prayerCalculationMethod: StateFlow<Int> = _prayerCalculationMethod.asStateFlow()

    private val _prayerPushEnabled = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isPrayerPushEnabled())
    val prayerPushEnabled: StateFlow<Boolean> = _prayerPushEnabled.asStateFlow()

    private val _securityAlertsPushEnabled = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isSecurityAlertsPushEnabled())
    val securityAlertsPushEnabled: StateFlow<Boolean> = _securityAlertsPushEnabled.asStateFlow()

    private val _prePrayerReminderMinutes = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getPrePrayerReminderMinutes())
    val prePrayerReminderMinutes: StateFlow<Int> = _prePrayerReminderMinutes.asStateFlow()

    private val _fcmTokenLastSyncedAt = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getFcmTokenLastSyncedAt())
    val fcmTokenLastSyncedAt: StateFlow<Long> = _fcmTokenLastSyncedAt.asStateFlow()

    private val _fcmSyncState = MutableStateFlow<com.example.notifications.PushNotificationManager.FcmSyncState>(
        run {
            val session = com.example.network.ApiClient.getSessionManager()
            val preview = session.getFcmTokenPreview()
            val syncedAt = session.getFcmTokenLastSyncedAt()
            if (!preview.isNullOrBlank() && syncedAt > 0L && session.getAllowNotifications() && (session.isPrayerPushEnabled() || session.isSecurityAlertsPushEnabled())) {
                com.example.notifications.PushNotificationManager.FcmSyncState.Active(preview, syncedAt)
            } else {
                com.example.notifications.PushNotificationManager.FcmSyncState.Idle
            }
        }
    )
    val fcmSyncState: StateFlow<com.example.notifications.PushNotificationManager.FcmSyncState> = _fcmSyncState.asStateFlow()

    private val _fcmTestInFlight = MutableStateFlow(false)
    val fcmTestInFlight: StateFlow<Boolean> = _fcmTestInFlight.asStateFlow()

    private val _darkTheme = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getDarkTheme())
    val darkTheme: StateFlow<String> = _darkTheme.asStateFlow()

    private val _privacyMode = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getPrivacyMode())
    val privacyMode: StateFlow<Boolean> = _privacyMode.asStateFlow()

    private val _biometricLockEnabled = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isBiometricLockEnabled())
    val biometricLockEnabled: StateFlow<Boolean> = _biometricLockEnabled.asStateFlow()

    private val _screenSecurityEnabled = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isScreenSecurityEnabled())
    val screenSecurityEnabled: StateFlow<Boolean> = _screenSecurityEnabled.asStateFlow()

    private val _autoLockTimeout = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getAutoLockTimeout())
    val autoLockTimeout: StateFlow<String> = _autoLockTimeout.asStateFlow()

    private val _securityAuditLogs = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getSecurityAuditLogs())
    val securityAuditLogs: StateFlow<List<String>> = _securityAuditLogs.asStateFlow()

    data class UserDocument(val id: String = "", val name: String = "", val url: String = "", val uploadedAt: Long = 0L)
    private val _userDocuments = MutableStateFlow<List<UserDocument>>(emptyList())
    val userDocuments: StateFlow<List<UserDocument>> = _userDocuments.asStateFlow()

    private val _isProfileLoading = MutableStateFlow(false)
    val isProfileLoading: StateFlow<Boolean> = _isProfileLoading.asStateFlow()

    // Loaded asynchronously on Dispatchers.IO in init to avoid AndroidKeyStore IPC stalls on frame 1
    private val _profileFullName = MutableStateFlow<String?>(null)
    val profileFullName: StateFlow<String?> = _profileFullName.asStateFlow()

    private val _profileDob = MutableStateFlow<String?>(null)
    val profileDob: StateFlow<String?> = _profileDob.asStateFlow()

    private val _profileResidency = MutableStateFlow<String?>(null)
    val profileResidency: StateFlow<String?> = _profileResidency.asStateFlow()

    private val _profileCommunityAffiliation = MutableStateFlow<String?>(null)
    val profileCommunityAffiliation: StateFlow<String?> = _profileCommunityAffiliation.asStateFlow()

    private val _profilePassportNumber = MutableStateFlow<String?>(null)
    val profilePassportNumber: StateFlow<String?> = _profilePassportNumber.asStateFlow()

    private val _profileLicenseNumber = MutableStateFlow<String?>(null)
    val profileLicenseNumber: StateFlow<String?> = _profileLicenseNumber.asStateFlow()

    private val _profileDocType = MutableStateFlow<String?>(null)
    val profileDocType: StateFlow<String?> = _profileDocType.asStateFlow()

    private val _profileDocNumber = MutableStateFlow<String?>(null)
    val profileDocNumber: StateFlow<String?> = _profileDocNumber.asStateFlow()

    private val _profileIssuingCountry = MutableStateFlow<String?>(null)
    val profileIssuingCountry: StateFlow<String?> = _profileIssuingCountry.asStateFlow()

    private val _profileExpiryDate = MutableStateFlow<String?>(null)
    val profileExpiryDate: StateFlow<String?> = _profileExpiryDate.asStateFlow()

    private val _hasPaidForPdf = MutableStateFlow(com.example.network.ApiClient.getSessionManager().hasPaidForPdf())
    val hasPaidForPdf: StateFlow<Boolean> = _hasPaidForPdf.asStateFlow()

    // Membership / Subscription Tiers
    private val _membershipTier = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getMembershipTier())
    val membershipTier: StateFlow<String> = _membershipTier.asStateFlow()

    private val _membershipStatus = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getMembershipStatus())
    val membershipStatus: StateFlow<String> = _membershipStatus.asStateFlow()

    private val _membershipBillingCycle = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getMembershipBillingCycle())
    val membershipBillingCycle: StateFlow<String> = _membershipBillingCycle.asStateFlow()

    private val _membershipExpiryTimestamp = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getMembershipExpiryTimestamp())
    val membershipExpiryTimestamp: StateFlow<Long> = _membershipExpiryTimestamp.asStateFlow()

    private val _membershipAutoRenew = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isMembershipAutoRenew())
    val membershipAutoRenew: StateFlow<Boolean> = _membershipAutoRenew.asStateFlow()

    private val _waqfContributionTotal = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getWaqfContributionTotal())
    val waqfContributionTotal: StateFlow<Float> = _waqfContributionTotal.asStateFlow()

    private val _subscriptionHistory = MutableStateFlow<List<com.example.payment.FirestoreSubscriptionRecord>>(emptyList())
    val subscriptionHistory: StateFlow<List<com.example.payment.FirestoreSubscriptionRecord>> = _subscriptionHistory.asStateFlow()

    private val _isLoadingSubscriptionHistory = MutableStateFlow(false)
    val isLoadingSubscriptionHistory: StateFlow<Boolean> = _isLoadingSubscriptionHistory.asStateFlow()

    private val _subscriptionHistoryError = MutableStateFlow<String?>(null)
    val subscriptionHistoryError: StateFlow<String?> = _subscriptionHistoryError.asStateFlow()

    private val _profileVisibility = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getProfileVisibility())
    val profileVisibility: StateFlow<String> = _profileVisibility.asStateFlow()

    private val _showEmail = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShowEmail())
    val showEmail: StateFlow<Boolean> = _showEmail.asStateFlow()

    private val _shareLocation = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareLocation())
    val shareLocation: StateFlow<Boolean> = _shareLocation.asStateFlow()

    private val _shareData = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareData())
    val shareData: StateFlow<Boolean> = _shareData.asStateFlow()

    private val _allowNotifications = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getAllowNotifications())
    val allowNotifications: StateFlow<Boolean> = _allowNotifications.asStateFlow()

    // Granular Shared Link Privacy StateFlows
    private val _shareLinkDob = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareLinkDob())
    val shareLinkDob: StateFlow<Boolean> = _shareLinkDob.asStateFlow()

    private val _shareLinkResidency = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareLinkResidency())
    val shareLinkResidency: StateFlow<Boolean> = _shareLinkResidency.asStateFlow()

    private val _shareLinkCommunity = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareLinkCommunity())
    val shareLinkCommunity: StateFlow<Boolean> = _shareLinkCommunity.asStateFlow()

    private val _shareLinkStatus = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareLinkStatus())
    val shareLinkStatus: StateFlow<Boolean> = _shareLinkStatus.asStateFlow()

    private val _shareLinkFullName = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareLinkFullName())
    val shareLinkFullName: StateFlow<Boolean> = _shareLinkFullName.asStateFlow()

    private val _shareLinkPhoto = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getShareLinkPhoto())
    val shareLinkPhoto: StateFlow<Boolean> = _shareLinkPhoto.asStateFlow()

    // --- Real-Time Background Identity Sync Engine (Firebase Firestore) ---
    private var securityStatusListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var userDocListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var privateIdentityListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var privacySettingsListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var notificationSettingsListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var userDocsListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var familyMembersListenerRegistration: com.google.firebase.firestore.ListenerRegistration? = null
    private var activeSyncUid: String? = null

    private var privacySaveJob: Job? = null

    // Pagination state & cursors (avoids unbounded collection reads)
    private val activityLogsPageSize = 25L
    private val usersPageSize = 25L
    private val documentsPageSize = 25L
    private val familyMembersPageSize = 25L
    private val subscriptionsPageSize = 10L
    private var lastActivityLogDoc: com.google.firebase.firestore.DocumentSnapshot? = null
    private var lastLoadedActivityLogsUid: String? = null
    private var lastUserDoc: com.google.firebase.firestore.DocumentSnapshot? = null
    private var lastUserDocFilterVerified: Boolean? = null
    private var lastDocumentDoc: com.google.firebase.firestore.DocumentSnapshot? = null
    private var lastFamilyMemberDoc: com.google.firebase.firestore.DocumentSnapshot? = null
    private var lastSubscriptionDoc: com.google.firebase.firestore.DocumentSnapshot? = null
    private var lastLoadedSubscriptionsUid: String? = null
    private var lastFirstPageDocumentIds: Set<String> = emptySet()
    private var lastFirstPageFamilyIds: Set<String> = emptySet()
    private var hasLoadedExtraDocumentsPage: Boolean = false
    private var hasLoadedExtraFamilyPage: Boolean = false
    private var isLoadingMoreActivityLogs: Boolean = false
    private var isLoadingMoreUsers: Boolean = false
    private var isLoadingMoreDocuments: Boolean = false
    private var isLoadingMoreFamilyMembers: Boolean = false
    private var isLoadingMoreSubscriptions: Boolean = false

    private val _hasMoreActivityLogs = MutableStateFlow(false)
    val hasMoreActivityLogs: StateFlow<Boolean> = _hasMoreActivityLogs.asStateFlow()

    private val _hasMoreUsers = MutableStateFlow(false)
    val hasMoreUsers: StateFlow<Boolean> = _hasMoreUsers.asStateFlow()

    private val _hasMoreDocuments = MutableStateFlow(false)
    val hasMoreDocuments: StateFlow<Boolean> = _hasMoreDocuments.asStateFlow()

    private val _hasMoreFamilyMembers = MutableStateFlow(false)
    val hasMoreFamilyMembers: StateFlow<Boolean> = _hasMoreFamilyMembers.asStateFlow()

    private val _hasMoreSubscriptions = MutableStateFlow(false)
    val hasMoreSubscriptions: StateFlow<Boolean> = _hasMoreSubscriptions.asStateFlow()

    private val _lastBackgroundSyncTime = MutableStateFlow<Long>(com.example.network.ApiClient.getSessionManager().getLastSyncTime())
    val lastBackgroundSyncTime: StateFlow<Long> = _lastBackgroundSyncTime.asStateFlow()

    private val _isOnline = MutableStateFlow<Boolean>(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isBackgroundSyncEnabled = MutableStateFlow<Boolean>(com.example.network.ApiClient.getSessionManager().isBackgroundSyncEnabled())
    val isBackgroundSyncEnabled: StateFlow<Boolean> = _isBackgroundSyncEnabled.asStateFlow()

    private val _isRealtimeSyncActive = MutableStateFlow<Boolean>(true)
    val isRealtimeSyncActive: StateFlow<Boolean> = _isRealtimeSyncActive.asStateFlow()

    private val _isCardSyncing = MutableStateFlow<Boolean>(false)
    val isCardSyncing: StateFlow<Boolean> = _isCardSyncing.asStateFlow()

    private var syncDebounceJob: kotlinx.coroutines.Job? = null
    fun triggerCardSyncPulse() {
        _isCardSyncing.value = true
        syncDebounceJob?.cancel()
        syncDebounceJob = viewModelScope.launch {
            kotlinx.coroutines.delay(800)
            _isCardSyncing.value = false
        }
    }

    private val _familyMembers = MutableStateFlow<List<com.example.data.FamilyMember>>(emptyList())
    val familyMembers: StateFlow<List<com.example.data.FamilyMember>> = _familyMembers.asStateFlow()

    // Onboarding Coach-Mark Tutorial State
    private val _isCoachMarkCompleted = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isCoachMarkCompleted())
    val isCoachMarkCompleted: StateFlow<Boolean> = _isCoachMarkCompleted.asStateFlow()

    fun completeCoachMark() {
        com.example.network.ApiClient.getSessionManager().saveCoachMarkCompleted(true)
        _isCoachMarkCompleted.value = true
    }

    fun resetCoachMark() {
        com.example.network.ApiClient.getSessionManager().saveCoachMarkCompleted(false)
        _isCoachMarkCompleted.value = false
    }

    // --- Conflict Resolution Strategy for Room DB & Firestore Sync ---
    private val _syncConflict = MutableStateFlow<com.example.data.SyncConflict?>(null)
    val syncConflict: StateFlow<com.example.data.SyncConflict?> = _syncConflict.asStateFlow()

    private val _syncStatusMessage = MutableStateFlow<String?>(null)
    val syncStatusMessage: StateFlow<String?> = _syncStatusMessage.asStateFlow()

    // --- Backup & Restore Room Database to/from Firestore Cloud as Encrypted JSON ---
    private val _isBackingUp = MutableStateFlow(false)
    val isBackingUp: StateFlow<Boolean> = _isBackingUp.asStateFlow()

    private val _backupStatusMessage = MutableStateFlow<String?>(null)
    val backupStatusMessage: StateFlow<String?> = _backupStatusMessage.asStateFlow()

    // --- Secure Local Encrypted JSON Backup for Personal Records ---
    private val _isLocalBackingUp = MutableStateFlow(false)
    val isLocalBackingUp: StateFlow<Boolean> = _isLocalBackingUp.asStateFlow()

    private val _localBackupStatusMessage = MutableStateFlow<String?>(null)
    val localBackupStatusMessage: StateFlow<String?> = _localBackupStatusMessage.asStateFlow()

    private val _lastLocalBackupTime = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getLastLocalBackupTime())
    val lastLocalBackupTime: StateFlow<Long> = _lastLocalBackupTime.asStateFlow()

    private val _isAutoLocalBackupEnabled = MutableStateFlow(com.example.network.ApiClient.getSessionManager().isAutoLocalBackupEnabled())
    val isAutoLocalBackupEnabled: StateFlow<Boolean> = _isAutoLocalBackupEnabled.asStateFlow()

    private val _lastLocalBackupFilePath = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getLastLocalBackupPath())
    val lastLocalBackupFilePath: StateFlow<String?> = _lastLocalBackupFilePath.asStateFlow()

    private val _lastLocalBackupFileSize = MutableStateFlow(com.example.network.ApiClient.getSessionManager().getLastLocalBackupSize())
    val lastLocalBackupFileSize: StateFlow<Long> = _lastLocalBackupFileSize.asStateFlow()

    private val _localBackupFiles = MutableStateFlow<List<File>>(emptyList())
    val localBackupFiles: StateFlow<List<File>> = _localBackupFiles.asStateFlow()

    // --- Payout & Payment Reception Configuration StateFlows ---
    private val _payoutConfig = MutableStateFlow(com.example.data.PayoutConfig())
    val payoutConfig: StateFlow<com.example.data.PayoutConfig> = _payoutConfig.asStateFlow()

    private val _receivedPayments = MutableStateFlow<List<com.example.data.ReceivedPaymentRecord>>(emptyList())
    val receivedPayments: StateFlow<List<com.example.data.ReceivedPaymentRecord>> = _receivedPayments.asStateFlow()

    private fun loadInitialPayoutConfig(): com.example.data.PayoutConfig {
        val sm = com.example.network.ApiClient.getSessionManager()
        return com.example.data.PayoutConfig(
            accountHolderName = sm.getPayoutAccountHolder(),
            iban = sm.getPayoutIban(),
            bicSwift = sm.getPayoutBic(),
            bankName = sm.getPayoutBankName(),
            stripeAccountId = sm.getPayoutStripeAcct(),
            stripePaymentLink = sm.getPayoutStripeLink(),
            paypalEmail = sm.getPayoutPaypalEmail(),
            paypalMeUsername = sm.getPayoutPaypalMe(),
            cryptoUsdtAddress = sm.getPayoutCryptoUsdt(),
            cryptoUsdtNetwork = sm.getPayoutCryptoUsdtNet(),
            cryptoBtcAddress = sm.getPayoutCryptoBtc(),
            cryptoEthAddress = sm.getPayoutCryptoEth(),
            defaultCurrency = sm.getPayoutCurrency(),
            organizationType = sm.getPayoutOrgType(),
            instantQrEnabled = sm.isPayoutQrEnabled(),
            autoIssueReceipt = sm.isPayoutAutoReceipt(),
            isConfigured = sm.isPayoutConfigured(),
            updatedAt = sm.getPayoutUpdatedAt()
        )
    }

    private fun loadInitialReceivedPayments(): List<com.example.data.ReceivedPaymentRecord> {
        val sm = com.example.network.ApiClient.getSessionManager()
        val json = sm.getReceivedPaymentsJson()
        if (json.isNotBlank()) {
            try {
                val moshi = com.squareup.moshi.Moshi.Builder().add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory()).build()
                val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, com.example.data.ReceivedPaymentRecord::class.java)
                val adapter = moshi.adapter<List<com.example.data.ReceivedPaymentRecord>>(type)
                val list = adapter.fromJson(json)
                if (!list.isNullOrEmpty()) return list
            } catch (e: Exception) {
                android.util.Log.w("EventViewModel", "Failed to parse received payments cache (${e.javaClass.simpleName})")
            }
        }
        return emptyList()
    }

    init {
        cachedCommunityPlaces = databaseReady
            .filterNotNull()
            .flatMapLatest { db -> db.cachedPlaceDao().getAllCachedPlaces() }
            .map { list -> list.map { it.toCommunityPlace() } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

        cachedDocuments = databaseReady
            .filterNotNull()
            .flatMapLatest { db -> db.documentDao().getAllDocuments() }
            .map { list -> list.map { it.decrypted(cryptoManager) } }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

        val uid = try { FirebaseAuth.getInstance().currentUser?.uid ?: "" } catch (e: Throwable) { "" }
        cachedUserProfile = databaseReady
            .filterNotNull()
            .flatMapLatest { db -> db.userProfileDao().getUserProfile(uid) }
            .map { entity -> entity?.decrypted(cryptoManager) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = null
            )

        communityPosts = databaseReady
            .filterNotNull()
            .flatMapLatest { db -> db.communityPostDao().getAllPosts() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

        activityLogs = databaseReady
            .filterNotNull()
            .flatMapLatest { db -> db.activityLogDao().getAllLogs() }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )

        // Move heavy native SQLCipher loading, KeyStore checks, disk scans, and JSON reflection off the main thread
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val database = AppDatabase.getDatabase(application)
                databaseDeferred.complete(database)
                databaseReady.value = database
            } catch (e: Throwable) {
                databaseDeferred.completeExceptionally(e)
                android.util.Log.e("EventViewModel", "Database initialization failed: ${e.javaClass.simpleName}", e)
            }
        }

        viewModelScope.launch(Dispatchers.IO) {
            val sessionManager = com.example.network.ApiClient.getSessionManager()
            _isDeviceCompromised.value = com.example.security.DeviceIntegrityChecker.isCompromised(application)
            if (_profileFullName.value == null) _profileFullName.value = sessionManager.getProfileFullName()
            if (_profileDob.value == null) _profileDob.value = sessionManager.getProfileDob()
            if (_profileResidency.value == null) _profileResidency.value = sessionManager.getProfileResidency()
            if (_profileCommunityAffiliation.value == null) _profileCommunityAffiliation.value = sessionManager.getProfileCommunityAffiliation()
            if (_profilePassportNumber.value == null) _profilePassportNumber.value = sessionManager.getPassportNumber()
            if (_profileLicenseNumber.value == null) _profileLicenseNumber.value = sessionManager.getLicenseNumber()
            if (_profileDocType.value == null) _profileDocType.value = sessionManager.getDocType()
            if (_profileDocNumber.value == null) _profileDocNumber.value = sessionManager.getDocNumber()
            if (_profileIssuingCountry.value == null) _profileIssuingCountry.value = sessionManager.getIssuingCountry()
            if (_profileExpiryDate.value == null) _profileExpiryDate.value = sessionManager.getExpiryDate()
            if (_profilePhotoBase64.value == null) {
                _profilePhotoBase64.value = sessionManager.getProfilePhotoBase64()
            }
            if (!_payoutConfig.value.isConfigured) {
                _payoutConfig.value = loadInitialPayoutConfig()
            }
            if (_receivedPayments.value.isEmpty()) {
                _receivedPayments.value = loadInitialReceivedPayments()
            }
            refreshLocalBackupList(application)
        }

        viewModelScope.launch {
            cachedUserProfile.collect { profile ->
                if (profile != null) {
                    if (profile.fullName.isNotEmpty() && _profileFullName.value.isNullOrEmpty()) {
                        _profileFullName.value = profile.fullName
                    }
                    if (profile.dob.isNotEmpty() && _profileDob.value.isNullOrEmpty()) {
                        _profileDob.value = profile.dob
                    }
                    if (profile.residency.isNotEmpty() && _profileResidency.value.isNullOrEmpty()) {
                        _profileResidency.value = profile.residency
                    }
                    if (profile.community.isNotEmpty() && _profileCommunityAffiliation.value.isNullOrEmpty()) {
                        _profileCommunityAffiliation.value = profile.community
                    }
                    if (profile.passportNumber.isNotEmpty() && _profilePassportNumber.value.isNullOrEmpty()) {
                        _profilePassportNumber.value = profile.passportNumber
                    }
                    if (profile.licenseNumber.isNotEmpty() && _profileLicenseNumber.value.isNullOrEmpty()) {
                        _profileLicenseNumber.value = profile.licenseNumber
                    }
                    if (profile.docType.isNotEmpty() && _profileDocType.value.isNullOrEmpty()) {
                        _profileDocType.value = profile.docType
                    }
                    if (profile.docNumber.isNotEmpty() && _profileDocNumber.value.isNullOrEmpty()) {
                        _profileDocNumber.value = profile.docNumber
                    }
                    if (profile.issuingCountry.isNotEmpty() && _profileIssuingCountry.value.isNullOrEmpty()) {
                        _profileIssuingCountry.value = profile.issuingCountry
                    }
                    if (profile.expiryDate.isNotEmpty() && _profileExpiryDate.value.isNullOrEmpty()) {
                        _profileExpiryDate.value = profile.expiryDate
                    }
                    if (profile.lastSyncTime > 0) {
                        _lastBackgroundSyncTime.value = profile.lastSyncTime
                    }
                }
            }
        }

        viewModelScope.launch {
            awaitDocumentDao().getAllDocuments().collect { docs ->
                val decryptedDocs = withContext(Dispatchers.Default) {
                    docs.map { it.decrypted(cryptoManager) }
                }
                if (decryptedDocs.isNotEmpty() || _userDocuments.value.isEmpty()) {
                    _userDocuments.value = decryptedDocs.map { doc ->
                        UserDocument(doc.id, doc.name, doc.url, doc.uploadedAt)
                    }
                }
            }
        }

        setupRealtimeIdentitySync()
        if (!_isBackgroundSyncEnabled.value) {
            setupRealtimeSecurityStatusListener()
        }
        try {
            val cm = application.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            if (cm != null) {
                val activeNetwork = cm.activeNetwork
                val capabilities = cm.getNetworkCapabilities(activeNetwork)
                _isOnline.value = capabilities?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true

                val request = android.net.NetworkRequest.Builder()
                    .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                cm.registerNetworkCallback(request, object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        _isOnline.value = true
                    }
                    override fun onLost(network: android.net.Network) {
                        _isOnline.value = false
                    }
                })
            }
        } catch (e: Throwable) {
            _isOnline.value = true
        }

        if (com.google.firebase.FirebaseApp.getApps(application).isNotEmpty()) {
            try {
                FirebaseAuth.getInstance().addAuthStateListener { auth ->
                    val currentUid = auth.currentUser?.uid
                    if (currentUid != null) {
                        if (activeSyncUid != currentUid) {
                            setupRealtimeIdentitySync()
                            if (!_isBackgroundSyncEnabled.value) {
                                setupRealtimeSecurityStatusListener()
                            }
                        }
                    } else {
                        stopRealtimeIdentitySync()
                        stopRealtimeSecurityStatusListener()
                    }
                }
            } catch (e: Throwable) {
                android.util.Log.w("EventViewModel", "Firebase auth listener registration skipped (${e.javaClass.simpleName})")
            }
        }

        // Seed and sync offline-first map places (mosques, halal spots, events) into Room
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val (savedLat, savedLng, _) = com.example.network.ApiClient.getSessionManager().getLastSolarLocation()
                val userLat = if (savedLat != 0.0) savedLat else com.example.data.CommunityMapRepository.DEFAULT_LAT
                val userLng = if (savedLng != 0.0) savedLng else com.example.data.CommunityMapRepository.DEFAULT_LNG
                val existingCount = awaitCachedPlaceDao().getPlaceCount()
                val currentEvents = awaitRepository().allEvents.first()
                if (existingCount == 0) {
                    communityMapRepository.syncPlacesWithCache(awaitCachedPlaceDao(), userLat, userLng, currentEvents)
                }
                _isMapPlacesCached.value = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.e("EventViewModel", "Offline places initialization error: ${e.message}")
            }
        }

        // Keep Room places cache synchronized with any event updates
        viewModelScope.launch(Dispatchers.IO) {
            try {
                awaitRepository().allEvents.collect { dbEvents ->
                    val (savedLat, savedLng, _) = com.example.network.ApiClient.getSessionManager().getLastSolarLocation()
                    val userLat = if (savedLat != 0.0) savedLat else com.example.data.CommunityMapRepository.DEFAULT_LAT
                    val userLng = if (savedLng != 0.0) savedLng else com.example.data.CommunityMapRepository.DEFAULT_LNG
                    communityMapRepository.syncPlacesWithCache(awaitCachedPlaceDao(), userLat, userLng, dbEvents)
                    _isMapPlacesCached.value = true
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                android.util.Log.e("EventViewModel", "Offline events sync error: ${e.message}")
            }
        }

        // Solar cycle background ticker (updates solar state and sunrise/sunset progression every 30 seconds)
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(30_000)
                refreshSolarState()
            }
        }
    }

    fun createCommunityPost(title: String, content: String, type: String, communityName: String) {
        val sessionManager = com.example.network.ApiClient.getSessionManager()
        val authorName = sessionManager.getProfileFullName()?.takeIf { it.isNotEmpty() } ?: "Admin"
        viewModelScope.launch {
            awaitCommunityPostDao().insertPost(
                com.example.data.CommunityPostEntity(
                    title = title,
                    content = content,
                    type = type,
                    timestamp = System.currentTimeMillis(),
                    authorName = authorName,
                    communityName = communityName
                )
            )
            logActivity("CREATE_POST", "Created post: $title in $communityName")
        }
    }

    fun deleteCommunityPost(postId: Int) {
        viewModelScope.launch {
            awaitCommunityPostDao().deletePost(postId)
            logActivity("DELETE_POST", "Deleted post ID: $postId")
        }
    }

    fun loadUserActivityLogs(force: Boolean = true) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        if (!force && lastLoadedActivityLogsUid == user.uid) {
            return
        }
        lastActivityLogDoc = null
        FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("activity_logs")
            .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(activityLogsPageSize)
            .get()
            .addOnSuccessListener { snapshot ->
                val logs = snapshot.documents.mapNotNull { doc ->
                    val id = doc.id
                    val timestamp = (doc.get("timestamp") as? Number)?.toLong() ?: 0L
                    val actionType = doc.getString("actionType") ?: doc.getString("action") ?: ""
                    val description = doc.getString("description") ?: doc.getString("details") ?: ""
                    val location = doc.getString("location") ?: "Lieu non spécifié"
                    FirestoreActivityLog(id, timestamp, actionType, description, location)
                }
                lastActivityLogDoc = snapshot.documents.lastOrNull()
                lastLoadedActivityLogsUid = user.uid
                _hasMoreActivityLogs.value = snapshot.size() >= activityLogsPageSize.toInt()
                _userActivityLogs.value = logs
            }
            .addOnFailureListener { e ->
                android.util.Log.w("EventViewModel", "Failed to load activity logs (${e.javaClass.simpleName})")
            }
    }

    fun loadMoreUserActivityLogs() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val cursor = lastActivityLogDoc ?: return
        if (!_hasMoreActivityLogs.value || isLoadingMoreActivityLogs) return
        isLoadingMoreActivityLogs = true
        val logsPath = "users/${user.uid}/activity_logs"
        FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("activity_logs")
            .orderBy("timestamp", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .startAfter(cursor)
            .limit(activityLogsPageSize)
            .get()
            .addOnSuccessListener { snapshot ->
                isLoadingMoreActivityLogs = false
                val nextLogs = snapshot.documents.mapNotNull { doc ->
                    val id = doc.id
                    val timestamp = (doc.get("timestamp") as? Number)?.toLong() ?: 0L
                    val actionType = doc.getString("actionType") ?: doc.getString("action") ?: ""
                    val description = doc.getString("description") ?: doc.getString("details") ?: ""
                    val location = doc.getString("location") ?: "Lieu non spécifié"
                    FirestoreActivityLog(id, timestamp, actionType, description, location)
                }
                lastActivityLogDoc = snapshot.documents.lastOrNull() ?: lastActivityLogDoc
                _hasMoreActivityLogs.value = snapshot.size() >= activityLogsPageSize.toInt()
                if (nextLogs.isNotEmpty()) {
                    _userActivityLogs.value = (_userActivityLogs.value + nextLogs).distinctBy { it.id }
                }
            }
            .addOnFailureListener { e ->
                isLoadingMoreActivityLogs = false
                com.example.utils.handleFirestoreError(e, com.example.utils.FirestoreOperationType.LIST, logsPath)
            }
    }

    private fun mapUserDoc(doc: com.google.firebase.firestore.DocumentSnapshot): com.example.data.UserDto {
        val uid = doc.id
        val fullName = doc.getString("fullName") ?: "Utilisateur"
        val isVerified = doc.getBoolean("isVerified") ?: false
        val membershipStatus = doc.getString("membershipStatus") ?: (if (isVerified) "VERIFIED" else "PENDING")
        val community = doc.getString("community") ?: ""
        val expiryDate = doc.getString("expiryDate") ?: ""
        val idNumber = doc.getString("idNumber") ?: "IDM-${uid.take(8).uppercase()}"
        val isSuspended = doc.getBoolean("isSuspended") ?: false
        return com.example.data.UserDto(
            uid = uid,
            fullName = fullName,
            isVerified = isVerified,
            membershipStatus = membershipStatus,
            community = community,
            expiryDate = expiryDate,
            idNumber = idNumber,
            isSuspended = isSuspended
        )
    }

    private fun verifyAdminClaim(onResult: (Boolean) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            onResult(false)
            return
        }
        user.getIdToken(false)
            .addOnSuccessListener { tokenResult ->
                val claims = tokenResult.claims
                val role = (claims["role"] as? String).orEmpty().uppercase()
                val isAdmin = claims["admin"] == true || role == "ADMIN" || role == "SUPER_ADMIN"
                onResult(isAdmin)
            }
            .addOnFailureListener {
                onResult(false)
            }
    }

    fun loadAllUsers(filterVerified: Boolean? = lastUserDocFilterVerified) {
        lastUserDocFilterVerified = filterVerified
        lastUserDoc = null
        verifyAdminClaim { isAdmin ->
            if (!isAdmin) {
                _usersList.value = emptyList()
                _hasMoreUsers.value = false
                return@verifyAdminClaim
            }
            var query: com.google.firebase.firestore.Query = FirebaseHelper.getFirestore(getApplication()).collection("users")
            if (filterVerified != null) {
                query = query.whereEqualTo("isVerified", filterVerified)
            }
            query.orderBy("fullName", com.google.firebase.firestore.Query.Direction.ASCENDING)
                .limit(usersPageSize)
                .get()
                .addOnSuccessListener { snapshot ->
                    val users = snapshot.documents.map(::mapUserDoc)
                    lastUserDoc = snapshot.documents.lastOrNull()
                    _hasMoreUsers.value = snapshot.size() >= usersPageSize.toInt()
                    _usersList.value = users
                }
                .addOnFailureListener { e ->
                    android.util.Log.w("EventViewModel", "Failed to load users page (${e.javaClass.simpleName})")
                    _hasMoreUsers.value = false
                }
        }
    }

    fun loadMoreUsers() {
        val cursor = lastUserDoc ?: return
        if (!_hasMoreUsers.value || isLoadingMoreUsers) return
        isLoadingMoreUsers = true
        verifyAdminClaim { isAdmin ->
            if (!isAdmin) {
                isLoadingMoreUsers = false
                _hasMoreUsers.value = false
                return@verifyAdminClaim
            }
            var query: com.google.firebase.firestore.Query = FirebaseHelper.getFirestore(getApplication()).collection("users")
            lastUserDocFilterVerified?.let { verified ->
                query = query.whereEqualTo("isVerified", verified)
            }
            query.orderBy("fullName", com.google.firebase.firestore.Query.Direction.ASCENDING)
                .startAfter(cursor)
                .limit(usersPageSize)
                .get()
                .addOnSuccessListener { snapshot ->
                    isLoadingMoreUsers = false
                    val nextUsers = snapshot.documents.map(::mapUserDoc)
                    lastUserDoc = snapshot.documents.lastOrNull() ?: lastUserDoc
                    _hasMoreUsers.value = snapshot.size() >= usersPageSize.toInt()
                    if (nextUsers.isNotEmpty()) {
                        _usersList.value = (_usersList.value + nextUsers).distinctBy { it.uid }
                    }
                }
                .addOnFailureListener { e ->
                    isLoadingMoreUsers = false
                    com.example.utils.handleFirestoreError(e, com.example.utils.FirestoreOperationType.LIST, "users")
                }
        }
    }

    fun toggleUserVerification(uid: String, currentStatus: Boolean) {
        verifyAdminClaim { isAdmin ->
            if (!isAdmin) {
                android.util.Log.w("EventViewModel", "Blocked non-admin toggleUserVerification attempt.")
                return@verifyAdminClaim
            }
            val newStatus = !currentStatus
            val membershipStatus = if (newStatus) "VERIFIED" else "UNVERIFIED"
            val data = mapOf(
                "isVerified" to newStatus,
                "membershipStatus" to membershipStatus,
                "verificationStatus" to (if (newStatus) "VERIFIED" else "UNVERIFIED")
            )
            val db = FirebaseHelper.getFirestore(getApplication())
            val batch = db.batch()
            batch.set(
                db.collection("users").document(uid),
                data,
                com.google.firebase.firestore.SetOptions.merge()
            )
            val logEntry = stageBatchedActivityLog(
                db = db,
                batch = batch,
                actionType = "ADMIN_TOGGLE_VERIFICATION",
                description = "Updated verification for $uid to $newStatus"
            )
            batch.commit()
                .addOnSuccessListener {
                    // Update matching row in place instead of re-reading the entire users page.
                    _usersList.value = _usersList.value.map { user ->
                        if (user.uid == uid) user.copy(isVerified = newStatus, membershipStatus = membershipStatus) else user
                    }
                    persistLocalActivityLog(logEntry)
                }
                .addOnFailureListener { e ->
                    android.util.Log.w("EventViewModel", "Admin verification update rejected (${e.javaClass.simpleName})")
                }
        }
    }

    fun toggleUserSuspension(uid: String, currentSuspension: Boolean) {
        verifyAdminClaim { isAdmin ->
            if (!isAdmin) {
                android.util.Log.w("EventViewModel", "Blocked non-admin toggleUserSuspension attempt.")
                return@verifyAdminClaim
            }
            val newSuspension = !currentSuspension
            val data = mutableMapOf<String, Any>(
                "isSuspended" to newSuspension,
                "status" to if (newSuspension) "REVOKED" else "ACTIVE",
                "accountStatus" to if (newSuspension) "REVOKED" else "ACTIVE",
                "verificationStatus" to if (newSuspension) "SUSPENDED" else "UNVERIFIED",
                "membershipStatus" to if (newSuspension) "SUSPENDED" else "UNVERIFIED",
                "isVerified" to false
            )
            val db = FirebaseHelper.getFirestore(getApplication())
            val batch = db.batch()
            batch.set(
                db.collection("users").document(uid),
                data,
                com.google.firebase.firestore.SetOptions.merge()
            )
            val logEntry = stageBatchedActivityLog(
                db = db,
                batch = batch,
                actionType = "ADMIN_TOGGLE_SUSPENSION",
                description = "Updated suspension for $uid to $newSuspension"
            )
            batch.commit()
                .addOnSuccessListener {
                    _usersList.value = _usersList.value.map { user ->
                        if (user.uid == uid) {
                            user.copy(
                                isSuspended = newSuspension,
                                isVerified = false,
                                membershipStatus = if (newSuspension) "SUSPENDED" else "UNVERIFIED"
                            )
                        } else {
                            user
                        }
                    }
                    val currentUser = FirebaseAuth.getInstance().currentUser
                    if (currentUser != null && currentUser.uid == uid) {
                        _isAccountSuspended.value = newSuspension
                        com.example.network.ApiClient.getSessionManager().saveAccountSuspended(newSuspension)
                        if (newSuspension) {
                            _verificationStatus.value = "SUSPENDED"
                            _isUserVerified.value = false
                            com.example.network.ApiClient.getSessionManager().setVerifiedStatus(false)
                            com.example.network.ApiClient.getSessionManager().saveVerificationStatus("SUSPENDED")
                        }
                    }
                    persistLocalActivityLog(logEntry)
                }
                .addOnFailureListener { e ->
                    android.util.Log.w("EventViewModel", "Admin suspension update rejected (${e.javaClass.simpleName})")
                }
        }
    }

    fun updateUserIdNumber(uid: String, newIdNumber: String) {
        verifyAdminClaim { isAdmin ->
            if (!isAdmin) {
                android.util.Log.w("EventViewModel", "Blocked non-admin updateUserIdNumber attempt.")
                return@verifyAdminClaim
            }
            val data = mapOf(
                "idNumber" to newIdNumber
            )
            val db = FirebaseHelper.getFirestore(getApplication())
            val batch = db.batch()
            batch.set(
                db.collection("users").document(uid),
                data,
                com.google.firebase.firestore.SetOptions.merge()
            )
            val logEntry = stageBatchedActivityLog(
                db = db,
                batch = batch,
                actionType = "ADMIN_UPDATE_ID_NUMBER",
                description = "Updated ID number for $uid to $newIdNumber"
            )
            batch.commit()
                .addOnSuccessListener {
                    _usersList.value = _usersList.value.map { user ->
                        if (user.uid == uid) user.copy(idNumber = newIdNumber) else user
                    }
                    persistLocalActivityLog(logEntry)
                }
                .addOnFailureListener { e ->
                    android.util.Log.w("EventViewModel", "Admin ID number update rejected (${e.javaClass.simpleName})")
                }
        }
    }

    private fun stageBatchedActivityLog(
        db: com.google.firebase.firestore.FirebaseFirestore,
        batch: com.google.firebase.firestore.WriteBatch,
        actionType: String,
        description: String,
        location: String = "Lieu non spécifié"
    ): FirestoreActivityLog {
        val ts = System.currentTimeMillis()
        val safeAction = actionType.take(100)
        val safeDescription = description.take(1000)
        val safeLocation = location.take(200)
        val user = FirebaseAuth.getInstance().currentUser
        val docId = if (user != null) {
            val logRef = db.collection("users").document(user.uid)
                .collection("activity_logs").document()
            val payload = hashMapOf<String, Any>(
                "timestamp" to ts,
                "serverTimestamp" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                "actionType" to safeAction,
                "description" to safeDescription,
                "location" to safeLocation
            )
            batch.set(logRef, payload)
            logRef.id
        } else {
            "local_$ts"
        }
        return FirestoreActivityLog(docId, ts, safeAction, safeDescription, safeLocation)
    }

    private fun persistLocalActivityLog(entry: FirestoreActivityLog) {
        viewModelScope.launch {
            awaitActivityLogDao().insertLog(
                com.example.data.ActivityLogEntity(
                    timestamp = entry.timestamp,
                    actionType = entry.actionType,
                    description = entry.description,
                    location = entry.location
                )
            )
        }
        if (!entry.id.startsWith("local_")) {
            _userActivityLogs.value = listOf(entry) + _userActivityLogs.value.filterNot { it.id == entry.id }
        }
    }

    fun logActivity(actionType: String, description: String, location: String = "Lieu non spécifié") {
        viewModelScope.launch {
            val ts = System.currentTimeMillis()
            val safeAction = actionType.take(100)
            val safeDescription = description.take(1000)
            val safeLocation = location.take(200)
            awaitActivityLogDao().insertLog(
                com.example.data.ActivityLogEntity(
                    timestamp = ts,
                    actionType = safeAction,
                    description = safeDescription,
                    location = safeLocation
                )
            )

            val user = FirebaseAuth.getInstance().currentUser
            if (user != null) {
                val data = hashMapOf<String, Any>(
                    "timestamp" to ts,
                    "serverTimestamp" to com.google.firebase.firestore.FieldValue.serverTimestamp(),
                    "actionType" to safeAction,
                    "description" to safeDescription,
                    "location" to safeLocation
                )
                FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
                    .collection("activity_logs").add(data)
                    .addOnSuccessListener { docRef ->
                        // Update in-memory list directly instead of re-reading the whole subcollection
                        val newEntry = FirestoreActivityLog(docRef.id, ts, safeAction, safeDescription, safeLocation)
                        _userActivityLogs.value = listOf(newEntry) + _userActivityLogs.value.filterNot { it.id == docRef.id }
                    }
                    .addOnFailureListener { e ->
                        android.util.Log.w("EventViewModel", "Failed to persist activity log (${e.javaClass.simpleName})")
                    }
            }
        }
    }



    fun setBackgroundSyncEnabled(enabled: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveBackgroundSyncEnabled(enabled)
        _isBackgroundSyncEnabled.value = enabled
        if (enabled) {
            setupRealtimeIdentitySync()
        } else {
            stopRealtimeIdentitySync()
        }
    }

    fun stopRealtimeSecurityStatusListener() {
        securityStatusListenerRegistration?.remove()
        securityStatusListenerRegistration = null
    }

    fun setupRealtimeSecurityStatusListener() {
        if (com.google.firebase.FirebaseApp.getApps(getApplication()).isEmpty()) return
        val user = FirebaseAuth.getInstance().currentUser ?: return
        // Avoid attaching a duplicate listener when the consolidated users/{uid} sync listener is already active
        if (userDocListenerRegistration != null && activeSyncUid == user.uid) return
        securityStatusListenerRegistration?.remove()
        securityStatusListenerRegistration = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null || snapshot == null || !snapshot.exists()) return@addSnapshotListener
                
                val statusStr = snapshot.getString("status")?.trim() ?: ""
                val accountStatusStr = snapshot.getString("accountStatus")?.trim() ?: ""
                val verificationStatusStr = snapshot.getString("verificationStatus")?.trim() ?: ""
                val membershipStatusStr = snapshot.getString("membershipStatus")?.trim() ?: ""
                val isSuspendedDoc = snapshot.getBoolean("isSuspended") ?: false

                val isRevokedOrSuspended = isSuspendedDoc ||
                    statusStr.equals("revoked", ignoreCase = true) ||
                    statusStr.equals("suspended", ignoreCase = true) ||
                    statusStr.equals("révoqué", ignoreCase = true) ||
                    statusStr.equals("suspendu", ignoreCase = true) ||
                    accountStatusStr.equals("revoked", ignoreCase = true) ||
                    accountStatusStr.equals("suspended", ignoreCase = true) ||
                    accountStatusStr.equals("révoqué", ignoreCase = true) ||
                    accountStatusStr.equals("suspendu", ignoreCase = true) ||
                    verificationStatusStr.equals("SUSPENDED", ignoreCase = true) ||
                    verificationStatusStr.equals("REVOKED", ignoreCase = true) ||
                    verificationStatusStr.equals("RÉVOQUÉ", ignoreCase = true) ||
                    verificationStatusStr.equals("SUSPENDU", ignoreCase = true) ||
                    membershipStatusStr.equals("SUSPENDED", ignoreCase = true) ||
                    membershipStatusStr.equals("REVOKED", ignoreCase = true) ||
                    membershipStatusStr.equals("RÉVOQUÉ", ignoreCase = true) ||
                    membershipStatusStr.equals("SUSPENDU", ignoreCase = true)

                _isAccountSuspended.value = isRevokedOrSuspended
                com.example.network.ApiClient.getSessionManager().saveAccountSuspended(isRevokedOrSuspended)

                if (isRevokedOrSuspended) {
                    _isUserVerified.value = false
                    _verificationStatus.value = "SUSPENDED"
                    com.example.network.ApiClient.getSessionManager().setVerifiedStatus(false)
                    com.example.network.ApiClient.getSessionManager().saveVerificationStatus("SUSPENDED")
                } else if (_verificationStatus.value == "SUSPENDED" || _verificationStatus.value == "REVOKED") {
                    // Account was restored
                    val restoredStatus = if (verificationStatusStr.isNotEmpty() && !verificationStatusStr.equals("SUSPENDED", true)) {
                        verificationStatusStr
                    } else if (membershipStatusStr.isNotEmpty() && !membershipStatusStr.equals("SUSPENDED", true)) {
                        membershipStatusStr
                    } else "UNVERIFIED"
                    _verificationStatus.value = restoredStatus
                    com.example.network.ApiClient.getSessionManager().saveVerificationStatus(restoredStatus)
                    val isVer = snapshot.getBoolean("isVerified") ?: (restoredStatus.contains("Vérifié", ignoreCase = true) || restoredStatus.contains("Emerald", ignoreCase = true))
                    _isUserVerified.value = isVer
                    com.example.network.ApiClient.getSessionManager().setVerifiedStatus(isVer)
                }
            }
    }

    fun stopRealtimeIdentitySync() {
        userDocListenerRegistration?.remove()
        userDocListenerRegistration = null
        privateIdentityListenerRegistration?.remove()
        privateIdentityListenerRegistration = null
        privacySettingsListenerRegistration?.remove()
        privacySettingsListenerRegistration = null
        notificationSettingsListenerRegistration?.remove()
        notificationSettingsListenerRegistration = null
        userDocsListenerRegistration?.remove()
        userDocsListenerRegistration = null
        familyMembersListenerRegistration?.remove()
        familyMembersListenerRegistration = null
        privacySaveJob?.cancel()
        privacySaveJob = null
        activeSyncUid = null
        lastActivityLogDoc = null
        lastLoadedActivityLogsUid = null
        lastUserDoc = null
        lastUserDocFilterVerified = null
        lastDocumentDoc = null
        lastFamilyMemberDoc = null
        lastSubscriptionDoc = null
        lastLoadedSubscriptionsUid = null
        lastFirstPageDocumentIds = emptySet()
        lastFirstPageFamilyIds = emptySet()
        hasLoadedExtraDocumentsPage = false
        hasLoadedExtraFamilyPage = false
        isLoadingMoreActivityLogs = false
        isLoadingMoreUsers = false
        isLoadingMoreDocuments = false
        isLoadingMoreFamilyMembers = false
        isLoadingMoreSubscriptions = false
        _hasMoreActivityLogs.value = false
        _hasMoreUsers.value = false
        _hasMoreDocuments.value = false
        _hasMoreFamilyMembers.value = false
        _hasMoreSubscriptions.value = false
        _isRealtimeSyncActive.value = false
    }

    fun setupRealtimeIdentitySync(force: Boolean = false) {
        if (!_isBackgroundSyncEnabled.value) return
        if (com.google.firebase.FirebaseApp.getApps(getApplication()).isEmpty()) return
        val user = FirebaseAuth.getInstance().currentUser ?: run {
            com.example.ads.AdsManager.updateSubscriptionSnapshot(
                com.example.ads.SubscriptionSnapshot(
                    verificationState = com.example.ads.SubscriptionVerificationState.GUEST,
                    isAuthenticated = false
                )
            )
            return
        }
        val coreListenersActive = activeSyncUid == user.uid &&
            userDocListenerRegistration != null &&
            privateIdentityListenerRegistration != null &&
            privacySettingsListenerRegistration != null &&
            notificationSettingsListenerRegistration != null &&
            userDocsListenerRegistration != null
        if (!force && coreListenersActive) {
            return
        }
        // Consolidate onto one users/{uid} listener when full sync is active
        stopRealtimeSecurityStatusListener()
        activeSyncUid = user.uid

        // Keep ads suppressed while authoritative Firestore subscription state is loading.
        com.example.ads.AdsManager.updateSubscriptionSnapshot(
            com.example.ads.SubscriptionSnapshot(
                verificationState = com.example.ads.SubscriptionVerificationState.VERIFYING,
                isAuthenticated = true
            )
        )

        // 1. Listen to Public Profile (users/{uid})
        userDocListenerRegistration?.remove()
        userDocListenerRegistration = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    com.example.utils.handleFirestoreError(error, com.example.utils.FirestoreOperationType.GET, "users/${user.uid}")
                    com.example.ads.AdsManager.updateSubscriptionSnapshot(
                        com.example.ads.SubscriptionSnapshot(
                            verificationState = com.example.ads.SubscriptionVerificationState.ERROR,
                            isAuthenticated = true
                        )
                    )
                    return@addSnapshotListener
                }
                if (snapshot == null || !snapshot.exists()) {
                    com.example.ads.AdsManager.updateSubscriptionSnapshot(
                        com.example.ads.SubscriptionSnapshot(
                            verificationState = com.example.ads.SubscriptionVerificationState.VERIFIED,
                            tier = "STANDARD",
                            status = "STANDARD",
                            isAuthenticated = true,
                            serverSyncedAtMs = System.currentTimeMillis()
                        )
                    )
                    return@addSnapshotListener
                }
                triggerCardSyncPulse()
                val sessionManager = com.example.network.ApiClient.getSessionManager()
                
                val isSuspendedDoc = snapshot.getBoolean("isSuspended") ?: false
                val membershipStatusStr = snapshot.getString("membershipStatus") ?: ""
                val verificationStatusStr = snapshot.getString("verificationStatus") ?: ""
                val statusStr = snapshot.getString("status") ?: ""
                val accountStatusStr = snapshot.getString("accountStatus") ?: ""

                val isRevokedOrSuspended = isSuspendedDoc || 
                    membershipStatusStr.equals("SUSPENDED", ignoreCase = true) || 
                    membershipStatusStr.equals("REVOKED", ignoreCase = true) ||
                    verificationStatusStr.equals("SUSPENDED", ignoreCase = true) ||
                    verificationStatusStr.equals("REVOKED", ignoreCase = true) ||
                    statusStr.equals("REVOKED", ignoreCase = true) ||
                    statusStr.equals("SUSPENDED", ignoreCase = true) ||
                    accountStatusStr.equals("REVOKED", ignoreCase = true) ||
                    accountStatusStr.equals("SUSPENDED", ignoreCase = true)

                _isAccountSuspended.value = isRevokedOrSuspended
                com.example.network.ApiClient.getSessionManager().saveAccountSuspended(isRevokedOrSuspended)

                if (isRevokedOrSuspended) {
                    _isUserVerified.value = false
                    _verificationStatus.value = "SUSPENDED"
                    com.example.network.ApiClient.getSessionManager().setVerifiedStatus(false)
                    com.example.network.ApiClient.getSessionManager().saveVerificationStatus("SUSPENDED")
                }

                val publicProfile = snapshot.toObject(com.example.data.PublicProfile::class.java)?.let {
                    if (it.uid.isBlank()) it.copy(uid = snapshot.id) else it
                }
                publicProfile?.let {
                    if (it.fullName.isNotEmpty() && it.fullName != _profileFullName.value) {
                        _profileFullName.value = it.fullName
                        com.example.network.ApiClient.getSessionManager().saveProfileFullName(it.fullName)
                    }
                    if (it.community.isNotEmpty() && it.community != _profileCommunityAffiliation.value) {
                        _profileCommunityAffiliation.value = it.community
                        com.example.network.ApiClient.getSessionManager().saveProfileCommunityAffiliation(it.community)
                    }
                    if (!isRevokedOrSuspended && it.membershipStatus.isNotEmpty() && it.membershipStatus != _verificationStatus.value &&
                        !membershipStatusStr.equals("ACTIVE", ignoreCase = true)
                    ) {
                        val isVerifiedSnap = it.membershipStatus == "VERIFIED"
                        _verificationStatus.value = it.membershipStatus
                        _isUserVerified.value = isVerifiedSnap
                        sessionManager.saveVerificationStatus(it.membershipStatus)
                        sessionManager.setVerifiedStatus(isVerifiedSnap)
                    }

                    viewModelScope.launch {
                        val existing = awaitUserProfileDao().getUserProfileSync(user.uid)?.decrypted(cryptoManager)
                        val updatedProfile = com.example.data.UserProfileEntity(
                            uid = user.uid,
                            fullName = it.fullName.ifEmpty { existing?.fullName ?: "" },
                            avatarUrl = (it.avatarUrl ?: "").ifEmpty { existing?.avatarUrl ?: "" },
                            membershipStatus = if (isRevokedOrSuspended) "SUSPENDED" else it.membershipStatus.ifEmpty { existing?.membershipStatus ?: "Non Vérifié" },
                            isVerified = if (isRevokedOrSuspended) false else it.isVerified,
                            community = it.community.ifEmpty { existing?.community ?: "" },
                            expiryDate = it.expiryDate.ifEmpty { existing?.expiryDate ?: "" },
                            dob = existing?.dob ?: "",
                            residency = existing?.residency ?: "",
                            passportNumber = existing?.passportNumber ?: "",
                            licenseNumber = existing?.licenseNumber ?: "",
                            docType = existing?.docType ?: "",
                            docNumber = existing?.docNumber ?: "",
                            issuingCountry = existing?.issuingCountry ?: "",
                            idNumber = it.idNumber.ifEmpty { existing?.idNumber?.takeIf { id -> id.isNotBlank() } ?: "IDM-${user.uid.take(8).uppercase()}" },
                            lastSyncTime = existing?.lastSyncTime ?: 0L
                        )
                        if (existing == null || updatedProfile != existing) {
                            awaitUserProfileDao().insertUserProfile(
                                updatedProfile.copy(lastSyncTime = System.currentTimeMillis()).encrypted(cryptoManager)
                            )
                        }
                    }
                }

                val hasPaid = snapshot.getBoolean("hasPaidForPdf") ?: false
                if (hasPaid) {
                    com.example.network.ApiClient.getSessionManager().saveHasPaidForPdf(true)
                    _hasPaidForPdf.value = true
                }

                // Real-time Cloud Function / Webhook Subscription Synchronization
                val tierFromDoc = snapshot.getString("membershipTier")
                val cycleFromDoc = snapshot.getString("membershipCycle")
                val expiryTimestampFromDoc = (snapshot.get("membershipExpiry") as? Number)?.toLong()
                val autoRenewFromDoc = snapshot.getBoolean("membershipAutoRenew")
                val paymentMethodFromDoc = snapshot.getString("lastPaymentMethod") ?: snapshot.getString("paymentMethod")
                val stripeSubId = snapshot.getString("stripeSubscriptionId")
                val paypalSubId = snapshot.getString("paypalSubscriptionId")

                if (!tierFromDoc.isNullOrEmpty()) {
                    _membershipTier.value = tierFromDoc
                    sessionManager.saveMembershipTier(tierFromDoc)
                }

                if (!cycleFromDoc.isNullOrEmpty()) {
                    _membershipBillingCycle.value = cycleFromDoc
                    sessionManager.saveMembershipBillingCycle(cycleFromDoc)
                }

                if (expiryTimestampFromDoc != null && expiryTimestampFromDoc > 0) {
                    _membershipExpiryTimestamp.value = expiryTimestampFromDoc
                    sessionManager.saveMembershipExpiryTimestamp(expiryTimestampFromDoc)
                }

                if (autoRenewFromDoc != null) {
                    _membershipAutoRenew.value = autoRenewFromDoc
                    sessionManager.saveMembershipAutoRenew(autoRenewFromDoc)
                }

                if (!paymentMethodFromDoc.isNullOrEmpty()) {
                    sessionManager.saveLastPaymentMethod(paymentMethodFromDoc)
                }

                if (!stripeSubId.isNullOrEmpty()) {
                    sessionManager.saveStripeSubscriptionId(stripeSubId)
                }

                if (!paypalSubId.isNullOrEmpty()) {
                    sessionManager.savePaypalSubscriptionId(paypalSubId)
                }

                // Determine active vs expired state in real time from authoritative Firestore fields
                val nowTime = System.currentTimeMillis()
                val normalizedTier = com.example.ads.AdsEligibilityManager.normalizeTier(tierFromDoc)
                val normalizedRawStatus = com.example.ads.AdsEligibilityManager.normalizeStatus(membershipStatusStr)
                val authoritativeExpiry = expiryTimestampFromDoc ?: 0L
                val isTierExpired = authoritativeExpiry in 1..nowTime &&
                    (normalizedTier != "STANDARD" || normalizedRawStatus == "EXPIRED")

                val resolvedStatus = when {
                    isRevokedOrSuspended -> "SUSPENDED"
                    normalizedRawStatus == "PAST_DUE" -> "PAST_DUE"
                    normalizedRawStatus == "PENDING" -> "PENDING"
                    isTierExpired || normalizedRawStatus == "EXPIRED" -> "EXPIRED"
                    normalizedRawStatus == "CANCELED" -> "CANCELED"
                    (normalizedTier == "EMERALD" || normalizedTier == "WAQF_PATRON" || normalizedRawStatus == "ACTIVE") && !isTierExpired -> "ACTIVE"
                    else -> "STANDARD"
                }

                _membershipStatus.value = resolvedStatus
                sessionManager.saveMembershipStatus(resolvedStatus)

                com.example.ads.AdsManager.updateSubscriptionSnapshot(
                    com.example.ads.SubscriptionSnapshot(
                        verificationState = com.example.ads.SubscriptionVerificationState.VERIFIED,
                        tier = normalizedTier,
                        status = resolvedStatus,
                        expiryTimestampMs = authoritativeExpiry,
                        autoRenew = autoRenewFromDoc ?: false,
                        isAuthenticated = true,
                        isAccountSuspended = isRevokedOrSuspended,
                        serverSyncedAtMs = nowTime
                    )
                )

                if (resolvedStatus == "ACTIVE") {
                    _isUserVerified.value = true
                    _verificationStatus.value = "VERIFIED_PREMIUM"
                    sessionManager.setVerifiedStatus(true)
                    sessionManager.saveVerificationStatus("VERIFIED_PREMIUM")
                } else if (resolvedStatus == "EXPIRED") {
                    _isUserVerified.value = false
                    _verificationStatus.value = "EXPIRED"
                    sessionManager.setVerifiedStatus(false)
                    sessionManager.saveVerificationStatus("EXPIRED")
                }

                val now = System.currentTimeMillis()
                com.example.network.ApiClient.getSessionManager().saveLastSyncTime(now)
                _lastBackgroundSyncTime.value = now
                _isRealtimeSyncActive.value = true
            }

        // 2. Listen to Private Identity (users/{uid}/private_profile/identity)
        privateIdentityListenerRegistration?.remove()
        privateIdentityListenerRegistration = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("private_profile").document("identity")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    com.example.utils.handleFirestoreError(error, com.example.utils.FirestoreOperationType.GET, "users/${user.uid}/private_profile/identity")
                    return@addSnapshotListener
                }
                if (snapshot == null || !snapshot.exists()) return@addSnapshotListener
                triggerCardSyncPulse()
                val privateIdentity = snapshot.toObject(com.example.data.PrivateIdentity::class.java)?.decrypted(cryptoManager)
                privateIdentity?.let {
                    if (it.dob.isNotEmpty() && it.dob != _profileDob.value) {
                        _profileDob.value = it.dob
                        com.example.network.ApiClient.getSessionManager().saveProfileDob(it.dob)
                    }
                    if (it.residency.isNotEmpty() && it.residency != _profileResidency.value) {
                        _profileResidency.value = it.residency
                        com.example.network.ApiClient.getSessionManager().saveProfileResidency(it.residency)
                    }
                    if (it.passportNumber.isNotEmpty()) {
                        _profilePassportNumber.value = it.passportNumber
                        com.example.network.ApiClient.getSessionManager().savePassportNumber(it.passportNumber)
                    }
                    if (it.licenseNumber.isNotEmpty()) {
                        _profileLicenseNumber.value = it.licenseNumber
                        com.example.network.ApiClient.getSessionManager().saveLicenseNumber(it.licenseNumber)
                    }
                    if (it.docType.isNotEmpty()) {
                        _profileDocType.value = it.docType
                        com.example.network.ApiClient.getSessionManager().saveDocType(it.docType)
                    }
                    if (it.docNumber.isNotEmpty()) {
                        _profileDocNumber.value = it.docNumber
                        com.example.network.ApiClient.getSessionManager().saveDocNumber(it.docNumber)
                    }
                    if (it.issuingCountry.isNotEmpty()) {
                        _profileIssuingCountry.value = it.issuingCountry
                        com.example.network.ApiClient.getSessionManager().saveIssuingCountry(it.issuingCountry)
                    }
                    if (it.expiryDate.isNotEmpty()) {
                        _profileExpiryDate.value = it.expiryDate
                        com.example.network.ApiClient.getSessionManager().saveExpiryDate(it.expiryDate)
                    }

                    viewModelScope.launch {
                        val existing = awaitUserProfileDao().getUserProfileSync(user.uid)?.decrypted(cryptoManager)
                        if (existing != null) {
                            val updatedProfile = existing.copy(
                                dob = it.dob,
                                residency = it.residency,
                                passportNumber = it.passportNumber,
                                licenseNumber = it.licenseNumber,
                                docType = it.docType,
                                docNumber = it.docNumber,
                                issuingCountry = it.issuingCountry,
                                expiryDate = if (it.expiryDate.isNotEmpty()) it.expiryDate else existing.expiryDate
                            )
                            if (updatedProfile != existing) {
                                awaitUserProfileDao().insertUserProfile(
                                    updatedProfile.copy(lastSyncTime = System.currentTimeMillis()).encrypted(cryptoManager)
                                )
                            }
                        }
                    }
                }

                val now = System.currentTimeMillis()
                com.example.network.ApiClient.getSessionManager().saveLastSyncTime(now)
                _lastBackgroundSyncTime.value = now
            }

        // 3. Listen to Privacy Settings (users/{uid}/settings/privacy)
        privacySettingsListenerRegistration?.remove()
        privacySettingsListenerRegistration = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("settings").document("privacy")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    com.example.utils.handleFirestoreError(error, com.example.utils.FirestoreOperationType.GET, "users/${user.uid}/settings/privacy")
                    return@addSnapshotListener
                }
                if (snapshot == null || !snapshot.exists()) return@addSnapshotListener
                triggerCardSyncPulse()
                snapshot.getString("profileVisibility")?.let {
                    _profileVisibility.value = it
                    com.example.network.ApiClient.getSessionManager().saveProfileVisibility(it)
                }
                snapshot.getBoolean("showEmail")?.let {
                    _showEmail.value = it
                    com.example.network.ApiClient.getSessionManager().saveShowEmail(it)
                }
                snapshot.getBoolean("shareLocation")?.let {
                    _shareLocation.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareLocation(it)
                }
                snapshot.getBoolean("shareData")?.let {
                    _shareData.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareData(it)
                }
                snapshot.getBoolean("allowNotifications")?.let {
                    _allowNotifications.value = it
                    com.example.network.ApiClient.getSessionManager().saveAllowNotifications(it)
                }
                snapshot.getBoolean("shareLinkDob")?.let {
                    _shareLinkDob.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareLinkDob(it)
                }
                snapshot.getBoolean("shareLinkResidency")?.let {
                    _shareLinkResidency.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareLinkResidency(it)
                }
                snapshot.getBoolean("shareLinkCommunity")?.let {
                    _shareLinkCommunity.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareLinkCommunity(it)
                }
                snapshot.getBoolean("shareLinkStatus")?.let {
                    _shareLinkStatus.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareLinkStatus(it)
                }
                snapshot.getBoolean("shareLinkFullName")?.let {
                    _shareLinkFullName.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareLinkFullName(it)
                }
                snapshot.getBoolean("shareLinkPhoto")?.let {
                    _shareLinkPhoto.value = it
                    com.example.network.ApiClient.getSessionManager().saveShareLinkPhoto(it)
                }

                val now = System.currentTimeMillis()
                com.example.network.ApiClient.getSessionManager().saveLastSyncTime(now)
                _lastBackgroundSyncTime.value = now
            }

        // 3b. Listen to Push Notification Settings (users/{uid}/settings/notifications)
        notificationSettingsListenerRegistration?.remove()
        notificationSettingsListenerRegistration = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("settings").document("notifications")
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    com.example.utils.handleFirestoreError(error, com.example.utils.FirestoreOperationType.GET, "users/${user.uid}/settings/notifications")
                    return@addSnapshotListener
                }
                if (snapshot == null || !snapshot.exists()) return@addSnapshotListener
                val session = com.example.network.ApiClient.getSessionManager()
                snapshot.getBoolean("prayerPushEnabled")?.let {
                    _prayerPushEnabled.value = it
                    session.savePrayerPushEnabled(it)
                }
                snapshot.getBoolean("securityAlertsPushEnabled")?.let {
                    _securityAlertsPushEnabled.value = it
                    session.saveSecurityAlertsPushEnabled(it)
                }
                (snapshot.get("prePrayerReminderMinutes") as? Number)?.toInt()?.let {
                    val safeMin = it.coerceIn(0, 120)
                    _prePrayerReminderMinutes.value = safeMin
                    session.savePrePrayerReminderMinutes(safeMin)
                }
                (snapshot.get("prayerCalculationMethod") as? Number)?.toInt()?.let {
                    val safeMethod = it.coerceIn(0, 99)
                    _prayerCalculationMethod.value = safeMethod
                    session.savePrayerCalculationMethod(safeMethod)
                }
            }

        // 4. Listen to Documents (users/{uid}/documents) — bounded and ordered
        userDocsListenerRegistration?.remove()
        userDocsListenerRegistration = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("documents")
            .orderBy("uploadedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(documentsPageSize)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    com.example.utils.handleFirestoreError(error, com.example.utils.FirestoreOperationType.LIST, "users/${user.uid}/documents")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                triggerCardSyncPulse()
                val docMeta = snapshot.documents.map { doc ->
                    val id = doc.id
                    val rawName = doc.getString("name")
                    val rawUrl = doc.getString("url")
                    val name = if (rawName != null) cryptoManager.decrypt(rawName) ?: rawName else "Document"
                    val url = if (rawUrl != null) cryptoManager.decrypt(rawUrl) ?: rawUrl else ""
                    val uploadedAt = (doc.get("uploadedAt") as? Number)?.toLong() ?: 0L
                    val docType = doc.getString("docType")?.takeIf { it.isNotBlank() } ?: "Document"
                    val status = doc.getString("status")?.takeIf { it.isNotBlank() } ?: "SYNCED_CLOUD"
                    Triple(UserDocument(id, name, url, uploadedAt), docType, status)
                }
                val docs = docMeta.map { it.first }
                val newFirstPageIds = docs.map { it.id }.toSet()
                val previousFirstPageIds = lastFirstPageDocumentIds
                val previousDocs = _userDocuments.value
                val mergedDocs = if (hasLoadedExtraDocumentsPage) {
                    val tail = previousDocs.filter { it.id !in previousFirstPageIds && it.id !in newFirstPageIds }
                    docs + tail
                } else {
                    lastDocumentDoc = snapshot.documents.lastOrNull()
                    _hasMoreDocuments.value = snapshot.size() >= documentsPageSize.toInt()
                    docs
                }
                lastFirstPageDocumentIds = newFirstPageIds
                val docsChanged = mergedDocs != previousDocs
                if (docsChanged) {
                    _userDocuments.value = mergedDocs
                    if (docMeta.isNotEmpty()) {
                        viewModelScope.launch {
                            val entities = docMeta.map { (doc, docType, status) ->
                                com.example.data.DocumentEntity(
                                    id = doc.id,
                                    name = doc.name,
                                    url = doc.url,
                                    uploadedAt = doc.uploadedAt,
                                    docType = docType,
                                    status = status
                                ).encrypted(cryptoManager)
                            }
                            awaitDocumentDao().insertAll(entities)
                        }
                    }
                    val now = System.currentTimeMillis()
                    com.example.network.ApiClient.getSessionManager().saveLastSyncTime(now)
                    _lastBackgroundSyncTime.value = now
                }
            }

        // 5. Family Members listener is attached lazily via ensureFamilyMembersListener()
        //    when the user opens ProfileScreen, avoiding an idle listener & initial read.
        if (force && familyMembersListenerRegistration != null) {
            familyMembersListenerRegistration?.remove()
            familyMembersListenerRegistration = null
            attachFamilyMembersListener(user.uid)
        }
    }

    private fun attachFamilyMembersListener(uid: String) {
        familyMembersListenerRegistration?.remove()
        familyMembersListenerRegistration = FirebaseHelper.getFirestore(getApplication()).collection("users").document(uid)
            .collection("family_members")
            .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(familyMembersPageSize)
            .addSnapshotListener { snapshot, error ->
                if (error != null) {
                    com.example.utils.handleFirestoreError(error, com.example.utils.FirestoreOperationType.LIST, "users/$uid/family_members")
                    return@addSnapshotListener
                }
                if (snapshot == null) return@addSnapshotListener
                triggerCardSyncPulse()
                val members = snapshot.documents.mapNotNull { doc ->
                    val obj = doc.toObject(com.example.data.FamilyMember::class.java)
                    if (obj != null) {
                        obj.copy(
                            fullName = cryptoManager.decrypt(obj.fullName) ?: obj.fullName,
                            dateOfBirth = cryptoManager.decrypt(obj.dateOfBirth) ?: obj.dateOfBirth,
                            relation = cryptoManager.decrypt(obj.relation) ?: obj.relation
                        )
                    } else null
                }
                val newFirstPageIds = members.map { it.id }.toSet()
                val previousFirstPageIds = lastFirstPageFamilyIds
                val previousMembers = _familyMembers.value
                val mergedMembers = if (hasLoadedExtraFamilyPage) {
                    val tail = previousMembers.filter { it.id !in previousFirstPageIds && it.id !in newFirstPageIds }
                    members + tail
                } else {
                    lastFamilyMemberDoc = snapshot.documents.lastOrNull()
                    _hasMoreFamilyMembers.value = snapshot.size() >= familyMembersPageSize.toInt()
                    members
                }
                lastFirstPageFamilyIds = newFirstPageIds
                if (mergedMembers != previousMembers) {
                    _familyMembers.value = mergedMembers
                    val now = System.currentTimeMillis()
                    com.example.network.ApiClient.getSessionManager().saveLastSyncTime(now)
                    _lastBackgroundSyncTime.value = now
                }
            }
    }

    fun triggerBackgroundSyncNow() {
        val user = FirebaseAuth.getInstance().currentUser ?: run {
            _syncStatusMessage.value = "Veuillez vous connecter pour forcer la synchronisation."
            return
        }
        triggerCardSyncPulse()
        setupRealtimeIdentitySync()
        checkSyncConflicts()
        val now = System.currentTimeMillis()
        com.example.network.ApiClient.getSessionManager().saveLastSyncTime(now)
        _lastBackgroundSyncTime.value = now
        _syncStatusMessage.value = "⚡ Synchronisation arrière-plan réactivée & mise à jour subordonnée effectuée."
        logActivity("REALTIME_SYNC", "Triggered manual background Firestore sync")
    }

    fun updateProfileVisibility(visibility: String) {
        com.example.network.ApiClient.getSessionManager().saveProfileVisibility(visibility)
        _profileVisibility.value = visibility
        savePrivacySettingsToFirestore()
    }

    fun updateShowEmail(show: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShowEmail(show)
        _showEmail.value = show
        savePrivacySettingsToFirestore()
    }

    fun updateShareLocation(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareLocation(share)
        _shareLocation.value = share
        savePrivacySettingsToFirestore()
    }

    fun updateShareData(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareData(share)
        _shareData.value = share
        savePrivacySettingsToFirestore()
    }

    fun updateAllowNotifications(allow: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveAllowNotifications(allow)
        _allowNotifications.value = allow
        savePrivacySettingsToFirestore()
        refreshFcmPushRegistration(forceRefreshToken = false)
    }

    fun updateShareLinkDob(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareLinkDob(share)
        _shareLinkDob.value = share
        savePrivacySettingsToFirestore()
    }

    fun updateShareLinkResidency(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareLinkResidency(share)
        _shareLinkResidency.value = share
        savePrivacySettingsToFirestore()
    }

    fun updateShareLinkCommunity(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareLinkCommunity(share)
        _shareLinkCommunity.value = share
        savePrivacySettingsToFirestore()
    }

    fun updateShareLinkStatus(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareLinkStatus(share)
        _shareLinkStatus.value = share
        savePrivacySettingsToFirestore()
    }

    fun updateShareLinkFullName(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareLinkFullName(share)
        _shareLinkFullName.value = share
        savePrivacySettingsToFirestore()
    }

    fun updateShareLinkPhoto(share: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveShareLinkPhoto(share)
        _shareLinkPhoto.value = share
        savePrivacySettingsToFirestore()
    }

    private fun savePrivacySettingsToFirestore() {
        val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser ?: return
        privacySaveJob?.cancel()
        privacySaveJob = viewModelScope.launch {
            delay(350L)
            try {
                val privacySettings = mapOf(
                    "profileVisibility" to _profileVisibility.value,
                    "showEmail" to _showEmail.value,
                    "shareLocation" to _shareLocation.value,
                    "shareData" to _shareData.value,
                    "allowNotifications" to _allowNotifications.value,
                    "shareLinkDob" to _shareLinkDob.value,
                    "shareLinkResidency" to _shareLinkResidency.value,
                    "shareLinkCommunity" to _shareLinkCommunity.value,
                    "shareLinkStatus" to _shareLinkStatus.value,
                    "shareLinkFullName" to _shareLinkFullName.value,
                    "shareLinkPhoto" to _shareLinkPhoto.value,
                    "updatedAt" to System.currentTimeMillis()
                )
                FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
                    .collection("settings").document("privacy")
                    .set(privacySettings, com.google.firebase.firestore.SetOptions.merge())
                    .addOnFailureListener { e ->
                        android.util.Log.w("EventViewModel", "Failed to save privacy settings (${e.javaClass.simpleName})")
                    }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("EventViewModel", "Error preparing privacy settings save: ${e.javaClass.simpleName}")
            }
        }
    }

    fun setVerificationStatus(status: String) {
        com.example.network.ApiClient.getSessionManager().saveVerificationStatus(status)
        _verificationStatus.value = status
        val isVerified = (status == "VERIFIED")
        com.example.network.ApiClient.getSessionManager().setVerifiedStatus(isVerified)
        _isUserVerified.value = isVerified
        
        if (isVerified) {
            viewModelScope.launch {
                try {
                    val userEmail = com.example.network.ApiClient.getSessionManager().getUserEmail()
                    val fullName = com.example.network.ApiClient.getSessionManager().getProfileFullName() ?: ""
                    EmailService.sendIdentityVerifiedEmail(userEmail, fullName)
                } catch (e: Exception) {
                    android.util.Log.w("EventViewModel", "Failed to dispatch verification email (${e.javaClass.simpleName})")
                }
            }
        }
    }

    fun verifyIdentity(success: Boolean = true) {
        val status = if (success) "VERIFIED" else "UNVERIFIED"
        setVerificationStatus(status)
    }

    fun invalidateVerification() {
        // Server-authoritative field: update local UI state only; server/admin manages verificationStatus in Firestore.
        setVerificationStatus("UNVERIFIED")
    }

    fun syncVerificationStatusFromFirestore() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        // Reuse the tracked listener instead of creating a leaking anonymous snapshot listener.
        if (_isBackgroundSyncEnabled.value) {
            if (userDocListenerRegistration == null || activeSyncUid != user.uid) {
                setupRealtimeIdentitySync()
            }
        } else {
            setupRealtimeSecurityStatusListener()
        }
    }

    fun loadUserDocuments(force: Boolean = false) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        if (!force && userDocsListenerRegistration != null && activeSyncUid == user.uid) {
            return
        }
        lastDocumentDoc = null
        FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("documents")
            .orderBy("uploadedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(documentsPageSize)
            .get()
            .addOnSuccessListener { snapshot ->
                val docMeta = snapshot.documents.map { doc ->
                    val id = doc.id
                    val rawName = doc.getString("name")
                    val rawUrl = doc.getString("url")
                    val name = if (rawName != null) cryptoManager.decrypt(rawName) ?: rawName else "Document"
                    val url = if (rawUrl != null) cryptoManager.decrypt(rawUrl) ?: rawUrl else ""
                    val uploadedAt = (doc.get("uploadedAt") as? Number)?.toLong() ?: 0L
                    val docType = doc.getString("docType")?.takeIf { it.isNotBlank() } ?: "Document"
                    val status = doc.getString("status")?.takeIf { it.isNotBlank() } ?: "SYNCED_CLOUD"
                    Triple(UserDocument(id, name, url, uploadedAt), docType, status)
                }
                val docs = docMeta.map { it.first }
                lastDocumentDoc = snapshot.documents.lastOrNull()
                lastFirstPageDocumentIds = docs.map { it.id }.toSet()
                hasLoadedExtraDocumentsPage = false
                _hasMoreDocuments.value = snapshot.size() >= documentsPageSize.toInt()
                _userDocuments.value = docs

                // Persist/Cache in Room Database for offline availability
                viewModelScope.launch {
                    val entities = docMeta.map { (doc, docType, status) ->
                        com.example.data.DocumentEntity(
                            id = doc.id,
                            name = doc.name,
                            url = doc.url,
                            uploadedAt = doc.uploadedAt,
                            docType = docType,
                            status = status
                        ).encrypted(cryptoManager)
                    }
                    awaitDocumentDao().insertAll(entities)
                }
            }
            .addOnFailureListener { e ->
                android.util.Log.w("EventViewModel", "Failed to load user documents (${e.javaClass.simpleName})")
            }
    }

    fun loadMoreUserDocuments() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val cursor = lastDocumentDoc ?: return
        if (!_hasMoreDocuments.value || isLoadingMoreDocuments) return
        isLoadingMoreDocuments = true
        val docsPath = "users/${user.uid}/documents"
        FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("documents")
            .orderBy("uploadedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .startAfter(cursor)
            .limit(documentsPageSize)
            .get()
            .addOnSuccessListener { snapshot ->
                isLoadingMoreDocuments = false
                val docMeta = snapshot.documents.map { doc ->
                    val id = doc.id
                    val rawName = doc.getString("name")
                    val rawUrl = doc.getString("url")
                    val name = if (rawName != null) cryptoManager.decrypt(rawName) ?: rawName else "Document"
                    val url = if (rawUrl != null) cryptoManager.decrypt(rawUrl) ?: rawUrl else ""
                    val uploadedAt = (doc.get("uploadedAt") as? Number)?.toLong() ?: 0L
                    val docType = doc.getString("docType")?.takeIf { it.isNotBlank() } ?: "Document"
                    val status = doc.getString("status")?.takeIf { it.isNotBlank() } ?: "SYNCED_CLOUD"
                    Triple(UserDocument(id, name, url, uploadedAt), docType, status)
                }
                val nextDocs = docMeta.map { it.first }
                lastDocumentDoc = snapshot.documents.lastOrNull() ?: lastDocumentDoc
                _hasMoreDocuments.value = snapshot.size() >= documentsPageSize.toInt()
                if (nextDocs.isNotEmpty()) {
                    hasLoadedExtraDocumentsPage = true
                    _userDocuments.value = (_userDocuments.value + nextDocs).distinctBy { it.id }
                    viewModelScope.launch {
                        val entities = docMeta.map { (doc, docType, status) ->
                            com.example.data.DocumentEntity(
                                id = doc.id,
                                name = doc.name,
                                url = doc.url,
                                uploadedAt = doc.uploadedAt,
                                docType = docType,
                                status = status
                            ).encrypted(cryptoManager)
                        }
                        awaitDocumentDao().insertAll(entities)
                    }
                }
            }
            .addOnFailureListener { e ->
                isLoadingMoreDocuments = false
                com.example.utils.handleFirestoreError(e, com.example.utils.FirestoreOperationType.LIST, docsPath)
            }
    }

    fun uploadUserDocument(uri: Uri, docName: String, onResult: (Boolean) -> Unit) {
        val user = FirebaseAuth.getInstance().currentUser
        val docId = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()

        // Cache locally in Room immediately with hardware key encryption
        viewModelScope.launch {
            awaitDocumentDao().insertDocument(
                com.example.data.DocumentEntity(
                    id = docId,
                    name = docName,
                    url = uri.toString(),
                    uploadedAt = timestamp,
                    docType = "Document joint",
                    status = "LOCAL_CACHE"
                ).encrypted(cryptoManager)
            )
        }

        if (user == null) {
            onResult(true)
            return
        }
        viewModelScope.launch {
            try {
                val safeDocName = docName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "document" }
                val storagePath = if (safeDocName.lowercase(java.util.Locale.ROOT).endsWith(".pdf")) {
                    "user_docs/${user.uid}/${timestamp}_$safeDocName"
                } else {
                    "user_docs/${user.uid}/${timestamp}_$safeDocName.pdf"
                }
                val storageRef = FirebaseStorage.getInstance().reference.child(storagePath)
                val resolvedMime = getApplication<Application>().contentResolver.getType(uri)
                    ?.takeIf { it == "application/pdf" || it.matches(Regex("^image/(jpeg|png|webp|heic|heif)$")) }
                    ?: "application/pdf"
                val metadata = com.google.firebase.storage.StorageMetadata.Builder()
                    .setContentType(resolvedMime)
                    .build()
                storageRef.putFile(uri, metadata).addOnSuccessListener {
                    storageRef.downloadUrl.addOnSuccessListener { downloadUri ->
                        val data = try {
                            hashMapOf<String, Any>(
                                "name" to cryptoManager.encryptOrThrow(docName),
                                "url" to cryptoManager.encryptOrThrow(downloadUri.toString()),
                                "storagePath" to storagePath,
                                "mimeType" to resolvedMime,
                                "uploadedAt" to timestamp,
                                "serverUploadedAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
                            )
                        } catch (e: SecurityException) {
                            android.util.Log.e("EventViewModel", "Refusing to upload unencrypted document metadata (${e.javaClass.simpleName})")
                            onResult(true)
                            return@addOnSuccessListener
                        }
                        val db = FirebaseHelper.getFirestore(getApplication())
                        val docRef = db.collection("users").document(user.uid)
                            .collection("documents").document(docId)
                        val batch = db.batch()
                        batch.set(docRef, data)
                        val logEntry = stageBatchedActivityLog(
                            db = db,
                            batch = batch,
                            actionType = "DOCUMENT_UPLOADED",
                            description = "Uploaded encrypted user document metadata."
                        )
                        batch.commit()
                            .addOnSuccessListener {
                                persistLocalActivityLog(logEntry)
                                if (userDocsListenerRegistration == null || activeSyncUid != user.uid) {
                                    loadUserDocuments()
                                }
                                onResult(true)
                            }
                            .addOnFailureListener { e ->
                                android.util.Log.w("EventViewModel", "Failed to save document metadata batch (${e.javaClass.simpleName})")
                                onResult(true) // Saved locally in Room
                            }
                    }.addOnFailureListener { onResult(true) }
                }.addOnFailureListener { onResult(true) }
            } catch (e: Exception) {
                onResult(true) // Saved locally in Room
            }
        }
    }

    fun deleteUserDocument(docId: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            awaitDocumentDao().deleteDocumentById(docId)
        }
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            onResult(true)
            return
        }
        val db = FirebaseHelper.getFirestore(getApplication())
        val docRef = db.collection("users").document(user.uid)
            .collection("documents").document(docId)
        val batch = db.batch()
        batch.delete(docRef)
        val logEntry = stageBatchedActivityLog(
            db = db,
            batch = batch,
            actionType = "DOCUMENT_DELETED",
            description = "Deleted user document metadata."
        )
        batch.commit()
            .addOnSuccessListener {
                persistLocalActivityLog(logEntry)
                if (userDocsListenerRegistration == null || activeSyncUid != user.uid) {
                    loadUserDocuments()
                }
                onResult(true)
            }
            .addOnFailureListener { e ->
                android.util.Log.w("EventViewModel", "Failed to delete document metadata batch (${e.javaClass.simpleName})")
                onResult(true)
            }
    }

    fun uploadDocumentForVerification(uri: Uri, context: Context) {
        val docId = UUID.randomUUID().toString()
        val timestamp = System.currentTimeMillis()

        // Locally cache in Room for offline history with hardware key encryption
        val localDoc = com.example.data.DocumentEntity(
            id = docId,
            name = "Justificatif d'identité (Scan IDMuslim)",
            url = uri.toString(),
            uploadedAt = timestamp,
            docType = "Pièce d'identité",
            status = "PENDING"
        ).encrypted(cryptoManager)
        viewModelScope.launch {
            awaitDocumentDao().insertDocument(localDoc)
        }

        val user = FirebaseAuth.getInstance().currentUser ?: return
        viewModelScope.launch {
            setVerificationStatus("PENDING")
            _verificationStep.value = "Téléchargement du document en cours..."
            
            try {
                val storageRef = FirebaseStorage.getInstance().reference.child("verification_docs/${user.uid}/${timestamp}.jpg")
                val resolvedMime = getApplication<Application>().contentResolver.getType(uri)
                    ?.takeIf { it == "application/pdf" || it.matches(Regex("^image/(jpeg|png|webp|heic|heif)$")) }
                    ?: "image/jpeg"
                val metadata = com.google.firebase.storage.StorageMetadata.Builder()
                    .setContentType(resolvedMime)
                    .build()
                val uploadTask = storageRef.putFile(uri, metadata)
                uploadTask.addOnSuccessListener {
                    storageRef.downloadUrl.addOnSuccessListener { downloadUri ->
                        // Submit a PENDING request to verification_requests (clients cannot modify protected users.verificationStatus directly).
                        val encryptedDocUrl = try {
                            cryptoManager.encryptOrThrow(downloadUri.toString())
                        } catch (e: SecurityException) {
                            android.util.Log.e("EventViewModel", "Refusing to submit unencrypted verification URL (${e.javaClass.simpleName})")
                            setVerificationStatus("UNVERIFIED")
                            _verificationStep.value = "Échec du chiffrement sécurisé du document."
                            return@addOnSuccessListener
                        }
                        val requestData = hashMapOf(
                            "userId" to user.uid,
                            "status" to "PENDING",
                            "documentUrl" to encryptedDocUrl,
                            "createdAt" to timestamp
                        )
                        val db = FirebaseHelper.getFirestore(getApplication())
                        val requestRef = db.collection("verification_requests").document(docId)
                        val batch = db.batch()
                        batch.set(requestRef, requestData)
                        val logEntry = stageBatchedActivityLog(
                            db = db,
                            batch = batch,
                            actionType = "VERIFICATION_SUBMITTED",
                            description = "Identity verification document submitted for review."
                        )
                        batch.commit()
                            .addOnSuccessListener {
                                persistLocalActivityLog(logEntry)
                                _verificationStep.value = "Document envoyé. En attente de validation..."
                            }
                            .addOnFailureListener { e ->
                                android.util.Log.w("EventViewModel", "Failed to submit verification request batch (${e.javaClass.simpleName})")
                                _verificationStep.value = "Échec d'enregistrement de la demande. Veuillez réessayer."
                            }
                    }
                }.addOnFailureListener {
                    setVerificationStatus("UNVERIFIED")
                    _verificationStep.value = "Échec du téléchargement en ligne (enregistré localement)."
                }
            } catch (e: Exception) {
                setVerificationStatus("UNVERIFIED")
                _verificationStep.value = "Erreur réseau (enregistré localement)."
            }
        }
    }

    /**
     * Fails closed at PENDING: clients are never allowed to self-verify their identity locally.
     * Final VERIFIED status is granted exclusively by an authenticated administrator via the backend.
     */
    fun startMockVerification() {
        viewModelScope.launch {
            setVerificationStatus("PENDING")
            _verificationStep.value = "Dossier en attente de validation administrative serveur..."
            logActivity("VERIFICATION_PENDING_ADMIN", "Demande de vérification d'identité soumise pour revue serveur")
        }
    }

    fun updateProfilePhoto(base64: String) {
        com.example.network.ApiClient.getSessionManager().saveProfilePhotoBase64(base64)
        _profilePhotoBase64.value = base64
    }

    fun updateCardTheme(themeIndex: Int) {
        com.example.network.ApiClient.getSessionManager().saveCardTheme(themeIndex)
        _cardTheme.value = themeIndex
    }

    fun updateCardFontScale(scale: Float) {
        val boundedScale = scale.coerceIn(0.75f, 1.40f)
        com.example.network.ApiClient.getSessionManager().saveCardFontScale(boundedScale)
        _cardFontScale.value = boundedScale
    }

    fun updateSolarAdaptiveTheme(enabled: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveSolarAdaptiveThemeEnabled(enabled)
        _isSolarAdaptiveTheme.value = enabled
        refreshSolarState()
    }

    fun updateSolarSimulationOverride(override: String) {
        com.example.network.ApiClient.getSessionManager().saveSolarSimulationOverride(override)
        _solarSimulationOverride.value = override
        refreshSolarState()
    }

    fun updateSolarLocation(lat: Double, lng: Double, city: String? = null) {
        com.example.network.ApiClient.getSessionManager().saveLastSolarLocation(lat, lng, city)
        refreshSolarState()
    }

    fun refreshSolarState(aladhanTimings: com.example.data.Timings? = null) {
        if (aladhanTimings != null) {
            cachedAladhanTimings = aladhanTimings
        }
        val (lat, lng, city) = com.example.network.ApiClient.getSessionManager().getLastSolarLocation()
        val override = _solarSimulationOverride.value
        val newState = com.example.utils.SolarThemeHelper.computeSolarState(
            latitude = lat,
            longitude = lng,
            locationName = city ?: "Position Locale",
            aladhanTimings = cachedAladhanTimings,
            overrideSimulation = override
        )
        _solarState.value = newState
    }

    fun updateLanguage(lang: String) {
        val cleanLang = lang.trim().lowercase(java.util.Locale.ROOT).ifBlank { "fr" }
        com.example.network.ApiClient.getSessionManager().saveLanguage(cleanLang)
        _language.value = cleanLang
        val targetLocale = when (cleanLang) {
            "fr" -> java.util.Locale.FRENCH
            "en" -> java.util.Locale.ENGLISH
            else -> java.util.Locale.forLanguageTag(cleanLang)
        }
        java.util.Locale.setDefault(targetLocale)
    }

    fun updatePrayerNotifications(enabled: Boolean) {
        com.example.network.ApiClient.getSessionManager().savePrayerNotifications(enabled)
        _prayerNotifications.value = enabled
        updatePrayerPushEnabled(enabled)
    }

    fun updatePrayerCalculationMethod(methodId: Int) {
        com.example.network.ApiClient.getSessionManager().savePrayerCalculationMethod(methodId)
        _prayerCalculationMethod.value = methodId
        com.example.notifications.PushNotificationManager.syncPreferencesToFirestore(getApplication())
    }

    fun updatePrayerPushEnabled(enabled: Boolean) {
        val session = com.example.network.ApiClient.getSessionManager()
        session.savePrayerPushEnabled(enabled)
        _prayerPushEnabled.value = enabled
        refreshFcmPushRegistration(forceRefreshToken = false)
    }

    fun updateSecurityAlertsPushEnabled(enabled: Boolean) {
        val session = com.example.network.ApiClient.getSessionManager()
        session.saveSecurityAlertsPushEnabled(enabled)
        _securityAlertsPushEnabled.value = enabled
        session.addSecurityAuditLog(
            "Alertes Push Sécurité",
            if (enabled) "Alertes push de sécurité d'identité activées" else "Alertes push de sécurité non critiques désactivées"
        )
        refreshSecurityAuditLogs()
        refreshFcmPushRegistration(forceRefreshToken = false)
    }

    fun updatePrePrayerReminderMinutes(minutes: Int) {
        val safeMinutes = minutes.coerceIn(0, 120)
        com.example.network.ApiClient.getSessionManager().savePrePrayerReminderMinutes(safeMinutes)
        _prePrayerReminderMinutes.value = safeMinutes
        com.example.notifications.PushNotificationManager.syncPreferencesToFirestore(getApplication())
    }

    fun refreshFcmPushRegistration(forceRefreshToken: Boolean = false) {
        com.example.notifications.PushNotificationManager.syncFcmConfiguration(
            context = getApplication(),
            forceRefreshToken = forceRefreshToken,
            onState = { state ->
                _fcmSyncState.value = state
                if (state is com.example.notifications.PushNotificationManager.FcmSyncState.Active) {
                    _fcmTokenLastSyncedAt.value = state.lastSyncedAt
                }
            }
        )
    }

    /**
     * Triggers a real FCM push test strictly to the caller's own registered device
     * via the App Check-protected `sendTestPushNotification` Cloud Function.
     * Surfaces actual backend errors instead of faking delivery.
     */
    fun sendTestPushNotification(category: String, onResult: (Result<String>) -> Unit) {
        if (com.google.firebase.FirebaseApp.getApps(getApplication()).isEmpty()) {
            onResult(Result.failure(IllegalStateException("Firebase n'est pas configuré.")))
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Connectez-vous pour tester les notifications push.")))
            return
        }
        if (_fcmTestInFlight.value) return
        _fcmTestInFlight.value = true
        val safeCategory = if (category.equals("prayer", ignoreCase = true)) "prayer" else "security"

        com.google.firebase.functions.FirebaseFunctions.getInstance()
            .getHttpsCallable("sendTestPushNotification")
            .call(mapOf("category" to safeCategory))
            .addOnSuccessListener { result ->
                _fcmTestInFlight.value = false
                val data = result.data as? Map<*, *>
                val sent = data?.get("sent") == true
                if (sent) {
                    val label = if (safeCategory == "prayer") "rappel de prière" else "alerte de sécurité"
                    onResult(Result.success("Notification push de test ($label) envoyée via Firebase."))
                } else {
                    onResult(Result.failure(IllegalStateException("Réponse inattendue du serveur FCM.")))
                }
            }
            .addOnFailureListener { e ->
                _fcmTestInFlight.value = false
                onResult(Result.failure(e))
            }
    }

    fun updateDarkTheme(theme: String) {
        com.example.network.ApiClient.getSessionManager().saveDarkTheme(theme)
        _darkTheme.value = theme
    }

    fun updatePrivacyMode(enabled: Boolean) {
        com.example.network.ApiClient.getSessionManager().savePrivacyMode(enabled)
        _privacyMode.value = enabled
    }

    fun updateBiometricLock(enabled: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveBiometricLockEnabled(enabled)
        _biometricLockEnabled.value = enabled
        refreshSecurityAuditLogs()
    }

    fun updateScreenSecurity(enabled: Boolean) {
        com.example.network.ApiClient.getSessionManager().saveScreenSecurityEnabled(enabled)
        _screenSecurityEnabled.value = enabled
        refreshSecurityAuditLogs()
    }

    fun updateAutoLockTimeout(timeout: String) {
        com.example.network.ApiClient.getSessionManager().saveAutoLockTimeout(timeout)
        _autoLockTimeout.value = timeout
        refreshSecurityAuditLogs()
    }

    fun refreshSecurityAuditLogs() {
        _securityAuditLogs.value = com.example.network.ApiClient.getSessionManager().getSecurityAuditLogs()
    }

    fun clearSensitiveDataCache(onComplete: () -> Unit = {}) {
        viewModelScope.launch {
            awaitDocumentDao().clearAll()
            com.example.network.ApiClient.getSessionManager().addSecurityAuditLog("Purge Sécurisée", "Suppression intégrale du cache local des justificatifs")
            refreshSecurityAuditLogs()
            onComplete()
        }
    }

    fun updateProfileFullName(fullName: String) {
        com.example.network.ApiClient.getSessionManager().saveProfileFullName(fullName)
        _profileFullName.value = fullName
    }

    fun updateProfileDob(dob: String) {
        com.example.network.ApiClient.getSessionManager().saveProfileDob(dob)
        _profileDob.value = dob
    }

    fun updateProfileResidency(residency: String) {
        com.example.network.ApiClient.getSessionManager().saveProfileResidency(residency)
        _profileResidency.value = residency
    }

    fun updateProfileCommunityAffiliation(community: String) {
        com.example.network.ApiClient.getSessionManager().saveProfileCommunityAffiliation(community)
        _profileCommunityAffiliation.value = community
    }

    fun updateProfilePassportNumber(passportNumber: String) {
        com.example.network.ApiClient.getSessionManager().savePassportNumber(passportNumber)
        _profilePassportNumber.value = passportNumber
    }

    fun updateProfileLicenseNumber(licenseNumber: String) {
        com.example.network.ApiClient.getSessionManager().saveLicenseNumber(licenseNumber)
        _profileLicenseNumber.value = licenseNumber
    }

    fun updateProfileDocType(docType: String) {
        com.example.network.ApiClient.getSessionManager().saveDocType(docType)
        _profileDocType.value = docType
    }

    fun updateProfileDocNumber(docNumber: String) {
        com.example.network.ApiClient.getSessionManager().saveDocNumber(docNumber)
        _profileDocNumber.value = docNumber
    }

    fun updateProfileIssuingCountry(issuingCountry: String) {
        com.example.network.ApiClient.getSessionManager().saveIssuingCountry(issuingCountry)
        _profileIssuingCountry.value = issuingCountry
    }

    fun updateProfileExpiryDate(expiryDate: String) {
        com.example.network.ApiClient.getSessionManager().saveExpiryDate(expiryDate)
        _profileExpiryDate.value = expiryDate
    }

    fun setHasPaidForPdf(hasPaid: Boolean) {
        // Server-authoritative field: cache locally only; entitlement is written exclusively by verified payment Cloud Functions.
        com.example.network.ApiClient.getSessionManager().saveHasPaidForPdf(hasPaid)
        _hasPaidForPdf.value = hasPaid
    }

    fun saveProfileToFirestore(
        fullName: String, 
        dob: String, 
        residency: String, 
        community: String, 
        passportNumber: String, 
        licenseNumber: String,
        docType: String = "",
        docNumber: String = "",
        issuingCountry: String = "",
        expiryDate: String = ""
    ) {
        // Immediate in-memory optimistic updates for zero latency
        _profileFullName.value = fullName
        _profileDob.value = dob
        _profileResidency.value = residency
        _profileCommunityAffiliation.value = community
        _profilePassportNumber.value = passportNumber
        _profileLicenseNumber.value = licenseNumber
        _profileDocType.value = docType
        _profileDocNumber.value = docNumber
        _profileIssuingCountry.value = issuingCountry
        if (expiryDate.isNotBlank()) _profileExpiryDate.value = expiryDate

        com.example.network.ApiClient.getSessionManager().saveProfileFullName(fullName)
        com.example.network.ApiClient.getSessionManager().saveProfileDob(dob)
        com.example.network.ApiClient.getSessionManager().saveProfileResidency(residency)
        com.example.network.ApiClient.getSessionManager().saveProfileCommunityAffiliation(community)
        com.example.network.ApiClient.getSessionManager().savePassportNumber(passportNumber)
        com.example.network.ApiClient.getSessionManager().saveLicenseNumber(licenseNumber)
        com.example.network.ApiClient.getSessionManager().saveDocType(docType)
        com.example.network.ApiClient.getSessionManager().saveDocNumber(docNumber)
        com.example.network.ApiClient.getSessionManager().saveIssuingCountry(issuingCountry)
        if (expiryDate.isNotBlank()) com.example.network.ApiClient.getSessionManager().saveExpiryDate(expiryDate)

        triggerCardSyncPulse()

        val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser ?: return
        viewModelScope.launch {
            try {
                val existing = awaitUserProfileDao().getUserProfileSync(user.uid)?.decrypted(cryptoManager)
                val newIdNumber = existing?.idNumber?.takeIf { it.isNotBlank() } ?: "IDM-${user.uid.take(8).uppercase()}"
                
                val now = System.currentTimeMillis()
                val db = FirebaseHelper.getFirestore(getApplication())
                val userRef = db.collection("users").document(user.uid)
                val privateRef = userRef.collection("private_profile").document("identity")

                // Public profile data (non-protected user-editable fields only; idNumber is immutable once assigned)
                val publicData = mapOf(
                    "fullName" to fullName,
                    "community" to community,
                    "updatedAt" to now
                )

                // Private highly sensitive identity data stored securely in a subcollection
                val privateIdentity = com.example.data.PrivateIdentity(
                    dob = dob,
                    residency = residency,
                    passportNumber = passportNumber,
                    licenseNumber = licenseNumber,
                    docType = docType,
                    docNumber = docNumber,
                    issuingCountry = issuingCountry,
                    expiryDate = expiryDate,
                    updatedAt = now
                ).encrypted(cryptoManager)

                // Commit public and private profile documents atomically
                db.batch()
                    .set(userRef, publicData, com.google.firebase.firestore.SetOptions.merge())
                    .set(privateRef, privateIdentity, com.google.firebase.firestore.SetOptions.merge())
                    .commit()
                    .addOnFailureListener { e ->
                        android.util.Log.w("EventViewModel", "Failed to save profile batch (${e.javaClass.simpleName})")
                    }

                // Local Room cache with Hardware key encryption
                val updatedProfile = com.example.data.UserProfileEntity(
                    uid = user.uid,
                    fullName = fullName,
                    avatarUrl = existing?.avatarUrl ?: "",
                    membershipStatus = existing?.membershipStatus ?: "Non Vérifié",
                    isVerified = existing?.isVerified ?: false,
                    community = community,
                    expiryDate = if (expiryDate.isNotEmpty()) expiryDate else (existing?.expiryDate ?: ""),
                    dob = dob,
                    residency = residency,
                    passportNumber = passportNumber,
                    licenseNumber = licenseNumber,
                    docType = docType,
                    docNumber = docNumber,
                    issuingCountry = issuingCountry,
                    idNumber = newIdNumber,
                    lastSyncTime = System.currentTimeMillis()
                ).encrypted(cryptoManager)
                awaitUserProfileDao().insertUserProfile(updatedProfile)
                _lastBackgroundSyncTime.value = System.currentTimeMillis()
                com.example.network.ApiClient.getSessionManager().saveLastSyncTime(System.currentTimeMillis())
            } catch (e: Exception) {
                android.util.Log.w("EventViewModel", "Failed to persist local profile cache (${e.javaClass.simpleName})")
            }
        }
    }

    fun clearCacheAndRefresh(onComplete: () -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val db = AppDatabase.getDatabase(getApplication())
            db.clearAllTables()
            launch(kotlinx.coroutines.Dispatchers.Main) {
                if (_isBackgroundSyncEnabled.value) {
                    // Restart real-time listeners once instead of issuing duplicate .get() reads alongside them.
                    stopRealtimeIdentitySync()
                    setupRealtimeIdentitySync(force = true)
                } else {
                    loadProfileFromFirestore(force = true)
                    syncVerificationStatusFromFirestore()
                }
                onComplete()
            }
        }
    }

    /**
     * Links the currently signed-in Firebase Auth account (Google ID) to the local encrypted
     * Room profile immediately after authentication and ensures Firestore real-time listeners
     * are attached for the active UID.
     */
    fun onUserAuthenticated() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val fallbackName = user.displayName?.takeIf { it.isNotBlank() }
            ?: _profileFullName.value?.takeIf { it.isNotBlank() }
            ?: "Citoyen IDMuslim"
        val idNumber = "IDM-${user.uid.take(8).uppercase()}"
        val photoHttpsUrl = user.photoUrl
            ?.toString()
            ?.takeIf { it.startsWith("https://") && it.length <= 2048 }
            .orEmpty()

        if (_profileFullName.value.isNullOrBlank() && fallbackName.isNotBlank()) {
            _profileFullName.value = fallbackName
            com.example.network.ApiClient.getSessionManager().saveProfileFullName(fallbackName)
        }
        user.email?.takeIf { it.isNotBlank() }?.let { email ->
            com.example.network.ApiClient.getSessionManager().saveUserEmail(email)
        }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val dao = awaitUserProfileDao()
                val existing = dao.getUserProfileSync(user.uid)?.decrypted(cryptoManager)
                if (existing == null) {
                    val seeded = com.example.data.UserProfileEntity(
                        uid = user.uid,
                        fullName = fallbackName,
                        avatarUrl = photoHttpsUrl,
                        membershipStatus = _verificationStatus.value.ifBlank { "Non Vérifié" },
                        isVerified = _isUserVerified.value,
                        community = _profileCommunityAffiliation.value.orEmpty(),
                        expiryDate = _profileExpiryDate.value.orEmpty(),
                        dob = _profileDob.value.orEmpty(),
                        residency = _profileResidency.value.orEmpty(),
                        passportNumber = _profilePassportNumber.value.orEmpty(),
                        licenseNumber = _profileLicenseNumber.value.orEmpty(),
                        docType = _profileDocType.value.orEmpty(),
                        docNumber = _profileDocNumber.value.orEmpty(),
                        issuingCountry = _profileIssuingCountry.value.orEmpty(),
                        idNumber = idNumber,
                        lastSyncTime = System.currentTimeMillis()
                    ).encrypted(cryptoManager)
                    dao.insertUserProfile(seeded)
                } else if (existing.idNumber.isBlank() || (existing.avatarUrl.isNullOrBlank() && photoHttpsUrl.isNotBlank())) {
                    val patched = existing.copy(
                        idNumber = existing.idNumber.ifBlank { idNumber },
                        avatarUrl = existing.avatarUrl?.takeIf { it.isNotBlank() } ?: photoHttpsUrl,
                        fullName = existing.fullName.ifBlank { fallbackName },
                        lastSyncTime = System.currentTimeMillis()
                    ).encrypted(cryptoManager)
                    dao.insertUserProfile(patched)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("EventViewModel", "Unable to seed linked local profile: ${e.javaClass.simpleName}")
            }
        }

        if (_isBackgroundSyncEnabled.value) {
            // Realtime snapshot listeners immediately deliver the latest profile/privacy/identity docs.
            setupRealtimeIdentitySync(force = true)
        } else {
            loadProfileFromFirestore(force = true)
        }
    }

    fun loadProfileFromFirestore(force: Boolean = false) {
        val user = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser ?: return
        val hasActiveListeners = _isBackgroundSyncEnabled.value &&
            activeSyncUid == user.uid &&
            userDocListenerRegistration != null &&
            privateIdentityListenerRegistration != null &&
            privacySettingsListenerRegistration != null
        if (!force && hasActiveListeners) {
            return
        }
        viewModelScope.launch {
            _isProfileLoading.value = true
            try {
                val userRef = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
                val (privacyDoc, publicDoc, privateDoc) = coroutineScope {
                    val privacyDeferred = async {
                        try {
                            userRef.collection("settings").document("privacy").get().await()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("EventViewModel", "Failed to fetch privacy settings (${e.javaClass.simpleName})")
                            null
                        }
                    }
                    val publicDeferred = async {
                        try {
                            userRef.get().await()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("EventViewModel", "Failed to fetch public profile (${e.javaClass.simpleName})")
                            null
                        }
                    }
                    val privateDeferred = async {
                        try {
                            userRef.collection("private_profile").document("identity").get().await()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("EventViewModel", "Failed to fetch private identity (${e.javaClass.simpleName})")
                            null
                        }
                    }
                    Triple(privacyDeferred.await(), publicDeferred.await(), privateDeferred.await())
                }

                // 1. Privacy Settings
                if (privacyDoc != null && privacyDoc.exists()) {
                    val session = com.example.network.ApiClient.getSessionManager()
                    val vis = privacyDoc.getString("profileVisibility") ?: "Public"
                    val showMail = privacyDoc.getBoolean("showEmail") ?: false
                    val shareLoc = privacyDoc.getBoolean("shareLocation") ?: true
                    val shareDat = privacyDoc.getBoolean("shareData") ?: false
                    val allowNotif = privacyDoc.getBoolean("allowNotifications") ?: true
                    val linkDob = privacyDoc.getBoolean("shareLinkDob") ?: true
                    val linkRes = privacyDoc.getBoolean("shareLinkResidency") ?: true
                    val linkComm = privacyDoc.getBoolean("shareLinkCommunity") ?: true
                    val linkStat = privacyDoc.getBoolean("shareLinkStatus") ?: true
                    val linkName = privacyDoc.getBoolean("shareLinkFullName") ?: true
                    val linkPhoto = privacyDoc.getBoolean("shareLinkPhoto") ?: false

                    // Apply directly to local state/session without echoing 11 redundant Firestore writes.
                    session.saveProfileVisibility(vis); _profileVisibility.value = vis
                    session.saveShowEmail(showMail); _showEmail.value = showMail
                    session.saveShareLocation(shareLoc); _shareLocation.value = shareLoc
                    session.saveShareData(shareDat); _shareData.value = shareDat
                    session.saveAllowNotifications(allowNotif); _allowNotifications.value = allowNotif
                    session.saveShareLinkDob(linkDob); _shareLinkDob.value = linkDob
                    session.saveShareLinkResidency(linkRes); _shareLinkResidency.value = linkRes
                    session.saveShareLinkCommunity(linkComm); _shareLinkCommunity.value = linkComm
                    session.saveShareLinkStatus(linkStat); _shareLinkStatus.value = linkStat
                    session.saveShareLinkFullName(linkName); _shareLinkFullName.value = linkName
                    session.saveShareLinkPhoto(linkPhoto); _shareLinkPhoto.value = linkPhoto
                }

                // 2. Public profile data
                var isRevokedOrSuspended = _isAccountSuspended.value
                val publicProfile = if (publicDoc != null && publicDoc.exists()) {
                    val isSuspendedDoc = publicDoc.getBoolean("isSuspended") ?: false
                    val membershipStatusStr = publicDoc.getString("membershipStatus") ?: ""
                    val verificationStatusStr = publicDoc.getString("verificationStatus") ?: ""
                    val statusStr = publicDoc.getString("status") ?: ""
                    val accountStatusStr = publicDoc.getString("accountStatus") ?: ""

                    isRevokedOrSuspended = isSuspendedDoc ||
                        membershipStatusStr.equals("SUSPENDED", ignoreCase = true) ||
                        membershipStatusStr.equals("REVOKED", ignoreCase = true) ||
                        verificationStatusStr.equals("SUSPENDED", ignoreCase = true) ||
                        verificationStatusStr.equals("REVOKED", ignoreCase = true) ||
                        statusStr.equals("REVOKED", ignoreCase = true) ||
                        statusStr.equals("SUSPENDED", ignoreCase = true) ||
                        accountStatusStr.equals("REVOKED", ignoreCase = true) ||
                        accountStatusStr.equals("SUSPENDED", ignoreCase = true)

                    _isAccountSuspended.value = isRevokedOrSuspended
                    com.example.network.ApiClient.getSessionManager().saveAccountSuspended(isRevokedOrSuspended)

                    if (isRevokedOrSuspended) {
                        _isUserVerified.value = false
                        _verificationStatus.value = "SUSPENDED"
                        com.example.network.ApiClient.getSessionManager().setVerifiedStatus(false)
                        com.example.network.ApiClient.getSessionManager().saveVerificationStatus("SUSPENDED")
                    }

                    val hasPaid = publicDoc.getBoolean("hasPaidForPdf") ?: false
                    if (hasPaid) {
                        com.example.network.ApiClient.getSessionManager().saveHasPaidForPdf(true)
                        _hasPaidForPdf.value = true
                    }

                    publicDoc.toObject(com.example.data.PublicProfile::class.java)?.also {
                        updateProfileFullName(it.fullName)
                        updateProfileCommunityAffiliation(it.community)
                    }
                } else null

                // 3. Private identity data
                val privateIdentity = if (privateDoc != null && privateDoc.exists()) {
                    privateDoc.toObject(com.example.data.PrivateIdentity::class.java)?.decrypted(cryptoManager)?.also {
                        updateProfileDob(it.dob)
                        updateProfileResidency(it.residency)
                        updateProfilePassportNumber(it.passportNumber)
                        updateProfileLicenseNumber(it.licenseNumber)
                        updateProfileDocType(it.docType)
                        updateProfileDocNumber(it.docNumber)
                        updateProfileIssuingCountry(it.issuingCountry)
                        updateProfileExpiryDate(it.expiryDate)
                    }
                } else null

                // Single coordinated Room merge (eliminates race condition & duplicate encryption/writes)
                if (publicProfile != null || privateIdentity != null) {
                    val existing = awaitUserProfileDao().getUserProfileSync(user.uid)?.decrypted(cryptoManager)
                    val resolvedExpiry = when {
                        privateIdentity != null && privateIdentity.expiryDate.isNotEmpty() -> privateIdentity.expiryDate
                        publicProfile != null && publicProfile.expiryDate.isNotEmpty() -> publicProfile.expiryDate
                        else -> existing?.expiryDate ?: ""
                    }
                    val mergedProfile = com.example.data.UserProfileEntity(
                        uid = user.uid,
                        fullName = publicProfile?.fullName?.ifEmpty { existing?.fullName ?: "" } ?: (existing?.fullName ?: ""),
                        avatarUrl = (publicProfile?.avatarUrl ?: "").ifEmpty { existing?.avatarUrl ?: "" },
                        membershipStatus = when {
                            publicProfile != null && isRevokedOrSuspended -> "SUSPENDED"
                            publicProfile != null -> publicProfile.membershipStatus.ifEmpty { existing?.membershipStatus ?: "Non Vérifié" }
                            else -> existing?.membershipStatus ?: "Non Vérifié"
                        },
                        isVerified = when {
                            publicProfile != null && isRevokedOrSuspended -> false
                            publicProfile != null -> publicProfile.isVerified
                            else -> existing?.isVerified ?: false
                        },
                        community = publicProfile?.community?.ifEmpty { existing?.community ?: "" } ?: (existing?.community ?: ""),
                        expiryDate = resolvedExpiry,
                        dob = privateIdentity?.dob ?: (existing?.dob ?: ""),
                        residency = privateIdentity?.residency ?: (existing?.residency ?: ""),
                        passportNumber = privateIdentity?.passportNumber ?: (existing?.passportNumber ?: ""),
                        licenseNumber = privateIdentity?.licenseNumber ?: (existing?.licenseNumber ?: ""),
                        docType = privateIdentity?.docType ?: (existing?.docType ?: ""),
                        docNumber = privateIdentity?.docNumber ?: (existing?.docNumber ?: ""),
                        issuingCountry = privateIdentity?.issuingCountry ?: (existing?.issuingCountry ?: ""),
                        idNumber = publicProfile?.idNumber?.ifEmpty { existing?.idNumber?.takeIf { id -> id.isNotBlank() } ?: "IDM-${user.uid.take(8).uppercase()}" }
                            ?: (existing?.idNumber?.takeIf { id -> id.isNotBlank() } ?: "IDM-${user.uid.take(8).uppercase()}"),
                        lastSyncTime = existing?.lastSyncTime ?: 0L
                    )
                    if (existing == null || mergedProfile != existing) {
                        awaitUserProfileDao().insertUserProfile(
                            mergedProfile.copy(lastSyncTime = System.currentTimeMillis()).encrypted(cryptoManager)
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("EventViewModel", "Failed to refresh profile from Firestore (${e.javaClass.simpleName})")
            } finally {
                _isProfileLoading.value = false
            }
        }
    }

    fun loadFamilyMembers(force: Boolean = false) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        if (!force && familyMembersListenerRegistration != null && activeSyncUid == user.uid) {
            return
        }
        if (!force && _isBackgroundSyncEnabled.value && com.google.firebase.FirebaseApp.getApps(getApplication()).isNotEmpty()) {
            // Attach lazy real-time listener directly instead of issuing an extra initial .get() read.
            activeSyncUid = user.uid
            attachFamilyMembersListener(user.uid)
            return
        }
        lastFamilyMemberDoc = null
        FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("family_members")
            .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(familyMembersPageSize)
            .get()
            .addOnSuccessListener { snapshot ->
                val members = snapshot.documents.mapNotNull { doc ->
                    val obj = doc.toObject(com.example.data.FamilyMember::class.java)
                    if (obj != null) {
                        obj.copy(
                            fullName = cryptoManager.decrypt(obj.fullName) ?: obj.fullName,
                            dateOfBirth = cryptoManager.decrypt(obj.dateOfBirth) ?: obj.dateOfBirth,
                            relation = cryptoManager.decrypt(obj.relation) ?: obj.relation
                        )
                    } else null
                }
                lastFamilyMemberDoc = snapshot.documents.lastOrNull()
                lastFirstPageFamilyIds = members.map { it.id }.toSet()
                hasLoadedExtraFamilyPage = false
                _hasMoreFamilyMembers.value = snapshot.size() >= familyMembersPageSize.toInt()
                _familyMembers.value = members
            }
            .addOnFailureListener { e ->
                android.util.Log.w("EventViewModel", "Failed to load family members (${e.javaClass.simpleName})")
            }
    }

    fun loadMoreFamilyMembers() {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val cursor = lastFamilyMemberDoc ?: return
        if (!_hasMoreFamilyMembers.value || isLoadingMoreFamilyMembers) return
        isLoadingMoreFamilyMembers = true
        val familyPath = "users/${user.uid}/family_members"
        FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("family_members")
            .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .startAfter(cursor)
            .limit(familyMembersPageSize)
            .get()
            .addOnSuccessListener { snapshot ->
                isLoadingMoreFamilyMembers = false
                val nextMembers = snapshot.documents.mapNotNull { doc ->
                    val obj = doc.toObject(com.example.data.FamilyMember::class.java)
                    if (obj != null) {
                        obj.copy(
                            fullName = cryptoManager.decrypt(obj.fullName) ?: obj.fullName,
                            dateOfBirth = cryptoManager.decrypt(obj.dateOfBirth) ?: obj.dateOfBirth,
                            relation = cryptoManager.decrypt(obj.relation) ?: obj.relation
                        )
                    } else null
                }
                lastFamilyMemberDoc = snapshot.documents.lastOrNull() ?: lastFamilyMemberDoc
                _hasMoreFamilyMembers.value = snapshot.size() >= familyMembersPageSize.toInt()
                if (nextMembers.isNotEmpty()) {
                    hasLoadedExtraFamilyPage = true
                    _familyMembers.value = (_familyMembers.value + nextMembers).distinctBy { it.id }
                }
            }
            .addOnFailureListener { e ->
                isLoadingMoreFamilyMembers = false
                com.example.utils.handleFirestoreError(e, com.example.utils.FirestoreOperationType.LIST, familyPath)
            }
    }

    fun addFamilyMember(fullName: String, dateOfBirth: String, relation: String) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val db = FirebaseHelper.getFirestore(getApplication())
        val ref = db.collection("users").document(user.uid).collection("family_members").document()
        val member = try {
            com.example.data.FamilyMember(
                id = ref.id,
                fullName = cryptoManager.encryptOrThrow(fullName),
                dateOfBirth = cryptoManager.encryptOrThrow(dateOfBirth),
                relation = cryptoManager.encryptOrThrow(relation)
            )
        } catch (e: SecurityException) {
            android.util.Log.e("EventViewModel", "Refusing to store unencrypted family member (${e.javaClass.simpleName})")
            return
        }
        val batch = db.batch()
        batch.set(ref, member)
        val logEntry = stageBatchedActivityLog(
            db = db,
            batch = batch,
            actionType = "INFO",
            description = "Added encrypted family member profile."
        )
        batch.commit()
            .addOnSuccessListener {
                persistLocalActivityLog(logEntry)
            }
            .addOnFailureListener { e ->
                android.util.Log.w("EventViewModel", "Failed to add family member (${e.javaClass.simpleName})")
            }
    }

    fun removeFamilyMember(memberId: String) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val db = FirebaseHelper.getFirestore(getApplication())
        val memberRef = db.collection("users").document(user.uid)
            .collection("family_members").document(memberId)
        val batch = db.batch()
        batch.delete(memberRef)
        val logEntry = stageBatchedActivityLog(
            db = db,
            batch = batch,
            actionType = "INFO",
            description = "Removed encrypted family member profile."
        )
        batch.commit()
            .addOnSuccessListener {
                persistLocalActivityLog(logEntry)
            }
            .addOnFailureListener { e ->
                android.util.Log.w("EventViewModel", "Failed to remove family member (${e.javaClass.simpleName})")
            }
    }

    val allEvents: StateFlow<List<EventEntity>> = databaseReady
        .filterNotNull()
        .flatMapLatest { db -> EventRepository(db.eventDao()).allEvents }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    fun getMemberTickets(memberId: String): StateFlow<List<TicketEntity>> {
        return databaseReady
            .filterNotNull()
            .flatMapLatest { db -> EventRepository(db.eventDao()).getTicketsForMember(memberId) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000),
                initialValue = emptyList()
            )
    }

    fun createEvent(
        title: String,
        description: String,
        date: String,
        time: String,
        location: String,
        organizer: String,
        price: Double,
        maxTickets: Int
    ) {
        viewModelScope.launch {
            val event = EventEntity(
                title = title,
                description = description,
                date = date,
                time = time,
                location = location,
                organizer = organizer,
                price = price,
                maxTickets = maxTickets,
                availableTickets = maxTickets
            )
            awaitRepository().insertEvent(event)
            val (savedLat, savedLng, _) = com.example.network.ApiClient.getSessionManager().getLastSolarLocation()
            val userLat = if (savedLat != 0.0) savedLat else com.example.data.CommunityMapRepository.DEFAULT_LAT
            val userLng = if (savedLng != 0.0) savedLng else com.example.data.CommunityMapRepository.DEFAULT_LNG
            communityMapRepository.cacheEventAsPlace(awaitCachedPlaceDao(), event, userLat, userLng)
        }
    }

    fun updateMapSearchRadius(radiusMeters: Double) {
        _mapSearchRadiusMeters.value = radiusMeters.coerceIn(
            com.example.data.GooglePlacesMapService.MIN_RADIUS_METERS,
            com.example.data.GooglePlacesMapService.MAX_RADIUS_METERS
        )
    }

    fun fetchNearbyPlacesFromGoogle(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double = _mapSearchRadiusMeters.value,
        force: Boolean = false
    ) {
        val boundedRadius = radiusMeters.coerceIn(
            com.example.data.GooglePlacesMapService.MIN_RADIUS_METERS,
            com.example.data.GooglePlacesMapService.MAX_RADIUS_METERS
        )
        _mapSearchRadiusMeters.value = boundedRadius
        val key = String.format(java.util.Locale.US, "%.3f_%.3f_%.0f", latitude, longitude, boundedRadius)
        if (!force && lastPlacesQueryKey == key && _placesFetchState.value is com.example.data.PlacesFetchState.Success) {
            return
        }
        viewModelScope.launch {
            _placesFetchState.value = com.example.data.PlacesFetchState.Loading
            val lang = _language.value
            val result = googlePlacesMapService.fetchNearbyMosquesAndHalal(
                latitude = latitude,
                longitude = longitude,
                radiusMeters = boundedRadius,
                appLanguage = lang
            )
            result.onSuccess { places ->
                lastPlacesQueryKey = key
                _liveGooglePlaces.value = places
                val mosqueCount = places.count { it.type == com.example.data.CommunityPlaceType.MOSQUE }
                val halalCount = places.count {
                    it.type == com.example.data.CommunityPlaceType.HALAL_RESTAURANT ||
                        it.type == com.example.data.CommunityPlaceType.HALAL_MARKET
                }
                _placesFetchState.value = com.example.data.PlacesFetchState.Success(
                    count = places.size,
                    mosqueCount = mosqueCount,
                    halalCount = halalCount,
                    lastUpdatedAt = System.currentTimeMillis()
                )
                if (places.isNotEmpty()) {
                    try {
                        val entities = places.map { com.example.data.CachedPlaceEntity.fromCommunityPlace(it) }
                        awaitCachedPlaceDao().insertAll(entities)
                        _isMapPlacesCached.value = true
                    } catch (e: Throwable) {
                        android.util.Log.w("EventViewModel", "Failed to cache Google Places results: ${e.message}")
                    }
                }
            }.onFailure { err ->
                _placesFetchState.value = googlePlacesMapService.toErrorState(err, lang)
            }
        }
    }

    fun searchPlacesOnGoogle(
        query: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double = _mapSearchRadiusMeters.value
    ) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            fetchNearbyPlacesFromGoogle(latitude, longitude, radiusMeters, force = true)
            return
        }
        viewModelScope.launch {
            _placesFetchState.value = com.example.data.PlacesFetchState.Loading
            val lang = _language.value
            val result = googlePlacesMapService.searchPlacesByText(
                query = trimmed,
                latitude = latitude,
                longitude = longitude,
                radiusMeters = radiusMeters,
                appLanguage = lang
            )
            result.onSuccess { places ->
                lastPlacesQueryKey = null
                _liveGooglePlaces.value = places
                val mosqueCount = places.count { it.type == com.example.data.CommunityPlaceType.MOSQUE }
                val halalCount = places.count {
                    it.type == com.example.data.CommunityPlaceType.HALAL_RESTAURANT ||
                        it.type == com.example.data.CommunityPlaceType.HALAL_MARKET
                }
                _placesFetchState.value = com.example.data.PlacesFetchState.Success(
                    count = places.size,
                    mosqueCount = mosqueCount,
                    halalCount = halalCount,
                    lastUpdatedAt = System.currentTimeMillis(),
                    queryLabel = trimmed
                )
                if (places.isNotEmpty()) {
                    try {
                        val entities = places.map { com.example.data.CachedPlaceEntity.fromCommunityPlace(it) }
                        awaitCachedPlaceDao().insertAll(entities)
                        _isMapPlacesCached.value = true
                    } catch (e: Throwable) {
                        android.util.Log.w("EventViewModel", "Failed to cache Google Places search: ${e.message}")
                    }
                }
            }.onFailure { err ->
                _placesFetchState.value = googlePlacesMapService.toErrorState(err, lang)
            }
        }
    }

    fun refreshMapPlacesCache(
        userLat: Double = com.example.data.CommunityMapRepository.DEFAULT_LAT,
        userLng: Double = com.example.data.CommunityMapRepository.DEFAULT_LNG
    ) {
        viewModelScope.launch {
            try {
                val dbEvents = awaitRepository().allEvents.first()
                communityMapRepository.syncPlacesWithCache(awaitCachedPlaceDao(), userLat, userLng, dbEvents)
                _isMapPlacesCached.value = true
            } catch (e: Throwable) {
                android.util.Log.e("EventViewModel", "Failed to refresh map places cache: ${e.message}")
            }
        }
        fetchNearbyPlacesFromGoogle(userLat, userLng, force = true)
    }

    fun registerMemberForEvent(eventId: Int, memberId: String, memberEmail: String = "", onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            // Early verification check locally before hitting the Cloud Function
            if (!com.example.network.ApiClient.getSessionManager().isUserVerified()) {
                android.util.Log.w("EventViewModel", "Blocked: Unverified member attempted registration.")
                onResult(false)
                return@launch
            }
            val currentUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            if (currentUser == null) {
                android.util.Log.w("EventViewModel", "Blocked: Unauthenticated event registration attempt.")
                onResult(false)
                return@launch
            }

            try {
                val payload = hashMapOf(
                    "eventId" to eventId.toString(),
                    "memberId" to memberId
                )
                val response = com.google.firebase.functions.FirebaseFunctions.getInstance()
                    .getHttpsCallable("registerForEvent")
                    .call(payload)
                    .await()

                @Suppress("UNCHECKED_CAST")
                val resultData = response.data as? Map<String, Any?>
                val status = (resultData?.get("status") as? String).orEmpty().uppercase()
                val registered = resultData?.get("registered") as? Boolean ?: false
                val scanCode = (resultData?.get("scanCode") as? String).orEmpty()

                if (!registered || status != "CONFIRMED" || scanCode.isBlank()) {
                    if (status == "WAITLISTED") {
                        awaitRepository().joinWaitlist(eventId, memberId)
                    }
                    onResult(false)
                    return@launch
                }

                val ticket = TicketEntity(
                    eventId = eventId,
                    memberId = memberId,
                    scanCode = scanCode,
                    status = "Valid"
                )
                val success = awaitRepository().registerForEvent(ticket)
                if (success) {
                    val event = awaitRepository().getEventById(eventId)
                    event?.let {
                        if (memberEmail.isNotBlank()) {
                            EmailService.sendConfirmationEmail(memberEmail, it.title)
                        }
                    }
                }
                onResult(success)
            } catch (e: Exception) {
                android.util.Log.e("EventViewModel", "registerForEvent Cloud Function failed: ${e.message}")
                onResult(false)
            }
        }
    }

    fun cancelEventRegistration(eventId: Int, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val currentUser = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser
            if (currentUser == null) {
                onResult(false)
                return@launch
            }
            try {
                val response = com.google.firebase.functions.FirebaseFunctions.getInstance()
                    .getHttpsCallable("cancelEventRegistration")
                    .call(hashMapOf("eventId" to eventId.toString()))
                    .await()
                @Suppress("UNCHECKED_CAST")
                val data = response.data as? Map<String, Any?>
                onResult(data?.get("canceled") as? Boolean ?: false)
            } catch (e: Exception) {
                android.util.Log.e("EventViewModel", "cancelEventRegistration failed: ${e.message}")
                onResult(false)
            }
        }
    }

    fun joinWaitlist(eventId: Int, memberId: String, memberEmail: String = "", onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (!com.example.network.ApiClient.getSessionManager().isUserVerified()) {
                onResult(false)
                return@launch
            }
            val success = awaitRepository().joinWaitlist(eventId, memberId)
            if (success) {
                val event = awaitRepository().getEventById(eventId)
                event?.let {
                    if (memberEmail.isNotBlank()) {
                        EmailService.sendWaitlistJoinedEmail(memberEmail, it.title)
                    }
                }
            }
            onResult(success)
        }
    }

    fun clearSyncStatusMessage() {
        _syncStatusMessage.value = null
    }

    fun forceCloudSync() {
        val now = System.currentTimeMillis()
        _lastBackgroundSyncTime.value = now
        com.example.network.ApiClient.getSessionManager().saveLastSyncTime(now)
        setupRealtimeIdentitySync()
        checkSyncConflicts()
        loadUserActivityLogs()
    }

    fun dismissConflict() {
        _syncConflict.value = null
    }

    fun checkSyncConflicts() {
        val user = FirebaseAuth.getInstance().currentUser ?: run {
            _syncStatusMessage.value = "Veuillez vous connecter pour vérifier la synchronisation."
            return
        }

        viewModelScope.launch {
            try {
                _syncStatusMessage.value = "Vérification de la synchronisation Room <-> Firestore..."
                val userDocRef = FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)

                val (publicSnap, privateSnap) = coroutineScope {
                    val publicDeferred = async { userDocRef.get().await() }
                    val privateDeferred = async {
                        userDocRef.collection("private_profile").document("identity").get().await()
                    }
                    publicDeferred.await() to privateDeferred.await()
                }
                val publicProfile = publicSnap.toObject(com.example.data.PublicProfile::class.java)
                val privateIdentity = privateSnap.toObject(com.example.data.PrivateIdentity::class.java)?.decrypted(cryptoManager)

                val local = awaitUserProfileDao().getUserProfileSync(user.uid)?.decrypted(cryptoManager)
                val cloudProfile = com.example.data.UserProfileEntity(
                    uid = user.uid,
                    fullName = publicProfile?.fullName ?: "",
                    avatarUrl = publicProfile?.avatarUrl ?: "",
                    membershipStatus = publicProfile?.membershipStatus ?: "Non Vérifié",
                    isVerified = publicProfile?.isVerified ?: false,
                    community = publicProfile?.community ?: "",
                    expiryDate = publicProfile?.expiryDate ?: (privateIdentity?.expiryDate ?: ""),
                    dob = privateIdentity?.dob ?: "",
                    residency = privateIdentity?.residency ?: "",
                    passportNumber = privateIdentity?.passportNumber ?: "",
                    licenseNumber = privateIdentity?.licenseNumber ?: "",
                    docType = privateIdentity?.docType ?: "",
                    docNumber = privateIdentity?.docNumber ?: "",
                    issuingCountry = privateIdentity?.issuingCountry ?: "",
                    idNumber = local?.idNumber?.takeIf { it.isNotBlank() } ?: "IDM-${user.uid.take(8).uppercase()}",
                    lastSyncTime = System.currentTimeMillis()
                )

                if (local == null) {
                    awaitUserProfileDao().insertUserProfile(cloudProfile.encrypted(cryptoManager))
                    _syncStatusMessage.value = "Données Cloud synchronisées dans la base Room locale."
                } else {
                    val diffs = mutableListOf<String>()
                    if (local.fullName.trim() != cloudProfile.fullName.trim() && cloudProfile.fullName.isNotEmpty()) {
                        diffs.add("Nom complet : Local = '${local.fullName}', Cloud = '${cloudProfile.fullName}'")
                    }
                    if (local.community.trim() != cloudProfile.community.trim() && cloudProfile.community.isNotEmpty()) {
                        diffs.add("Délégation/Commune : Local = '${local.community}', Cloud = '${cloudProfile.community}'")
                    }
                    if (local.dob.trim() != cloudProfile.dob.trim() && cloudProfile.dob.isNotEmpty()) {
                        diffs.add("Date de naissance : Local = '${local.dob}', Cloud = '${cloudProfile.dob}'")
                    }
                    if (local.residency.trim() != cloudProfile.residency.trim() && cloudProfile.residency.isNotEmpty()) {
                        diffs.add("Pays de résidence : Local = '${local.residency}', Cloud = '${cloudProfile.residency}'")
                    }
                    if (local.docNumber.trim() != cloudProfile.docNumber.trim() && cloudProfile.docNumber.isNotEmpty()) {
                        diffs.add("N° Document : Local = '${local.docNumber}', Cloud = '${cloudProfile.docNumber}'")
                    }

                    if (diffs.isNotEmpty()) {
                        _syncConflict.value = com.example.data.SyncConflict(
                            type = com.example.data.SyncConflictType.ProfileConflict(
                                localProfile = local,
                                cloudProfile = cloudProfile,
                                differences = diffs
                            )
                        )
                        _syncStatusMessage.value = null
                    } else {
                        _syncStatusMessage.value = "✅ Parfait ! Base Room et Firestore Cloud sont 100% synchronisées."
                    }
                }
            } catch (e: Exception) {
                _syncStatusMessage.value = "Erreur lors de la vérification : ${e.localizedMessage}"
            }
        }
    }

    fun resolveConflictUseLocal(conflict: com.example.data.SyncConflict) {
        viewModelScope.launch {
            val user = FirebaseAuth.getInstance().currentUser ?: return@launch
            when (val type = conflict.type) {
                is com.example.data.SyncConflictType.ProfileConflict -> {
                    val local = type.localProfile
                    try {
                        val db = FirebaseHelper.getFirestore(getApplication())
                        val userRef = db.collection("users").document(user.uid)
                        val privateRef = userRef.collection("private_profile").document("identity")
                        // Write only non-protected user-editable profile fields atomically via WriteBatch.
                        val now = System.currentTimeMillis()
                        val safeAvatarUrl = local.avatarUrl
                            ?.takeIf { it.isEmpty() || (it.startsWith("https://") && it.length <= 2048) }
                            ?: ""
                        val publicMap = mapOf(
                            "fullName" to local.fullName,
                            "community" to local.community,
                            "avatarUrl" to safeAvatarUrl,
                            "expiryDate" to local.expiryDate,
                            "updatedAt" to now
                        )

                        val privateIdentityObj = com.example.data.PrivateIdentity(
                            dob = local.dob,
                            residency = local.residency,
                            passportNumber = local.passportNumber,
                            licenseNumber = local.licenseNumber,
                            docType = local.docType,
                            docNumber = local.docNumber,
                            issuingCountry = local.issuingCountry,
                            expiryDate = local.expiryDate,
                            updatedAt = now
                        ).encrypted(cryptoManager)

                        val batch = db.batch()
                            .set(userRef, publicMap, com.google.firebase.firestore.SetOptions.merge())
                            .set(privateRef, privateIdentityObj, com.google.firebase.firestore.SetOptions.merge())
                        val logEntry = stageBatchedActivityLog(
                            db = db,
                            batch = batch,
                            actionType = "SYNC_RESOLVED",
                            description = "Conflict resolved using local Room profile"
                        )
                        batch.commit()
                            .addOnSuccessListener {
                                persistLocalActivityLog(logEntry)
                            }
                            .addOnFailureListener { e ->
                                android.util.Log.w("EventViewModel", "Failed to commit conflict resolution batch (${e.javaClass.simpleName})")
                            }

                        val updatedLocal = local.copy(lastSyncTime = System.currentTimeMillis())
                        awaitUserProfileDao().insertUserProfile(updatedLocal.encrypted(cryptoManager))

                        _syncConflict.value = null
                        _syncStatusMessage.value = "Succès : La version locale (Room) a écrasé la version Cloud (Firestore)."
                    } catch (e: Exception) {
                        _syncStatusMessage.value = "Erreur lors de la synchronisation vers Cloud : ${e.localizedMessage}"
                    }
                }
                is com.example.data.SyncConflictType.DocumentConflict -> {
                    _syncConflict.value = null
                    _syncStatusMessage.value = "Version locale des documents conservée."
                }
            }
        }
    }

    fun resolveConflictUseCloud(conflict: com.example.data.SyncConflict) {
        viewModelScope.launch {
            val user = FirebaseAuth.getInstance().currentUser ?: return@launch
            when (val type = conflict.type) {
                is com.example.data.SyncConflictType.ProfileConflict -> {
                    val cloud = type.cloudProfile
                    try {
                        val cloudWithSyncTime = cloud.copy(lastSyncTime = System.currentTimeMillis())
                        awaitUserProfileDao().insertUserProfile(cloudWithSyncTime.encrypted(cryptoManager))

                        updateProfileFullName(cloud.fullName)
                        updateProfileCommunityAffiliation(cloud.community)
                        updateProfileDob(cloud.dob)
                        updateProfileResidency(cloud.residency)
                        updateProfilePassportNumber(cloud.passportNumber)
                        updateProfileLicenseNumber(cloud.licenseNumber)
                        updateProfileDocType(cloud.docType)
                        updateProfileDocNumber(cloud.docNumber)
                        updateProfileIssuingCountry(cloud.issuingCountry)
                        updateProfileExpiryDate(cloud.expiryDate)

                        _syncConflict.value = null
                        _syncStatusMessage.value = "Succès : La base locale (Room) a été mise à jour avec la version Cloud (Firestore)."
                        logActivity("SYNC_RESOLVED", "Conflict resolved using cloud Firestore profile")
                    } catch (e: Exception) {
                        _syncStatusMessage.value = "Erreur lors de la mise à jour locale : ${e.localizedMessage}"
                    }
                }
                is com.example.data.SyncConflictType.DocumentConflict -> {
                    _syncConflict.value = null
                    _syncStatusMessage.value = "Base locale mise à jour depuis le Cloud."
                }
            }
        }
    }

    fun cancelTicket(ticket: TicketEntity) {
        viewModelScope.launch {
            val promotedWaitlistEntry = awaitRepository().cancelTicketAndProcessWaitlist(ticket)
            if (promotedWaitlistEntry != null) {
                val event = awaitRepository().getEventById(ticket.eventId)
                if (event != null) {
                    logActivity(
                        "WAITLIST_PROMOTED",
                        "Membre ${promotedWaitlistEntry.memberId} promu sur l'événement : ${event.title}"
                    )
                }
            }
        }
    }

    fun clearBackupStatusMessage() {
        _backupStatusMessage.value = null
    }

    fun backupRoomDatabaseToCloud() {
        val user = FirebaseAuth.getInstance().currentUser ?: run {
            _backupStatusMessage.value = "Veuillez vous connecter pour effectuer la sauvegarde."
            return
        }

        _isBackingUp.value = true
        _backupStatusMessage.value = "Chiffrement et sauvegarde de la base Room en cours..."

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val profile = awaitUserProfileDao().getUserProfileSync(user.uid)
                val docs = try { awaitDocumentDao().getAllDocuments().first() } catch (e: Exception) { emptyList() }
                val logs = try { awaitActivityLogDao().getAllLogs().first() } catch (e: Exception) { emptyList() }
                val posts = try { awaitCommunityPostDao().getAllPosts().first() } catch (e: Exception) { emptyList() }

                val backupDump = com.example.data.RoomDatabaseBackup(
                    backupTimestamp = System.currentTimeMillis(),
                    uid = user.uid,
                    userProfile = profile,
                    documents = docs,
                    activityLogs = logs,
                    communityPosts = posts
                )

                val moshi = com.squareup.moshi.Moshi.Builder()
                    .add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory())
                    .build()
                val adapter = moshi.adapter(com.example.data.RoomDatabaseBackup::class.java)

                val jsonString = adapter.toJson(backupDump)
                val encryptedBlob = cryptoManager.encryptOrThrow(jsonString)
                if (encryptedBlob.toByteArray(Charsets.UTF_8).size > 950_000) {
                    _backupStatusMessage.value = "⚠️ Sauvegarde trop volumineuse pour Firestore (limite 1 Mo). Exportez une sauvegarde locale chiffrée."
                    _isBackingUp.value = false
                    return@launch
                }

                val backupDoc = mapOf(
                    "backupTimestamp" to System.currentTimeMillis(),
                    "backupDate" to java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()),
                    "encryptedJsonBlob" to encryptedBlob,
                    "recordsCount" to (docs.size + logs.size + posts.size + (if (profile != null) 1 else 0)),
                    "encryptedWith" to "AES-256-GCM (Android KeyStore)",
                    "appVersion" to "1.0.0"
                )

                val db = FirebaseHelper.getFirestore(getApplication())
                val backupRef = db.collection("users").document(user.uid)
                    .collection("room_backups").document("latest")
                val batch = db.batch()
                batch.set(backupRef, backupDoc)
                val logEntry = stageBatchedActivityLog(
                    db = db,
                    batch = batch,
                    actionType = "BACKUP_DATABASE_SUCCESS",
                    description = "Encrypted Room DB state backup uploaded to Firestore"
                )
                batch.commit()
                    .addOnSuccessListener {
                        _backupStatusMessage.value = "✅ Sauvegarde de la base Room chiffrée et envoyée sur Firestore avec succès !"
                        _isBackingUp.value = false
                        persistLocalActivityLog(logEntry)
                    }
                    .addOnFailureListener { e ->
                        _backupStatusMessage.value = "❌ Échec de la sauvegarde sur Firestore : ${e.localizedMessage}"
                        _isBackingUp.value = false
                    }
            } catch (e: Exception) {
                _backupStatusMessage.value = "❌ Erreur de traitement de la base Room : ${e.localizedMessage}"
                _isBackingUp.value = false
            }
        }
    }

    fun restoreRoomDatabaseFromCloud() {
        val user = FirebaseAuth.getInstance().currentUser ?: run {
            _backupStatusMessage.value = "Veuillez vous connecter pour restaurer vos données."
            return
        }

        _isBackingUp.value = true
        _backupStatusMessage.value = "Téléchargement de la sauvegarde chiffrée depuis Firestore..."

        FirebaseHelper.getFirestore(getApplication()).collection("users").document(user.uid)
            .collection("room_backups").document("latest")
            .get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    _backupStatusMessage.value = "Aucune sauvegarde trouvée sur Firestore Cloud."
                    _isBackingUp.value = false
                    return@addOnSuccessListener
                }

                val encryptedBlob = snap.getString("encryptedJsonBlob")
                if (encryptedBlob.isNullOrEmpty()) {
                    _backupStatusMessage.value = "Document de sauvegarde corrompu ou vide."
                    _isBackingUp.value = false
                    return@addOnSuccessListener
                }

                viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        val decryptedJson = cryptoManager.decrypt(encryptedBlob)
                        if (decryptedJson.isNullOrEmpty()) {
                            _backupStatusMessage.value = "❌ Échec du déchiffrement de la sauvegarde."
                            _isBackingUp.value = false
                            return@launch
                        }

                        val moshi = com.squareup.moshi.Moshi.Builder()
                            .add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory())
                            .build()
                        val adapter = moshi.adapter(com.example.data.RoomDatabaseBackup::class.java)
                        val backup = adapter.fromJson(decryptedJson)

                        if (backup != null) {
                            backup.userProfile?.let { awaitUserProfileDao().insertUserProfile(it) }
                            if (backup.documents.isNotEmpty()) {
                                awaitDocumentDao().insertAll(backup.documents)
                            }
                            for (log in backup.activityLogs) {
                                awaitActivityLogDao().insertLog(log)
                            }
                            for (post in backup.communityPosts) {
                                awaitCommunityPostDao().insertPost(post)
                            }

                            _backupStatusMessage.value = "✅ Base Room restaurée avec succès depuis la sauvegarde Cloud !"
                            _isBackingUp.value = false
                            logActivity("RESTORE_DATABASE_SUCCESS", "Restored Room DB from Firestore encrypted backup")
                        } else {
                            _backupStatusMessage.value = "Format de sauvegarde invalide."
                            _isBackingUp.value = false
                        }
                    } catch (e: Exception) {
                        _backupStatusMessage.value = "Erreur lors de la restauration : ${e.localizedMessage}"
                        _isBackingUp.value = false
                    }
                }
            }
            .addOnFailureListener { e ->
                _backupStatusMessage.value = "Échec de récupération de la sauvegarde : ${e.localizedMessage}"
                _isBackingUp.value = false
            }
    }

    override fun onCleared() {
        super.onCleared()
        privacySaveJob?.cancel()
        privacySaveJob = null
        stopRealtimeIdentitySync()
        stopRealtimeSecurityStatusListener()
    }

    // --- Secure Local Encrypted JSON Backup Implementation ---
    fun clearLocalBackupStatusMessage() {
        _localBackupStatusMessage.value = null
    }

    fun setAutoLocalBackupEnabled(enabled: Boolean) {
        _isAutoLocalBackupEnabled.value = enabled
        com.example.network.ApiClient.getSessionManager().saveAutoLocalBackupEnabled(enabled)
        com.example.network.ApiClient.getSessionManager().addSecurityAuditLog(
            "Sauvegarde Locale Auto",
            if (enabled) "Sauvegarde locale automatique activée" else "Sauvegarde locale automatique désactivée"
        )
    }

    fun refreshLocalBackupList(context: Context? = null) {
        val ctx = context ?: getApplication<Application>()
        try {
            val backupDir = File(ctx.filesDir, "backups")
            if (backupDir.exists()) {
                val files = backupDir.listFiles { file -> file.isFile && file.name.endsWith(".json") && file.name.startsWith("idmuslim_backup_") }
                    ?.sortedByDescending { it.lastModified() }
                    ?: emptyList()
                _localBackupFiles.value = files
            } else {
                _localBackupFiles.value = emptyList()
            }
        } catch (e: Exception) {
            _localBackupFiles.value = emptyList()
        }
    }

    fun triggerSecureLocalBackup(
        context: Context? = null,
        onComplete: ((File?, String?) -> Unit)? = null
    ) {
        val ctx = context ?: getApplication<Application>()
        val user = FirebaseAuth.getInstance().currentUser
        val uid = user?.uid ?: "local_user"
        val sessionManager = com.example.network.ApiClient.getSessionManager()

        _isLocalBackingUp.value = true
        _localBackupStatusMessage.value = "Génération de l'archive JSON chiffrée en cours..."

        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // 1. Gather all profile and identity records
                val roomProfile = awaitUserProfileDao().getUserProfileSync(uid)
                val docs = try { awaitDocumentDao().getAllDocuments().first() } catch (e: Exception) { emptyList() }
                val auditLogs = sessionManager.getSecurityAuditLogs()

                val memberId = roomProfile?.idNumber?.ifBlank { "IDM-${(10000..99999).random()}" } ?: "IDM-${(10000..99999).random()}"
                val fullName = (roomProfile?.fullName?.takeIf { it.isNotBlank() }) ?: (sessionManager.getProfileFullName() ?: "Membre IDMuslim")
                val title = roomProfile?.community?.takeIf { it.isNotBlank() } ?: "Membre IDMuslim"
                val email = sessionManager.getUserEmail()
                val phone = ""
                val birthDate = (roomProfile?.dob?.takeIf { it.isNotBlank() }) ?: (sessionManager.getProfileDob() ?: "")
                val bloodType = "O+"
                val city = (roomProfile?.residency?.takeIf { it.isNotBlank() }) ?: (sessionManager.getProfileResidency() ?: "")
                val emergencyContact = ""
                val avatarUrl = (roomProfile?.avatarUrl?.takeIf { it.isNotBlank() }) ?: (sessionManager.getProfilePhotoBase64() ?: "")
                val isVerified = roomProfile?.isVerified ?: sessionManager.isUserVerified()
                val verificationStatus = (roomProfile?.membershipStatus?.takeIf { it.isNotBlank() }) ?: sessionManager.getVerificationStatus()
                val membershipTier = com.example.ads.AdsEligibilityManager.normalizeTier(_membershipTier.value)
                    .takeIf { it != "STANDARD" }
                    ?: if (isVerified) "EMERALD" else "STANDARD"
                val issueDate = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
                val expiryDate = (roomProfile?.expiryDate?.takeIf { it.isNotBlank() }) ?: (sessionManager.getExpiryDate() ?: "2029-12-31")
                val nfcSerial = "NFC-${UUID.randomUUID().toString().take(8).uppercase()}"
                val identityHash = UUID.randomUUID().toString()
                val publicKey = "04:${UUID.randomUUID().toString().replace("-", "")}"

                val privacySettingsMap = mapOf(
                    "privacyMode" to privacyMode.value,
                    "biometricLockEnabled" to biometricLockEnabled.value,
                    "screenSecurityEnabled" to screenSecurityEnabled.value,
                    "showEmail" to showEmail.value,
                    "shareLocation" to shareLocation.value,
                    "shareData" to shareData.value,
                    "allowNotifications" to allowNotifications.value,
                    "shareLinkFullName" to shareLinkFullName.value,
                    "shareLinkPhoto" to shareLinkPhoto.value,
                    "shareLinkDob" to shareLinkDob.value,
                    "shareLinkResidency" to shareLinkResidency.value,
                    "shareLinkCommunity" to shareLinkCommunity.value,
                    "shareLinkStatus" to shareLinkStatus.value
                )

                val payload = DecryptedIdentityPayload(
                    memberId = memberId,
                    fullName = fullName,
                    title = title,
                    email = email,
                    phone = phone,
                    birthDate = birthDate,
                    bloodType = bloodType,
                    city = city,
                    emergencyContact = emergencyContact,
                    avatarUrl = avatarUrl,
                    isVerified = isVerified,
                    verificationStatus = verificationStatus,
                    membershipTier = membershipTier,
                    issueDate = issueDate,
                    expiryDate = expiryDate,
                    nfcSerial = nfcSerial,
                    identityHash = identityHash,
                    publicKey = publicKey,
                    userProfile = roomProfile,
                    documents = docs,
                    securityLogs = auditLogs,
                    privacySettings = privacySettingsMap
                )

                // 2. Moshi serialization of plain identity payload
                val moshi = com.squareup.moshi.Moshi.Builder()
                    .add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory())
                    .build()
                val payloadAdapter = moshi.adapter(DecryptedIdentityPayload::class.java)
                val payloadJson = payloadAdapter.toJson(payload)

                // 3. Compute SHA-256 Checksum of the plain payload
                val md = MessageDigest.getInstance("SHA-256")
                val hashBytes = md.digest(payloadJson.toByteArray(Charsets.UTF_8))
                val checksumHex = hashBytes.joinToString("") { "%02x".format(it) }

                // 4. Encrypt payload with AES-256-GCM via CryptoManager (fail closed)
                val encryptedBlob = cryptoManager.encryptOrThrow(payloadJson)

                val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
                val timestamp = System.currentTimeMillis()
                val fileDateId = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                val backupId = "IDM-BAK-$fileDateId"

                val publicSummary = LocalBackupPublicSummary(
                    memberId = memberId,
                    fullName = fullName,
                    membershipTier = membershipTier,
                    verificationStatus = verificationStatus,
                    isVerified = isVerified,
                    issueDate = issueDate,
                    expiryDate = expiryDate
                )

                val backupPackage = EncryptedLocalIdBackup(
                    backupId = backupId,
                    appName = "IDMuslim Digital ID",
                    backupType = "SECURE_LOCAL_ENCRYPTED_JSON",
                    formatVersion = "2.1",
                    generatedTimestamp = timestamp,
                    generatedDate = dateStr,
                    encryptionAlgorithm = "AES-256-GCM (Android KeyStore)",
                    integrityChecksumSha256 = checksumHex,
                    recordsCount = 1 + docs.size + auditLogs.size,
                    publicSummary = publicSummary,
                    encryptedIdentityPayload = encryptedBlob
                )

                val backupPackageAdapter = moshi.adapter(EncryptedLocalIdBackup::class.java)
                val backupJsonString = backupPackageAdapter.indent("  ").toJson(backupPackage)

                // 5. Write strictly to app-private internal storage (excluded from Auto Backup)
                val backupDir = File(ctx.filesDir, "backups")
                if (!backupDir.exists()) {
                    backupDir.mkdirs()
                }

                val backupFile = File(backupDir, "idmuslim_backup_${fileDateId}.json")
                backupFile.writeText(backupJsonString, Charsets.UTF_8)

                // Also maintain latest file
                val latestFile = File(backupDir, "idmuslim_backup_latest.json")
                latestFile.writeText(backupJsonString, Charsets.UTF_8)

                val fileSize = backupFile.length()

                // 6. Update preferences & Audit log
                sessionManager.saveLastLocalBackupTime(timestamp)
                sessionManager.saveLastLocalBackupPath(backupFile.absolutePath)
                sessionManager.saveLastLocalBackupSize(fileSize)
                sessionManager.addSecurityAuditLog(
                    "Sauvegarde Locale Chiffrée",
                    "Fichier JSON (${backupFile.name}, ${fileSize} octets) généré avec clé AES-256-GCM."
                )

                _lastLocalBackupTime.value = timestamp
                _lastLocalBackupFilePath.value = backupFile.absolutePath
                _lastLocalBackupFileSize.value = fileSize
                _isLocalBackingUp.value = false
                val successMsg = "✅ Sauvegarde locale chiffrée générée (${backupFile.name}, ${(fileSize / 1024) + 1} Ko) !"
                _localBackupStatusMessage.value = successMsg

                refreshLocalBackupList(ctx)

                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onComplete?.invoke(backupFile, null)
                }
            } catch (e: Exception) {
                _isLocalBackingUp.value = false
                val errorMsg = "❌ Échec de la sauvegarde locale : ${e.localizedMessage}"
                _localBackupStatusMessage.value = errorMsg
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onComplete?.invoke(null, errorMsg)
                }
            }
        }
    }

    fun exportOrShareLocalBackupFile(context: Context, file: File) {
        try {
            if (!file.exists()) {
                android.widget.Toast.makeText(context, "Le fichier de sauvegarde n'existe plus", android.widget.Toast.LENGTH_SHORT).show()
                return
            }

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Sauvegarde Chiffrée IDMuslim - ${file.name}")
                putExtra(Intent.EXTRA_TEXT, "Voici votre sauvegarde d'identité numérique IDMuslim chiffrée en AES-256-GCM pour vos archives personnelles.")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Exporter / Archiver la sauvegarde JSON"))
            com.example.network.ApiClient.getSessionManager().addSecurityAuditLog(
                "Export Sauvegarde Locale",
                "Partage / Export du fichier de sauvegarde chiffré ${file.name}"
            )
        } catch (e: Exception) {
            android.widget.Toast.makeText(context, "Erreur lors du partage : ${e.localizedMessage}", android.widget.Toast.LENGTH_LONG).show()
        }
    }

    fun restoreFromLocalBackupFile(context: Context, file: File, onComplete: (Boolean, String) -> Unit) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                if (!file.exists()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onComplete(false, "Fichier introuvable.")
                    }
                    return@launch
                }

                val jsonContent = file.readText(Charsets.UTF_8)
                val moshi = com.squareup.moshi.Moshi.Builder()
                    .add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory())
                    .build()
                val backupAdapter = moshi.adapter(EncryptedLocalIdBackup::class.java)
                val backupPackage = backupAdapter.fromJson(jsonContent)

                if (backupPackage == null || backupPackage.encryptedIdentityPayload.isEmpty()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onComplete(false, "Fichier de sauvegarde invalide ou vide.")
                    }
                    return@launch
                }

                val decryptedJson = cryptoManager.decrypt(backupPackage.encryptedIdentityPayload)
                if (decryptedJson.isNullOrEmpty()) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onComplete(false, "Impossible de déchiffrer la sauvegarde avec la clé de sécurité locale.")
                    }
                    return@launch
                }

                // Verify Checksum
                val md = MessageDigest.getInstance("SHA-256")
                val hashBytes = md.digest(decryptedJson.toByteArray(Charsets.UTF_8))
                val calculatedChecksum = hashBytes.joinToString("") { "%02x".format(it) }

                if (backupPackage.integrityChecksumSha256.isNotEmpty() &&
                    !backupPackage.integrityChecksumSha256.equals(calculatedChecksum, ignoreCase = true)
                ) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onComplete(false, "Avertissement d'intégrité : Le checksum SHA-256 ne correspond pas.")
                    }
                    return@launch
                }

                val payloadAdapter = moshi.adapter(DecryptedIdentityPayload::class.java)
                val payload = payloadAdapter.fromJson(decryptedJson)

                if (payload != null) {
                    val sessionManager = com.example.network.ApiClient.getSessionManager()
                    payload.userProfile?.let { awaitUserProfileDao().insertUserProfile(it) }
                    if (payload.documents.isNotEmpty()) {
                        awaitDocumentDao().insertAll(payload.documents)
                    }

                    sessionManager.saveProfileFullName(payload.fullName)
                    sessionManager.saveProfileDob(payload.birthDate)
                    sessionManager.saveProfileResidency(payload.city)
                    sessionManager.saveVerificationStatus(payload.verificationStatus)
                    sessionManager.setVerifiedStatus(payload.isVerified)

                    sessionManager.addSecurityAuditLog(
                        "Restauration Locale",
                        "Restauration réussie des données depuis le fichier JSON ${file.name}"
                    )

                    _localBackupStatusMessage.value = "✅ Données restaurées avec succès depuis ${file.name} !"

                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onComplete(true, "Restauration réussie (${payload.documents.size} documents, profil restauré) !")
                    }
                } else {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onComplete(false, "Format interne de données non reconnu.")
                    }
                }
            } catch (e: Exception) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onComplete(false, "Erreur lors de la restauration : ${e.localizedMessage}")
                }
            }
        }
    }

    fun deleteLocalBackupFile(context: Context, file: File) {
        try {
            if (file.exists()) {
                file.delete()
            }
            refreshLocalBackupList(context)
            _localBackupStatusMessage.value = "Fichier ${file.name} supprimé."
        } catch (e: Exception) {
            _localBackupStatusMessage.value = "Erreur lors de la suppression : ${e.localizedMessage}"
        }
    }

    // ==========================================
    // Membership & Subscription Management
    // ==========================================

    fun updateMembershipTier(
        tier: String,
        billingCycle: String = "ANNUAL",
        paymentMethod: String = "CARD",
        transactionRef: String = "",
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            val sessionManager = com.example.network.ApiClient.getSessionManager()
            sessionManager.saveMembershipTier(tier)
            sessionManager.saveMembershipBillingCycle(billingCycle)
            sessionManager.saveLastPaymentMethod(paymentMethod)
            if (transactionRef.isNotEmpty()) {
                sessionManager.saveLastTransactionRef(transactionRef)
            }

            val durationMillis = if (billingCycle.equals("ANNUAL", ignoreCase = true)) {
                365L * 24 * 60 * 60 * 1000
            } else {
                30L * 24 * 60 * 60 * 1000
            }
            val expiry = System.currentTimeMillis() + durationMillis
            sessionManager.saveMembershipExpiryTimestamp(expiry)

            _membershipTier.value = tier
            _membershipBillingCycle.value = billingCycle
            _membershipExpiryTimestamp.value = expiry

            // Automatically grant PDF & security privileges if upgraded to Emerald or Waqf
            if (tier != "STANDARD") {
                sessionManager.saveHasPaidForPdf(true)
                _hasPaidForPdf.value = true
                val methodLabel = when (paymentMethod.uppercase()) {
                    "PAYPAL" -> "PayPal"
                    "CRYPTO" -> "Crypto (USDT/BTC)"
                    "GOOGLE_PAY" -> "Google Pay"
                    else -> "Carte Bancaire"
                }
                logActivity("MEMBERSHIP_UPGRADE", "Adhésion mise à niveau vers $tier ($billingCycle) via $methodLabel")
            }

            // Membership tier/status/expiry are server-authoritative fields written exclusively by verified payment Cloud Functions.

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onSuccess()
            }
        }
    }

    /**
     * Executes subscription renewal or plan upgrade via the Stripe Android SDK gateway.
     * Safely updates local session, generates payment ledger entries, and syncs Firestore.
     */
    fun processStripeSubscriptionRenewal(
        context: Context,
        cardHolderName: String,
        cardNumber: String,
        expMonth: Int,
        expYear: Int,
        cvc: String,
        tier: String,
        billingCycle: String,
        amountEur: Double,
        isRenewal: Boolean = false,
        onResult: (com.example.payment.StripePaymentResult) -> Unit = {}
    ) {
        viewModelScope.launch {
            val gateway = com.example.payment.StripePaymentGateway.getInstance(context)
            val result = gateway.processSubscriptionPayment(
                cardHolderName = cardHolderName,
                cardNumber = cardNumber,
                expMonth = expMonth,
                expYear = expYear,
                cvc = cvc,
                tier = tier,
                billingCycle = billingCycle,
                amountEur = amountEur,
                isRenewal = isRenewal
            )

            if (result is com.example.payment.StripePaymentResult.Success) {
                _membershipTier.value = result.tier
                _membershipBillingCycle.value = result.billingCycle
                _membershipExpiryTimestamp.value = result.expiryTimestamp
                _membershipAutoRenew.value = true
                if (result.tier != "STANDARD") {
                    _hasPaidForPdf.value = true
                }
                val renewalPrefix = if (result.isRenewal) "Renouvellement" else "Souscription"
                logActivity("STRIPE_PAYMENT_SUCCESS", "$renewalPrefix ${result.tier} (${result.billingCycle}) validé par Stripe SDK [${result.paymentIntentId}]")
            }

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    /**
     * Prepares a PayPal subscription order or executes verified Sandbox PayPal activation
     * without PayPal HostedButtons / USD configuration errors.
     */
    fun preparePayPalSubscriptionRenewal(
        context: Context,
        payerEmail: String,
        tier: String,
        billingCycle: String,
        amountEur: Double,
        isRenewal: Boolean = false,
        installment4X: Boolean = false,
        onPrepared: (com.example.payment.PayPalOrderPreparationResult) -> Unit
    ) {
        viewModelScope.launch {
            val gateway = com.example.payment.PayPalPaymentGateway.getInstance(context)
            val result = gateway.prepareSubscriptionPayment(
                payerEmail = payerEmail,
                tier = tier,
                billingCycle = billingCycle,
                amountEur = amountEur,
                isRenewal = isRenewal,
                installment4X = installment4X
            )

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onPrepared(result)
            }
        }
    }

    fun finalizePayPalWebCheckout(
        context: Context,
        orderOrSubId: String,
        payerEmail: String,
        tier: String,
        billingCycle: String,
        amountEur: Double,
        isRenewal: Boolean = false,
        installment4X: Boolean = false,
        onResult: (com.example.payment.PayPalPaymentResult) -> Unit
    ) {
        viewModelScope.launch {
            val gateway = com.example.payment.PayPalPaymentGateway.getInstance(context)
            val result = gateway.finalizeAndPersistPayPalPayment(
                orderOrSubId = orderOrSubId,
                payerEmail = payerEmail,
                tier = tier,
                billingCycle = billingCycle,
                amountEur = amountEur,
                isRenewal = isRenewal,
                installment4X = installment4X,
                attemptRestCapture = true
            )

            if (result is com.example.payment.PayPalPaymentResult.Success) {
                applyPayPalSuccessToState(result)
            }

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    fun verifyPayPalOrderAndSyncState(
        context: Context,
        orderId: String,
        onResult: (com.example.payment.PayPalOrderVerificationResult) -> Unit
    ) {
        viewModelScope.launch {
            val gateway = com.example.payment.PayPalPaymentGateway.getInstance(context)
            val result = gateway.verifyOrderWithServer(orderId)
            if (result is com.example.payment.PayPalOrderVerificationResult.Confirmed) {
                if (result.paymentKind.equals("SUBSCRIPTION_PERIOD", ignoreCase = true) &&
                    (result.tier.equals("EMERALD", ignoreCase = true) || result.tier.equals("WAQF_PATRON", ignoreCase = true))
                ) {
                    _membershipTier.value = result.tier
                    _membershipBillingCycle.value = result.billingCycle
                    _membershipStatus.value = "ACTIVE"
                    _membershipAutoRenew.value = result.autoRenew
                    if (result.expiryTimestamp != null && result.expiryTimestamp > 0L) {
                        _membershipExpiryTimestamp.value = result.expiryTimestamp
                    }
                    _hasPaidForPdf.value = true
                } else if (result.paymentKind.equals("PDF_UNLOCK", ignoreCase = true)) {
                    _hasPaidForPdf.value = true
                }
                logActivity(
                    "PAYPAL_ORDER_VERIFIED",
                    "Commande PayPal vérifiée côté serveur (${result.orderId})."
                )
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    private fun applyPayPalSuccessToState(result: com.example.payment.PayPalPaymentResult.Success) {
        _membershipTier.value = result.tier
        _membershipBillingCycle.value = result.billingCycle
        _membershipExpiryTimestamp.value = result.expiryTimestamp
        _membershipAutoRenew.value = false
        if (!result.tier.equals("STANDARD", ignoreCase = true)) {
            _hasPaidForPdf.value = true
        }
        val renewalPrefix = if (result.isRenewal) "Renouvellement" else "Souscription"
        logActivity(
            "PAYPAL_PAYMENT_SUCCESS",
            "$renewalPrefix ${result.tier} (${result.billingCycle}) validé via PayPal."
        )
    }

    fun updateMembershipAutoRenew(autoRenew: Boolean) {
        val sessionManager = com.example.network.ApiClient.getSessionManager()
        sessionManager.saveMembershipAutoRenew(autoRenew)
        _membershipAutoRenew.value = autoRenew
        logActivity("MEMBERSHIP_AUTO_RENEW", "Renouvellement automatique : $autoRenew")
    }

    fun fetchWaqfAnnualPlanDetails(
        context: Context,
        onResult: (com.example.payment.PayPalPlanDetailsResult) -> Unit
    ) {
        viewModelScope.launch {
            val result = com.example.payment.PayPalPaymentGateway.getInstance(context)
                .fetchWaqfAnnualPlanDetails()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    fun startPayPalWaqfAnnualSubscription(
        context: Context,
        onResult: (com.example.payment.PayPalSubscriptionCreationResult) -> Unit
    ) {
        viewModelScope.launch {
            val gateway = com.example.payment.PayPalPaymentGateway.getInstance(context)
            val result = gateway.createWaqfAnnualSubscription()
            if (result is com.example.payment.PayPalSubscriptionCreationResult.ReadyForApproval) {
                com.example.payment.PayPalSubscriptionReturnBus.awaitingSubscriptionId = result.subscriptionId
                com.example.payment.PayPalSubscriptionReturnBus.awaitingTrackingId = result.trackingId.takeIf { it.isNotBlank() }
                logActivity(
                    "PAYPAL_SUBSCRIPTION_CREATED",
                    "Abonnement Waqf annuel initié (${result.planId}) en attente d'approbation PayPal."
                )
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    fun verifyPayPalWaqfSubscription(
        context: Context,
        subscriptionId: String? = null,
        trackingId: String? = null,
        onResult: (com.example.payment.PayPalSubscriptionVerificationResult) -> Unit
    ) {
        viewModelScope.launch {
            val gateway = com.example.payment.PayPalPaymentGateway.getInstance(context)
            val result = gateway.verifySubscriptionWithServer(subscriptionId, trackingId)
            if (result is com.example.payment.PayPalSubscriptionVerificationResult.Verified) {
                if (result.paymentConfirmed && result.status.equals("ACTIVE", ignoreCase = true)) {
                    com.example.payment.PayPalSubscriptionReturnBus.clearAwaiting()
                    _membershipTier.value = "WAQF_PATRON"
                    _membershipBillingCycle.value = "ANNUAL"
                    _membershipStatus.value = "ACTIVE"
                    _membershipAutoRenew.value = result.autoRenew
                    if (result.nextRenewalTimestamp != null && result.nextRenewalTimestamp > 0L) {
                        _membershipExpiryTimestamp.value = result.nextRenewalTimestamp
                    }
                    logActivity(
                        "PAYPAL_SUBSCRIPTION_VERIFIED",
                        "Abonnement Waqf annuel confirmé par le serveur (${result.subscriptionId})."
                    )
                } else {
                    _membershipStatus.value = result.status
                    if (result.status in setOf("EXPIRED", "REFUNDED")) {
                        _membershipTier.value = "STANDARD"
                        _membershipAutoRenew.value = false
                        com.example.payment.PayPalSubscriptionReturnBus.clearAwaiting()
                    } else if (result.status in setOf("CANCELLED", "CANCELED_AT_PERIOD_END", "SUSPENDED", "PAYMENT_FAILED")) {
                        _membershipAutoRenew.value = false
                        com.example.payment.PayPalSubscriptionReturnBus.clearAwaiting()
                    }
                }
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onResult(result)
            }
        }
    }

    private fun mapSubscriptionDoc(doc: com.google.firebase.firestore.DocumentSnapshot): com.example.payment.FirestoreSubscriptionRecord {
        return com.example.payment.FirestoreSubscriptionRecord(
            id = doc.id,
            subscriptionId = doc.getString("subscriptionId")?.takeIf { it.isNotBlank() } ?: doc.id,
            planId = doc.getString("planId"),
            type = doc.getString("type"),
            tier = doc.getString("tier"),
            billingCycle = doc.getString("billingCycle"),
            status = doc.getString("status")?.takeIf { it.isNotBlank() } ?: "UNKNOWN",
            paypalStatus = doc.getString("paypalStatus"),
            paymentConfirmed = doc.getBoolean("paymentConfirmed") ?: false,
            autoRenew = doc.getBoolean("autoRenew") ?: false,
            refunded = doc.getBoolean("refunded") ?: false,
            priceMismatch = doc.getBoolean("priceMismatch") ?: false,
            currency = doc.getString("currency"),
            amount = (doc.get("amount") as? Number)?.toDouble(),
            lastPaymentAmount = (doc.get("lastPaymentAmount") as? Number)?.toDouble(),
            lastPaymentCurrency = doc.getString("lastPaymentCurrency"),
            lastTransactionId = doc.getString("lastTransactionId"),
            nextRenewalTimestamp = (doc.get("nextRenewalTimestamp") as? Number)?.toLong(),
            lastVerifiedAt = (doc.get("lastVerifiedAt") as? Number)?.toLong(),
            updatedAt = (doc.get("updatedAt") as? Number)?.toLong()
        )
    }

    fun loadSubscriptionHistory(limitCount: Long = subscriptionsPageSize, force: Boolean = true) {
        if (com.google.firebase.FirebaseApp.getApps(getApplication()).isEmpty()) {
            _subscriptionHistory.value = emptyList()
            _subscriptionHistoryError.value = null
            _hasMoreSubscriptions.value = false
            return
        }
        val user = FirebaseAuth.getInstance().currentUser
        if (user == null) {
            _subscriptionHistory.value = emptyList()
            _subscriptionHistoryError.value = null
            _hasMoreSubscriptions.value = false
            lastSubscriptionDoc = null
            lastLoadedSubscriptionsUid = null
            return
        }
        if (!force && lastLoadedSubscriptionsUid == user.uid) {
            return
        }
        val safeLimit = limitCount.coerceIn(1L, 25L)
        lastSubscriptionDoc = null
        _isLoadingSubscriptionHistory.value = true
        _subscriptionHistoryError.value = null
        FirebaseHelper.getFirestore(getApplication())
            .collection("users")
            .document(user.uid)
            .collection("subscriptions")
            .orderBy("updatedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .limit(safeLimit)
            .get()
            .addOnSuccessListener { snapshot ->
                val records = snapshot.documents.map(::mapSubscriptionDoc)
                lastSubscriptionDoc = snapshot.documents.lastOrNull()
                lastLoadedSubscriptionsUid = user.uid
                _hasMoreSubscriptions.value = snapshot.size() >= safeLimit.toInt()
                _subscriptionHistory.value = records
                _isLoadingSubscriptionHistory.value = false
            }
            .addOnFailureListener { err ->
                com.example.utils.handleFirestoreError(
                    err,
                    com.example.utils.FirestoreOperationType.LIST,
                    "users/${user.uid}/subscriptions"
                )
                _isLoadingSubscriptionHistory.value = false
                _subscriptionHistoryError.value = err.localizedMessage
            }
    }

    fun loadMoreSubscriptionHistory(limitCount: Long = subscriptionsPageSize) {
        val user = FirebaseAuth.getInstance().currentUser ?: return
        val cursor = lastSubscriptionDoc ?: return
        if (!_hasMoreSubscriptions.value || isLoadingMoreSubscriptions) return
        val safeLimit = limitCount.coerceIn(1L, 25L)
        isLoadingMoreSubscriptions = true
        val subsPath = "users/${user.uid}/subscriptions"
        FirebaseHelper.getFirestore(getApplication())
            .collection("users")
            .document(user.uid)
            .collection("subscriptions")
            .orderBy("updatedAt", com.google.firebase.firestore.Query.Direction.DESCENDING)
            .startAfter(cursor)
            .limit(safeLimit)
            .get()
            .addOnSuccessListener { snapshot ->
                isLoadingMoreSubscriptions = false
                val nextRecords = snapshot.documents.map(::mapSubscriptionDoc)
                lastSubscriptionDoc = snapshot.documents.lastOrNull() ?: lastSubscriptionDoc
                _hasMoreSubscriptions.value = snapshot.size() >= safeLimit.toInt()
                if (nextRecords.isNotEmpty()) {
                    _subscriptionHistory.value = (_subscriptionHistory.value + nextRecords).distinctBy { it.id }
                }
            }
            .addOnFailureListener { err ->
                isLoadingMoreSubscriptions = false
                com.example.utils.handleFirestoreError(
                    err,
                    com.example.utils.FirestoreOperationType.LIST,
                    subsPath
                )
            }
    }

    fun addWaqfContribution(amount: Float, onSuccess: () -> Unit = {}) {
        // Fail closed: Waqf donations and waqfContributionTotal are credited exclusively
        // by verified server-side payment webhooks (Stripe / PayPal), never by local client writes.
        viewModelScope.launch {
            if (amount > 0f) {
                logActivity(
                    "WAQF_CONTRIBUTION_PENDING_SERVER",
                    "Intention de don Waqf ($amount €) enregistrée localement : un paiement vérifié côté serveur est requis pour créditer le compteur."
                )
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                android.widget.Toast.makeText(
                    getApplication(),
                    "Le don Waqf doit être confirmé par un paiement vérifié côté serveur (Stripe/PayPal).",
                    android.widget.Toast.LENGTH_LONG
                ).show()
                onSuccess()
            }
        }
    }

    fun cancelMembership(
        context: Context? = null,
        onSuccess: () -> Unit = {},
        onError: (String) -> Unit = {}
    ) {
        viewModelScope.launch {
            val ctx = context
            if (ctx != null) {
                val res = com.example.payment.PayPalPaymentGateway.getInstance(ctx)
                    .cancelSubscriptionWithServer()
                res.onSuccess { canceled ->
                    if (canceled) {
                        val sessionManager = com.example.network.ApiClient.getSessionManager()
                        val syncedStatus = sessionManager.getMembershipStatus()
                        _membershipAutoRenew.value = false
                        _membershipStatus.value = syncedStatus
                        if (syncedStatus.equals("EXPIRED", ignoreCase = true)) {
                            _membershipTier.value = "STANDARD"
                        }
                        com.example.payment.PayPalSubscriptionReturnBus.clearAwaiting()
                        logActivity("MEMBERSHIP_CANCEL", "Annulation serveur confirmée ($syncedStatus).")
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            onSuccess()
                        }
                    } else {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            onError("Annulation non confirmée par le serveur.")
                        }
                    }
                }.onFailure {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        onError("Impossible d'annuler l'abonnement côté serveur pour le moment.")
                    }
                }
            } else {
                // Fail closed: clients cannot mutate protected membershipTier directly in Firestore.
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    onError("Contexte requis pour appeler la fonction d'annulation serveur.")
                }
            }
        }
    }

    // --- Payment Reception & Payout Management Methods ---
    fun updatePayoutConfig(config: com.example.data.PayoutConfig, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            val sessionManager = com.example.network.ApiClient.getSessionManager()
            sessionManager.savePayoutConfig(
                accountHolderName = config.accountHolderName,
                iban = config.iban,
                bicSwift = config.bicSwift,
                bankName = config.bankName,
                stripeAccountId = config.stripeAccountId,
                stripePaymentLink = config.stripePaymentLink,
                paypalEmail = config.paypalEmail,
                paypalMeUsername = config.paypalMeUsername,
                cryptoUsdtAddress = config.cryptoUsdtAddress,
                cryptoUsdtNetwork = config.cryptoUsdtNetwork,
                cryptoBtcAddress = config.cryptoBtcAddress,
                cryptoEthAddress = config.cryptoEthAddress,
                defaultCurrency = config.defaultCurrency,
                organizationType = config.organizationType,
                instantQrEnabled = config.instantQrEnabled,
                autoIssueReceipt = config.autoIssueReceipt
            )
            _payoutConfig.value = config.copy(isConfigured = true, updatedAt = System.currentTimeMillis())

            val user = FirebaseAuth.getInstance().currentUser
            if (user != null) {
                val configMap = try {
                    fun enc(value: String): String =
                        if (value.isBlank()) "" else cryptoManager.encryptOrThrow(value)

                    mapOf(
                        "accountHolderName" to enc(config.accountHolderName),
                        "iban" to enc(config.iban),
                        "bicSwift" to enc(config.bicSwift),
                        "bankName" to enc(config.bankName),
                        "stripeAccountId" to enc(config.stripeAccountId),
                        "stripePaymentLink" to enc(config.stripePaymentLink),
                        "paypalEmail" to enc(config.paypalEmail),
                        "paypalMeUsername" to enc(config.paypalMeUsername),
                        "cryptoUsdtAddress" to enc(config.cryptoUsdtAddress),
                        "cryptoUsdtNetwork" to config.cryptoUsdtNetwork,
                        "cryptoBtcAddress" to enc(config.cryptoBtcAddress),
                        "cryptoEthAddress" to enc(config.cryptoEthAddress),
                        "defaultCurrency" to config.defaultCurrency,
                        "organizationType" to config.organizationType,
                        "instantQrEnabled" to config.instantQrEnabled,
                        "autoIssueReceipt" to config.autoIssueReceipt,
                        "isConfigured" to true,
                        "encryptedWith" to "AES-256-GCM",
                        "updatedAt" to System.currentTimeMillis()
                    )
                } catch (e: SecurityException) {
                    android.util.Log.e("EventViewModel", "Refusing to sync unencrypted payout config (${e.javaClass.simpleName})")
                    null
                }
                if (configMap != null) {
                    val db = FirebaseHelper.getFirestore(getApplication())
                    val batch = db.batch()
                    val payoutRef = db.collection("users").document(user.uid)
                        .collection("payout_settings").document("default")
                    batch.set(payoutRef, configMap, com.google.firebase.firestore.SetOptions.merge())
                    val logEntry = stageBatchedActivityLog(
                        db = db,
                        batch = batch,
                        actionType = "PAYOUT_CONFIG_UPDATED",
                        description = "Paramètres de réception des paiements actualisés (${config.organizationType})"
                    )
                    batch.commit()
                        .addOnSuccessListener {
                            persistLocalActivityLog(logEntry)
                        }
                        .addOnFailureListener { e ->
                            android.util.Log.w("EventViewModel", "Failed to save payout config batch (${e.javaClass.simpleName})")
                        }
                }
            } else {
                logActivity("PAYOUT_CONFIG_UPDATED", "Paramètres de réception des paiements actualisés (${config.organizationType})")
            }

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onSuccess()
            }
        }
    }

    fun recordReceivedPayment(payment: com.example.data.ReceivedPaymentRecord, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            val currentList = _receivedPayments.value.toMutableList()
            currentList.add(0, payment)
            _receivedPayments.value = currentList

            // Persist JSON locally
            try {
                val moshi = com.squareup.moshi.Moshi.Builder().add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory()).build()
                val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, com.example.data.ReceivedPaymentRecord::class.java)
                val adapter = moshi.adapter<List<com.example.data.ReceivedPaymentRecord>>(type)
                val json = adapter.toJson(currentList)
                com.example.network.ApiClient.getSessionManager().saveReceivedPaymentsJson(json)
            } catch (e: Exception) {
                android.util.Log.w("EventViewModel", "Failed to serialize received payments (${e.javaClass.simpleName})")
            }

            val user = FirebaseAuth.getInstance().currentUser
            if (user != null) {
                val db = FirebaseHelper.getFirestore(getApplication())
                val paymentMap = mapOf(
                    "id" to payment.id,
                    "amount" to payment.amount,
                    "currency" to payment.currency,
                    "payerName" to payment.payerName,
                    "motive" to payment.motive,
                    "paymentMethod" to payment.paymentMethod,
                    "timestamp" to payment.timestamp,
                    "status" to payment.status,
                    "referenceCode" to payment.referenceCode,
                    "taxReceiptEligible" to payment.taxReceiptEligible
                )
                val batch = db.batch()
                val paymentRef = db.collection("users").document(user.uid)
                    .collection("received_payments").document(payment.id)
                batch.set(paymentRef, paymentMap)
                val logEntry = stageBatchedActivityLog(
                    db = db,
                    batch = batch,
                    actionType = "PAYMENT_RECEIVED",
                    description = "Paiement reçu de ${payment.amount} ${payment.currency} (${payment.motive})"
                )
                batch.commit()
                    .addOnSuccessListener {
                        persistLocalActivityLog(logEntry)
                    }
                    .addOnFailureListener { e ->
                        android.util.Log.w("EventViewModel", "Failed to persist received payment batch (${e.javaClass.simpleName})")
                    }
            } else {
                logActivity("PAYMENT_RECEIVED", "Paiement reçu de ${payment.amount} ${payment.currency} (${payment.motive})")
            }

            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                onSuccess()
            }
        }
    }

    fun deleteReceivedPayment(paymentId: String) {
        viewModelScope.launch {
            val currentList = _receivedPayments.value.filter { it.id != paymentId }
            _receivedPayments.value = currentList
            try {
                val moshi = com.squareup.moshi.Moshi.Builder().add(com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory()).build()
                val type = com.squareup.moshi.Types.newParameterizedType(List::class.java, com.example.data.ReceivedPaymentRecord::class.java)
                val adapter = moshi.adapter<List<com.example.data.ReceivedPaymentRecord>>(type)
                val json = adapter.toJson(currentList)
                com.example.network.ApiClient.getSessionManager().saveReceivedPaymentsJson(json)
            } catch (e: Exception) {
                android.util.Log.w("EventViewModel", "Failed to update received payments cache (${e.javaClass.simpleName})")
            }
            val user = FirebaseAuth.getInstance().currentUser
            if (user != null) {
                val db = FirebaseHelper.getFirestore(getApplication())
                val paymentRef = db.collection("users").document(user.uid)
                    .collection("received_payments").document(paymentId)
                val batch = db.batch()
                batch.delete(paymentRef)
                val logEntry = stageBatchedActivityLog(
                    db = db,
                    batch = batch,
                    actionType = "PAYMENT_DELETED",
                    description = "Deleted received payment record."
                )
                batch.commit()
                    .addOnSuccessListener {
                        persistLocalActivityLog(logEntry)
                    }
                    .addOnFailureListener { e ->
                        android.util.Log.w("EventViewModel", "Failed to delete received payment batch (${e.javaClass.simpleName})")
                    }
            }
        }
    }
}

