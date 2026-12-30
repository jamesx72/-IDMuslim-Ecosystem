package com.example.ads

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * GDPR / EEA / Privacy consent manager backed by Google User Messaging Platform (UMP).
 *
 * Guarantees:
 * - Never blocks normal app usage if UMP is unreachable or offline.
 * - Defaults [canRequestAds] to false until consent status explicitly permits ads.
 * - Exposes [isPrivacyOptionsRequired] so Settings can show the official privacy form.
 */
class AdsConsentManager(context: Context) {

    private val appContext: Context = context.applicationContext
    private val consentInformation: ConsentInformation? = runCatching {
        UserMessagingPlatform.getConsentInformation(appContext)
    }.getOrNull()

    private val _canRequestAds = MutableStateFlow(false)
    val canRequestAds: StateFlow<Boolean> = _canRequestAds.asStateFlow()

    private val _isPrivacyOptionsRequired = MutableStateFlow(false)
    val isPrivacyOptionsRequired: StateFlow<Boolean> = _isPrivacyOptionsRequired.asStateFlow()

    private val _consentError = MutableStateFlow<String?>(null)
    val consentError: StateFlow<String?> = _consentError.asStateFlow()

    private val requestInFlight = AtomicBoolean(false)

    init {
        refreshCachedState()
    }

    fun refreshCachedState() {
        val info = consentInformation ?: return
        runCatching {
            _canRequestAds.value = info.canRequestAds()
            _isPrivacyOptionsRequired.value =
                info.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        }.onFailure { e ->
            Log.w(TAG, "Unable to read cached UMP consent state: ${e.message}")
        }
    }

    fun gatherConsent(
        activity: Activity,
        onComplete: (canRequestAds: Boolean) -> Unit
    ) {
        val info = consentInformation
        if (info == null) {
            onComplete(false)
            return
        }
        if (!requestInFlight.compareAndSet(false, true)) {
            onComplete(_canRequestAds.value)
            return
        }

        val params = ConsentRequestParameters.Builder()
            .setTagForUnderAgeOfConsent(false)
            .build()

        runCatching {
            info.requestConsentInfoUpdate(
                activity,
                params,
                {
                    UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { formError ->
                        requestInFlight.set(false)
                        if (formError != null) {
                            _consentError.value = formError.message
                            Log.w(TAG, "UMP consent form warning: ${formError.errorCode} ${formError.message}")
                        } else {
                            _consentError.value = null
                        }
                        refreshCachedState()
                        onComplete(_canRequestAds.value)
                    }
                },
                { requestError ->
                    requestInFlight.set(false)
                    _consentError.value = requestError.message
                    Log.w(TAG, "UMP consent update failed: ${requestError.errorCode} ${requestError.message}")
                    refreshCachedState()
                    onComplete(_canRequestAds.value)
                }
            )
        }.onFailure { e ->
            requestInFlight.set(false)
            _consentError.value = e.message
            Log.w(TAG, "UMP consent flow threw exception: ${e.message}")
            onComplete(false)
        }
    }

    fun showPrivacyOptionsForm(
        activity: Activity,
        onComplete: (errorMessage: String?) -> Unit
    ) {
        runCatching {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { formError ->
                refreshCachedState()
                onComplete(formError?.message)
            }
        }.onFailure { e ->
            Log.w(TAG, "Unable to show UMP privacy options form: ${e.message}")
            onComplete(e.message)
        }
    }

    companion object {
        private const val TAG = "AdsConsentManager"
    }
}
