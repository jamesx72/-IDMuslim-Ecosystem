package com.example.network

import android.content.Context
import android.content.SharedPreferences
import com.example.security.CryptoManager

/**
 * Manages the user's session, authentication token, and verification status.
 * All sensitive PII, auth tokens, and payout details are encrypted at rest with
 * Android Keystore AES-256-GCM via [CryptoManager] (`ENC::` envelope).
 */
class SessionManager(context: Context) {

    private val prefs: SharedPreferences = context.getSharedPreferences("app_session", Context.MODE_PRIVATE)
    private val cryptoManager: CryptoManager = CryptoManager.getInstance()

    private fun putEncryptedString(key: String, value: String?) {
        if (value.isNullOrEmpty()) {
            prefs.edit().remove(key).apply()
            return
        }
        val encrypted = cryptoManager.encrypt(value)
        if (encrypted != null && encrypted.startsWith(CryptoManager.ENCRYPTED_PREFIX)) {
            prefs.edit().putString(key, encrypted).apply()
        } else {
            // Fail closed: never write sensitive values in plaintext
            prefs.edit().remove(key).apply()
        }
    }

    private fun getDecryptedString(key: String): String? {
        val raw = prefs.getString(key, null) ?: return null
        if (raw.isEmpty()) return raw
        if (raw.startsWith(CryptoManager.ENCRYPTED_PREFIX)) {
            return cryptoManager.decrypt(raw)
        }
        // Migrate legacy plaintext value transparently to encrypted AES-256-GCM storage
        putEncryptedString(key, raw)
        return raw
    }

    companion object {
        private const val KEY_AUTH_TOKEN = "auth_token"
        private const val KEY_IS_VERIFIED = "is_verified"
        private const val KEY_PROFILE_PHOTO = "profile_photo"
        private const val KEY_CARD_THEME = "card_theme"
        private const val KEY_PROFILE_FULL_NAME = "profile_full_name"
        private const val KEY_PROFILE_DOB = "profile_dob"
        private const val KEY_PROFILE_RESIDENCY = "profile_residency"
        private const val KEY_PROFILE_COMMUNITY_AFFILIATION = "profile_community_affiliation"
        private const val KEY_PASSPORT_NUMBER = "passport_number"
        private const val KEY_LICENSE_NUMBER = "license_number"
        private const val KEY_USER_EMAIL = "user_email"
        private const val KEY_DARK_THEME = "dark_theme"
        private const val KEY_HAS_PAID_PDF = "has_paid_pdf"
        private const val KEY_ID_READY_DISMISSED = "id_ready_dismissed"
        private const val KEY_DOC_TYPE = "doc_type"
        private const val KEY_DOC_NUMBER = "doc_number"
        private const val KEY_ISSUING_COUNTRY = "issuing_country"
        private const val KEY_EXPIRY_DATE = "expiry_date"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        private const val KEY_SCREEN_SECURITY = "screen_security_enabled"
        private const val KEY_AUTO_LOCK_TIMEOUT = "auto_lock_timeout"
        private const val KEY_SECURITY_AUDIT_LOGS = "security_audit_logs"
        private const val KEY_ACCOUNT_SUSPENDED = "account_suspended"

        fun isRejectedSimulatedToken(token: String?): Boolean {
            if (token.isNullOrBlank()) return false
            return token.startsWith("demo_token_") ||
                token.startsWith("google_demo_token_") ||
                token == "admin_test_token"
        }
    }

    fun saveAuthToken(token: String) {
        if (token.isBlank() || isRejectedSimulatedToken(token)) {
            prefs.edit().remove(KEY_AUTH_TOKEN).apply()
            return
        }
        putEncryptedString(KEY_AUTH_TOKEN, token)
    }

    fun saveUserEmail(email: String) {
        putEncryptedString(KEY_USER_EMAIL, email)
    }

    fun getUserEmail(): String {
        return getDecryptedString(KEY_USER_EMAIL).orEmpty()
    }

    fun getAuthToken(): String? {
        val token = getDecryptedString(KEY_AUTH_TOKEN) ?: return null
        if (isRejectedSimulatedToken(token)) {
            prefs.edit().remove(KEY_AUTH_TOKEN).apply()
            return null
        }
        return token
    }

    /**
     * Checks whether a non-simulated auth token entry exists in SharedPreferences
     * without triggering AndroidKeyStore decryption on the main thread.
     */
    fun hasStoredAuthToken(): Boolean {
        val raw = prefs.getString(KEY_AUTH_TOKEN, null) ?: return false
        return raw.isNotBlank() && !isRejectedSimulatedToken(raw)
    }

    fun setVerifiedStatus(isVerified: Boolean) {
        prefs.edit().putBoolean(KEY_IS_VERIFIED, isVerified).apply()
        if (isVerified) {
            saveVerificationStatus("VERIFIED")
        } else {
            saveVerificationStatus("UNVERIFIED")
        }
    }

    fun isUserVerified(): Boolean {
        return getVerificationStatus() == "VERIFIED"
    }

    fun saveVerificationStatus(status: String) {
        prefs.edit().putString("KEY_VERIFICATION_STATUS", status).apply()
    }

    fun getVerificationStatus(): String {
        val legacyVerified = prefs.getBoolean(KEY_IS_VERIFIED, false)
        val defaultStatus = if (legacyVerified) "VERIFIED" else "UNVERIFIED"
        return prefs.getString("KEY_VERIFICATION_STATUS", defaultStatus) ?: defaultStatus
    }

    fun saveProfilePhotoBase64(base64: String) {
        putEncryptedString(KEY_PROFILE_PHOTO, base64)
    }

    fun getProfilePhotoBase64(): String? {
        return getDecryptedString(KEY_PROFILE_PHOTO)
    }

    fun saveCardTheme(themeIndex: Int) {
        prefs.edit().putInt(KEY_CARD_THEME, themeIndex).apply()
    }

    fun getCardTheme(): Int {
        return prefs.getInt(KEY_CARD_THEME, 0)
    }

    fun saveLanguage(language: String) {
        prefs.edit().putString("KEY_LANGUAGE", language).apply()
    }

    fun getLanguage(): String {
        return prefs.getString("KEY_LANGUAGE", "fr") ?: "fr"
    }

    fun savePrayerNotifications(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_PRAYER_NOTIFICATIONS", enabled).apply()
    }

    fun getPrayerNotifications(): Boolean {
        return prefs.getBoolean("KEY_PRAYER_NOTIFICATIONS", true)
    }

    fun saveAdhanAudioEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_ADHAN_AUDIO_ENABLED", enabled).apply()
    }

    fun isAdhanAudioEnabled(): Boolean {
        return prefs.getBoolean("KEY_ADHAN_AUDIO_ENABLED", true)
    }

    fun savePrePrayerReminderMinutes(minutes: Int) {
        prefs.edit().putInt("KEY_PRE_PRAYER_REMINDER_MINUTES", minutes).apply()
    }

    fun getPrePrayerReminderMinutes(): Int {
        return prefs.getInt("KEY_PRE_PRAYER_REMINDER_MINUTES", 15)
    }

    fun savePrayerCalculationMethod(methodId: Int) {
        prefs.edit().putInt("KEY_PRAYER_CALCULATION_METHOD", methodId).apply()
    }

    fun getPrayerCalculationMethod(): Int {
        return prefs.getInt("KEY_PRAYER_CALCULATION_METHOD", 12) // Default to 12 (UOIF France)
    }

    fun savePrayerMadhab(madhab: String) {
        prefs.edit().putString("KEY_PRAYER_MADHAB", madhab).apply()
    }

    fun getPrayerMadhab(): String {
        return prefs.getString("KEY_PRAYER_MADHAB", "SHAFI") ?: "SHAFI"
    }

    fun savePrayerHighLatitudeRule(rule: String) {
        prefs.edit().putString("KEY_PRAYER_HIGH_LATITUDE_RULE", rule).apply()
    }

    fun getPrayerHighLatitudeRule(): String {
        return prefs.getString("KEY_PRAYER_HIGH_LATITUDE_RULE", "MIDDLE_OF_THE_NIGHT") ?: "MIDDLE_OF_THE_NIGHT"
    }

    fun savePrayerAlertEnabled(prayerKey: String, enabled: Boolean) {
        prefs.edit().putBoolean("KEY_PRAYER_ALERT_${prayerKey.uppercase()}", enabled).apply()
    }

    fun isPrayerAlertEnabled(prayerKey: String): Boolean {
        return prefs.getBoolean("KEY_PRAYER_ALERT_${prayerKey.uppercase()}", prayerKey.uppercase() != "SUNRISE")
    }

    fun saveCachedMosques(jsonString: String) {
        prefs.edit().putString("KEY_CACHED_MOSQUES_JSON", jsonString).apply()
    }

    fun getCachedMosques(): String? {
        return prefs.getString("KEY_CACHED_MOSQUES_JSON", null)
    }

    fun clearMosqueCache() {
        prefs.edit().remove("KEY_CACHED_MOSQUES_JSON").apply()
    }

    fun saveConfiguredMosque(name: String, address: String?) {
        prefs.edit()
            .putString("KEY_CONFIGURED_MOSQUE_NAME", name)
            .putString("KEY_CONFIGURED_MOSQUE_ADDRESS", address ?: "")
            .apply()
    }

    fun getConfiguredMosque(): Pair<String, String>? {
        val name = prefs.getString("KEY_CONFIGURED_MOSQUE_NAME", null) ?: return null
        val addr = prefs.getString("KEY_CONFIGURED_MOSQUE_ADDRESS", "") ?: ""
        return Pair(name, addr)
    }

    fun clearConfiguredMosque() {
        prefs.edit()
            .remove("KEY_CONFIGURED_MOSQUE_NAME")
            .remove("KEY_CONFIGURED_MOSQUE_ADDRESS")
            .apply()
    }

    fun saveProfileFullName(fullName: String) {
        putEncryptedString(KEY_PROFILE_FULL_NAME, fullName)
    }

    fun getProfileFullName(): String? {
        return getDecryptedString(KEY_PROFILE_FULL_NAME)
    }

    fun saveProfileDob(dob: String) {
        putEncryptedString(KEY_PROFILE_DOB, dob)
    }

    fun getProfileDob(): String? {
        return getDecryptedString(KEY_PROFILE_DOB)
    }

    fun saveProfileResidency(residency: String) {
        putEncryptedString(KEY_PROFILE_RESIDENCY, residency)
    }

    fun getProfileResidency(): String? {
        return getDecryptedString(KEY_PROFILE_RESIDENCY)
    }

    fun saveProfileCommunityAffiliation(community: String) {
        putEncryptedString(KEY_PROFILE_COMMUNITY_AFFILIATION, community)
    }

    fun getProfileCommunityAffiliation(): String? {
        return getDecryptedString(KEY_PROFILE_COMMUNITY_AFFILIATION)
    }

    fun savePassportNumber(passportNumber: String) {
        putEncryptedString(KEY_PASSPORT_NUMBER, passportNumber)
    }

    fun getPassportNumber(): String? {
        return getDecryptedString(KEY_PASSPORT_NUMBER)
    }

    fun saveLicenseNumber(licenseNumber: String) {
        putEncryptedString(KEY_LICENSE_NUMBER, licenseNumber)
    }

    fun getLicenseNumber(): String? {
        return getDecryptedString(KEY_LICENSE_NUMBER)
    }

    fun saveDocType(docType: String) {
        putEncryptedString(KEY_DOC_TYPE, docType)
    }

    fun getDocType(): String? {
        return getDecryptedString(KEY_DOC_TYPE)
    }

    fun saveDocNumber(docNumber: String) {
        putEncryptedString(KEY_DOC_NUMBER, docNumber)
    }

    fun getDocNumber(): String? {
        return getDecryptedString(KEY_DOC_NUMBER)
    }

    fun saveIssuingCountry(issuingCountry: String) {
        putEncryptedString(KEY_ISSUING_COUNTRY, issuingCountry)
    }

    fun getIssuingCountry(): String? {
        return getDecryptedString(KEY_ISSUING_COUNTRY)
    }

    fun saveExpiryDate(expiryDate: String) {
        putEncryptedString(KEY_EXPIRY_DATE, expiryDate)
    }

    fun getExpiryDate(): String? {
        return getDecryptedString(KEY_EXPIRY_DATE)
    }

    fun saveHasPaidForPdf(hasPaid: Boolean) {
        prefs.edit().putBoolean(KEY_HAS_PAID_PDF, hasPaid).apply()
    }

    fun hasPaidForPdf(): Boolean {
        return prefs.getBoolean(KEY_HAS_PAID_PDF, false)
    }

    fun saveIdReadyAlertDismissed(dismissed: Boolean) {
        prefs.edit().putBoolean(KEY_ID_READY_DISMISSED, dismissed).apply()
    }

    fun isIdReadyAlertDismissed(): Boolean {
        return prefs.getBoolean(KEY_ID_READY_DISMISSED, false)
    }
    
    fun logout() {
        com.example.nfc.ProfileApduService.clearActivePayload()
        prefs.edit().clear().apply()
    }

    fun savePrivacyMode(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_PRIVACY_MODE", enabled).apply()
    }

    fun getPrivacyMode(): Boolean {
        return prefs.getBoolean("KEY_PRIVACY_MODE", false)
    }

    fun saveDarkTheme(theme: String) {
        prefs.edit().putString(KEY_DARK_THEME, theme).apply()
    }

    fun getDarkTheme(): String {
        return prefs.getString(KEY_DARK_THEME, "dark") ?: "dark"
    }
    
    fun saveProfileVisibility(visibility: String) {
        prefs.edit().putString("KEY_PROFILE_VISIBILITY", visibility).apply()
    }

    fun getProfileVisibility(): String {
        return prefs.getString("KEY_PROFILE_VISIBILITY", "Public") ?: "Public"
    }

    fun saveShowEmail(show: Boolean) {
        prefs.edit().putBoolean("KEY_SHOW_EMAIL", show).apply()
    }

    fun getShowEmail(): Boolean {
        return prefs.getBoolean("KEY_SHOW_EMAIL", false)
    }

    fun saveShareLocation(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_LOCATION", share).apply()
    }

    fun getShareLocation(): Boolean {
        return prefs.getBoolean("KEY_SHARE_LOCATION", true)
    }

    fun saveShareData(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_DATA", share).apply()
    }

    fun getShareData(): Boolean {
        return prefs.getBoolean("KEY_SHARE_DATA", false)
    }

    fun saveAllowNotifications(allow: Boolean) {
        prefs.edit().putBoolean("KEY_ALLOW_NOTIFICATIONS", allow).apply()
    }

    fun getAllowNotifications(): Boolean {
        return prefs.getBoolean("KEY_ALLOW_NOTIFICATIONS", true)
    }

    // Firebase Push Notification Preferences (Prayer Reminders & Identity Security Alerts)
    fun savePrayerPushEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_FCM_PRAYER_PUSH_ENABLED", enabled).apply()
    }

    fun isPrayerPushEnabled(): Boolean {
        return prefs.getBoolean("KEY_FCM_PRAYER_PUSH_ENABLED", true)
    }

    fun saveSecurityAlertsPushEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_FCM_SECURITY_ALERTS_ENABLED", enabled).apply()
    }

    fun isSecurityAlertsPushEnabled(): Boolean {
        return prefs.getBoolean("KEY_FCM_SECURITY_ALERTS_ENABLED", true)
    }

    fun saveFcmTokenSynced(tokenPreview: String, syncedAtMillis: Long) {
        prefs.edit()
            .putString("KEY_FCM_TOKEN_PREVIEW", tokenPreview)
            .putLong("KEY_FCM_TOKEN_LAST_SYNCED_AT", syncedAtMillis)
            .apply()
    }

    fun getFcmTokenPreview(): String? {
        return prefs.getString("KEY_FCM_TOKEN_PREVIEW", null)
    }

    fun getFcmTokenLastSyncedAt(): Long {
        return prefs.getLong("KEY_FCM_TOKEN_LAST_SYNCED_AT", 0L)
    }

    fun saveLastPrayerTopic(topic: String?) {
        val editor = prefs.edit()
        if (topic.isNullOrBlank()) editor.remove("KEY_FCM_LAST_PRAYER_TOPIC")
        else editor.putString("KEY_FCM_LAST_PRAYER_TOPIC", topic)
        editor.apply()
    }

    fun getLastPrayerTopic(): String? {
        return prefs.getString("KEY_FCM_LAST_PRAYER_TOPIC", null)
    }

    fun saveFcmRegistrationBackoffUntil(timestampMillis: Long) {
        prefs.edit().putLong("KEY_FCM_REGISTRATION_BACKOFF_UNTIL", timestampMillis).apply()
    }

    fun getFcmRegistrationBackoffUntil(): Long {
        return prefs.getLong("KEY_FCM_REGISTRATION_BACKOFF_UNTIL", 0L)
    }

    fun clearFcmState() {
        prefs.edit()
            .remove("KEY_FCM_TOKEN_PREVIEW")
            .remove("KEY_FCM_TOKEN_LAST_SYNCED_AT")
            .remove("KEY_FCM_LAST_PRAYER_TOPIC")
            .remove("KEY_FCM_REGISTRATION_BACKOFF_UNTIL")
            .apply()
    }

    // Granular Shared Link Privacy Preferences
    fun saveShareLinkDob(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_LINK_DOB", share).apply()
    }

    fun getShareLinkDob(): Boolean {
        return prefs.getBoolean("KEY_SHARE_LINK_DOB", true)
    }

    fun saveShareLinkResidency(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_LINK_RESIDENCY", share).apply()
    }

    fun getShareLinkResidency(): Boolean {
        return prefs.getBoolean("KEY_SHARE_LINK_RESIDENCY", true)
    }

    fun saveShareLinkCommunity(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_LINK_COMMUNITY", share).apply()
    }

    fun getShareLinkCommunity(): Boolean {
        return prefs.getBoolean("KEY_SHARE_LINK_COMMUNITY", true)
    }

    fun saveShareLinkStatus(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_LINK_STATUS", share).apply()
    }

    fun getShareLinkStatus(): Boolean {
        return prefs.getBoolean("KEY_SHARE_LINK_STATUS", true)
    }

    fun saveShareLinkFullName(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_LINK_FULL_NAME", share).apply()
    }

    fun getShareLinkFullName(): Boolean {
        return prefs.getBoolean("KEY_SHARE_LINK_FULL_NAME", true)
    }

    fun saveShareLinkPhoto(share: Boolean) {
        prefs.edit().putBoolean("KEY_SHARE_LINK_PHOTO", share).apply()
    }

    fun getShareLinkPhoto(): Boolean {
        return prefs.getBoolean("KEY_SHARE_LINK_PHOTO", false)
    }

    fun setHasSeenTutorial(hasSeen: Boolean) {
        prefs.edit().putBoolean("KEY_HAS_SEEN_TUTORIAL", hasSeen).apply()
    }
    
    fun hasSeenTutorial(): Boolean {
        return prefs.getBoolean("KEY_HAS_SEEN_TUTORIAL", false)
    }

    fun saveBiometricLockEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_LOCK, enabled).apply()
        addSecurityAuditLog("Sécurité Biométrique", if (enabled) "Verrouillage biométrique activé" else "Verrouillage biométrique désactivé")
    }

    fun isBiometricLockEnabled(): Boolean {
        return prefs.getBoolean(KEY_BIOMETRIC_LOCK, false)
    }

    fun saveScreenSecurityEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SCREEN_SECURITY, enabled).apply()
        addSecurityAuditLog("Protection de l'Écran", if (enabled) "Capture d'écran bloquée pour la confidentialité" else "Capture d'écran autorisée")
    }

    fun isScreenSecurityEnabled(): Boolean {
        return prefs.getBoolean(KEY_SCREEN_SECURITY, false)
    }

    fun saveAutoLockTimeout(timeout: String) {
        prefs.edit().putString(KEY_AUTO_LOCK_TIMEOUT, timeout).apply()
        addSecurityAuditLog("Délai d'Auto-verrouillage", "Nouveau délai réglé sur $timeout")
    }

    fun getAutoLockTimeout(): String {
        return prefs.getString(KEY_AUTO_LOCK_TIMEOUT, "5 min") ?: "5 min"
    }

    fun saveLastSyncTime(timestamp: Long) {
        prefs.edit().putLong("KEY_LAST_SYNC_TIME", timestamp).apply()
    }

    fun getLastSyncTime(): Long {
        return prefs.getLong("KEY_LAST_SYNC_TIME", 0L)
    }

    fun saveBackgroundSyncEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_BACKGROUND_SYNC_ENABLED", enabled).apply()
    }

    fun isBackgroundSyncEnabled(): Boolean {
        return prefs.getBoolean("KEY_BACKGROUND_SYNC_ENABLED", true)
    }

    fun addSecurityAuditLog(category: String, detail: String) {
        val timestamp = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
        val newLog = "[$timestamp] $category: $detail"
        val currentLogs = getSecurityAuditLogs().toMutableList()
        currentLogs.add(0, newLog)
        val trimmed = currentLogs.take(20)
        prefs.edit().putStringSet(KEY_SECURITY_AUDIT_LOGS, trimmed.toSet()).apply()
    }

    fun getSecurityAuditLogs(): List<String> {
        val set = prefs.getStringSet(KEY_SECURITY_AUDIT_LOGS, emptySet()) ?: emptySet()
        return set.toList().sortedDescending()
    }

    fun saveAccountSuspended(suspended: Boolean) {
        prefs.edit().putBoolean(KEY_ACCOUNT_SUSPENDED, suspended).apply()
    }

    fun isAccountSuspended(): Boolean {
        return prefs.getBoolean(KEY_ACCOUNT_SUSPENDED, false)
    }

    fun saveLastLocalBackupTime(timestamp: Long) {
        prefs.edit().putLong("KEY_LAST_LOCAL_BACKUP_TIME", timestamp).apply()
    }

    fun getLastLocalBackupTime(): Long {
        return prefs.getLong("KEY_LAST_LOCAL_BACKUP_TIME", 0L)
    }

    fun saveAutoLocalBackupEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_AUTO_LOCAL_BACKUP_ENABLED", enabled).apply()
    }

    fun isAutoLocalBackupEnabled(): Boolean {
        return prefs.getBoolean("KEY_AUTO_LOCAL_BACKUP_ENABLED", true)
    }

    fun saveLastLocalBackupPath(path: String) {
        prefs.edit().putString("KEY_LAST_LOCAL_BACKUP_PATH", path).apply()
    }

    fun getLastLocalBackupPath(): String? {
        return prefs.getString("KEY_LAST_LOCAL_BACKUP_PATH", null)
    }

    fun saveLastLocalBackupSize(size: Long) {
        prefs.edit().putLong("KEY_LAST_LOCAL_BACKUP_SIZE", size).apply()
    }

    fun getLastLocalBackupSize(): Long {
        return prefs.getLong("KEY_LAST_LOCAL_BACKUP_SIZE", 0L)
    }

    // Solar-Adaptive Theme Methods (Sunrise/Sunset automated switcher)
    fun saveSolarAdaptiveThemeEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("KEY_SOLAR_ADAPTIVE_THEME_ENABLED", enabled).apply()
    }

    fun isSolarAdaptiveThemeEnabled(): Boolean {
        return prefs.getBoolean("KEY_SOLAR_ADAPTIVE_THEME_ENABLED", true)
    }

    fun saveSolarSimulationOverride(override: String) {
        prefs.edit().putString("KEY_SOLAR_SIMULATION_OVERRIDE", override).apply()
    }

    fun getSolarSimulationOverride(): String {
        return prefs.getString("KEY_SOLAR_SIMULATION_OVERRIDE", "AUTO") ?: "AUTO"
    }

    fun saveLastSolarLocation(lat: Double, lng: Double, city: String? = null) {
        prefs.edit()
            .putFloat("KEY_SOLAR_LAT", lat.toFloat())
            .putFloat("KEY_SOLAR_LNG", lng.toFloat())
            .putString("KEY_SOLAR_CITY", city ?: "")
            .apply()
    }

    fun getLastSolarLocation(): Triple<Double, Double, String?> {
        val lat = prefs.getFloat("KEY_SOLAR_LAT", 48.8566f).toDouble()
        val lng = prefs.getFloat("KEY_SOLAR_LNG", 2.3522f).toDouble()
        val city = prefs.getString("KEY_SOLAR_CITY", null)?.ifBlank { null }
        return Triple(lat, lng, city)
    }

    // Card Details Accessibility Font Scaling
    fun saveCardFontScale(scale: Float) {
        prefs.edit().putFloat("KEY_CARD_FONT_SCALE", scale).apply()
    }

    fun getCardFontScale(): Float {
        return prefs.getFloat("KEY_CARD_FONT_SCALE", 1.0f)
    }

    // Onboarding Coach-Mark Preferences
    fun saveCoachMarkCompleted(completed: Boolean) {
        prefs.edit().putBoolean("KEY_COACHMARK_COMPLETED", completed).apply()
    }

    fun isCoachMarkCompleted(): Boolean {
        return prefs.getBoolean("KEY_COACHMARK_COMPLETED", false)
    }

    // Membership & Subscription Methods
    fun saveMembershipTier(tier: String) {
        prefs.edit().putString("KEY_MEMBERSHIP_TIER", tier).apply()
        addSecurityAuditLog("Abonnement", "Formule modifiée vers $tier")
    }

    fun getMembershipTier(): String {
        return prefs.getString("KEY_MEMBERSHIP_TIER", "STANDARD") ?: "STANDARD"
    }

    fun saveMembershipBillingCycle(cycle: String) {
        prefs.edit().putString("KEY_MEMBERSHIP_BILLING_CYCLE", cycle).apply()
    }

    fun getMembershipBillingCycle(): String {
        return prefs.getString("KEY_MEMBERSHIP_BILLING_CYCLE", "ANNUAL") ?: "ANNUAL"
    }

    fun saveMembershipExpiryTimestamp(timestamp: Long) {
        prefs.edit().putLong("KEY_MEMBERSHIP_EXPIRY_TIMESTAMP", timestamp).apply()
    }

    fun getMembershipExpiryTimestamp(): Long {
        val defaultExpiry = System.currentTimeMillis() + (365L * 24 * 60 * 60 * 1000)
        return prefs.getLong("KEY_MEMBERSHIP_EXPIRY_TIMESTAMP", defaultExpiry)
    }

    fun saveMembershipAutoRenew(autoRenew: Boolean) {
        prefs.edit().putBoolean("KEY_MEMBERSHIP_AUTO_RENEW", autoRenew).apply()
    }

    fun isMembershipAutoRenew(): Boolean {
        return prefs.getBoolean("KEY_MEMBERSHIP_AUTO_RENEW", true)
    }

    fun saveWaqfContributionTotal(amount: Float) {
        prefs.edit().putFloat("KEY_WAQF_CONTRIBUTION_TOTAL", amount).apply()
    }

    fun getWaqfContributionTotal(): Float {
        return prefs.getFloat("KEY_WAQF_CONTRIBUTION_TOTAL", 0f)
    }

    fun saveMembershipStatus(status: String) {
        prefs.edit().putString("KEY_MEMBERSHIP_STATUS", status).apply()
    }

    fun getMembershipStatus(): String {
        return prefs.getString("KEY_MEMBERSHIP_STATUS", "ACTIVE") ?: "ACTIVE"
    }

    fun saveStripeSubscriptionId(subId: String) {
        prefs.edit().putString("KEY_STRIPE_SUB_ID", subId).apply()
    }

    fun getStripeSubscriptionId(): String {
        return prefs.getString("KEY_STRIPE_SUB_ID", "") ?: ""
    }

    fun savePaypalSubscriptionId(subId: String) {
        prefs.edit().putString("KEY_PAYPAL_SUB_ID", subId).apply()
    }

    fun getPaypalSubscriptionId(): String {
        return prefs.getString("KEY_PAYPAL_SUB_ID", "") ?: ""
    }

    fun saveLastPaymentMethod(method: String) {
        prefs.edit().putString("KEY_LAST_PAYMENT_METHOD", method).apply()
    }

    fun getLastPaymentMethod(): String {
        return prefs.getString("KEY_LAST_PAYMENT_METHOD", "CARD") ?: "CARD"
    }

    fun saveLastTransactionRef(ref: String) {
        prefs.edit().putString("KEY_LAST_TX_REF", ref).apply()
    }

    fun getLastTransactionRef(): String {
        return prefs.getString("KEY_LAST_TX_REF", "") ?: ""
    }

    // --- Payout & Payment Reception Configuration ---
    fun savePayoutConfig(
        accountHolderName: String,
        iban: String,
        bicSwift: String,
        bankName: String,
        stripeAccountId: String,
        stripePaymentLink: String,
        paypalEmail: String,
        paypalMeUsername: String,
        cryptoUsdtAddress: String,
        cryptoUsdtNetwork: String,
        cryptoBtcAddress: String,
        cryptoEthAddress: String,
        defaultCurrency: String,
        organizationType: String,
        instantQrEnabled: Boolean,
        autoIssueReceipt: Boolean
    ) {
        putEncryptedString("KEY_PAYOUT_ACCOUNT_HOLDER", accountHolderName)
        putEncryptedString("KEY_PAYOUT_IBAN", iban)
        putEncryptedString("KEY_PAYOUT_BIC", bicSwift)
        putEncryptedString("KEY_PAYOUT_BANK_NAME", bankName)
        putEncryptedString("KEY_PAYOUT_STRIPE_ACCT", stripeAccountId)
        putEncryptedString("KEY_PAYOUT_STRIPE_LINK", stripePaymentLink)
        putEncryptedString("KEY_PAYOUT_PAYPAL_EMAIL", paypalEmail)
        putEncryptedString("KEY_PAYOUT_PAYPAL_ME", paypalMeUsername)
        putEncryptedString("KEY_PAYOUT_CRYPTO_USDT", cryptoUsdtAddress)
        putEncryptedString("KEY_PAYOUT_CRYPTO_BTC", cryptoBtcAddress)
        putEncryptedString("KEY_PAYOUT_CRYPTO_ETH", cryptoEthAddress)
        prefs.edit()
            .putString("KEY_PAYOUT_CRYPTO_USDT_NET", cryptoUsdtNetwork)
            .putString("KEY_PAYOUT_CURRENCY", defaultCurrency)
            .putString("KEY_PAYOUT_ORG_TYPE", organizationType)
            .putBoolean("KEY_PAYOUT_QR_ENABLED", instantQrEnabled)
            .putBoolean("KEY_PAYOUT_AUTO_RECEIPT", autoIssueReceipt)
            .putBoolean("KEY_PAYOUT_IS_CONFIGURED", true)
            .putLong("KEY_PAYOUT_UPDATED_AT", System.currentTimeMillis())
            .apply()
    }

    fun getPayoutAccountHolder(): String = getDecryptedString("KEY_PAYOUT_ACCOUNT_HOLDER") ?: ""
    fun getPayoutIban(): String = getDecryptedString("KEY_PAYOUT_IBAN") ?: ""
    fun getPayoutBic(): String = getDecryptedString("KEY_PAYOUT_BIC") ?: ""
    fun getPayoutBankName(): String = getDecryptedString("KEY_PAYOUT_BANK_NAME") ?: ""
    fun getPayoutStripeAcct(): String = getDecryptedString("KEY_PAYOUT_STRIPE_ACCT") ?: ""
    fun getPayoutStripeLink(): String = getDecryptedString("KEY_PAYOUT_STRIPE_LINK") ?: ""
    fun getPayoutPaypalEmail(): String = getDecryptedString("KEY_PAYOUT_PAYPAL_EMAIL") ?: ""
    fun getPayoutPaypalMe(): String = getDecryptedString("KEY_PAYOUT_PAYPAL_ME") ?: ""
    fun getPayoutCryptoUsdt(): String = getDecryptedString("KEY_PAYOUT_CRYPTO_USDT") ?: ""
    fun getPayoutCryptoUsdtNet(): String = prefs.getString("KEY_PAYOUT_CRYPTO_USDT_NET", "TRC-20") ?: "TRC-20"
    fun getPayoutCryptoBtc(): String = getDecryptedString("KEY_PAYOUT_CRYPTO_BTC") ?: ""
    fun getPayoutCryptoEth(): String = getDecryptedString("KEY_PAYOUT_CRYPTO_ETH") ?: ""
    fun getPayoutCurrency(): String = prefs.getString("KEY_PAYOUT_CURRENCY", "EUR") ?: "EUR"
    fun getPayoutOrgType(): String = prefs.getString("KEY_PAYOUT_ORG_TYPE", "ASSOCIATION_MOSQUEE") ?: "ASSOCIATION_MOSQUEE"
    fun isPayoutQrEnabled(): Boolean = prefs.getBoolean("KEY_PAYOUT_QR_ENABLED", true)
    fun isPayoutAutoReceipt(): Boolean = prefs.getBoolean("KEY_PAYOUT_AUTO_RECEIPT", true)
    fun isPayoutConfigured(): Boolean = prefs.getBoolean("KEY_PAYOUT_IS_CONFIGURED", false)
    fun getPayoutUpdatedAt(): Long = prefs.getLong("KEY_PAYOUT_UPDATED_AT", 0L)

    fun saveReceivedPaymentsJson(json: String) {
        putEncryptedString("KEY_RECEIVED_PAYMENTS_JSON", json)
    }

    fun getReceivedPaymentsJson(): String {
        return getDecryptedString("KEY_RECEIVED_PAYMENTS_JSON") ?: ""
    }

    // --- Stripe Gateway SDK Properties ---
    fun saveStripePublishableKey(key: String) {
        prefs.edit().putString("KEY_STRIPE_PUB_KEY", key).apply()
    }

    fun getStripePublishableKey(): String {
        return prefs.getString("KEY_STRIPE_PUB_KEY", "") ?: ""
    }

    fun saveStripePaymentIntentId(intentId: String) {
        prefs.edit().putString("KEY_STRIPE_PAYMENT_INTENT_ID", intentId).apply()
    }

    fun getStripePaymentIntentId(): String {
        return prefs.getString("KEY_STRIPE_PAYMENT_INTENT_ID", "") ?: ""
    }

    fun saveStripeLast4(last4: String) {
        putEncryptedString("KEY_STRIPE_LAST4", last4)
    }

    fun getStripeLast4(): String {
        return getDecryptedString("KEY_STRIPE_LAST4") ?: ""
    }

    fun saveStripeCardBrand(brand: String) {
        prefs.edit().putString("KEY_STRIPE_CARD_BRAND", brand).apply()
    }

    fun getStripeCardBrand(): String {
        return prefs.getString("KEY_STRIPE_CARD_BRAND", "") ?: ""
    }
}

