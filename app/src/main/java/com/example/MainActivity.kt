package com.example

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import com.example.network.ApiClient
import com.example.network.EmailService
import com.example.nfc.ProfileApduService
import com.example.payment.PayPalSubscriptionReturnBus
import com.example.security.BiometricHelper
import com.example.ui.IDMuslimApp
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState

class MainActivity : FragmentActivity() {
  private var lastInteractionTime: Long = System.currentTimeMillis()
  private var isBiometricPromptShowing = false
  private val TIMEOUT_MILLIS = 30 * 1000L

  @kotlin.OptIn(com.google.accompanist.permissions.ExperimentalPermissionsApi::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    // Initialize secure network stack, Firebase and middleware
    com.example.utils.FirebaseHelper.initialize(this)
    ApiClient.initialize(this)
    EmailService.initialize(ApiClient.getSessionManager())
    applyScreenSecurityFlag()

    enableEdgeToEdge()
    handlePayPalReturnIntent(intent)
    setContent {
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        val permissionState = rememberPermissionState(
          android.Manifest.permission.POST_NOTIFICATIONS
        )
        androidx.compose.runtime.LaunchedEffect(Unit) {
          if (!permissionState.status.isGranted) {
            permissionState.launchPermissionRequest()
          }
        }
      }
      val startRoute = if (intent?.action == "OPEN_DIGITAL_ID") "profile" else "auth"
      IDMuslimApp(startRoute)
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handlePayPalReturnIntent(intent)
  }

  override fun onUserInteraction() {
    super.onUserInteraction()
    checkTimeoutAndAuthenticate()
    if (!isBiometricPromptShowing) {
      lastInteractionTime = System.currentTimeMillis()
    }
  }

  override fun onResume() {
    super.onResume()
    applyScreenSecurityFlag()
    checkTimeoutAndAuthenticate()
    if (!PayPalSubscriptionReturnBus.hasPendingReturn()) {
      PayPalSubscriptionReturnBus.awaitingSubscriptionId?.let { subId ->
        PayPalSubscriptionReturnBus.notifyReturn(
          subscriptionId = subId,
          canceled = false,
          trackingId = PayPalSubscriptionReturnBus.awaitingTrackingId
        )
      }
    }
  }

  private fun handlePayPalReturnIntent(incoming: Intent?) {
    val data = incoming?.data ?: return
    val isPayPalScheme = data.scheme.equals("idmuslim", ignoreCase = true) &&
      data.host.equals("paypal", ignoreCase = true)
    val isPayPalHttps = data.scheme.equals("https", ignoreCase = true) &&
      data.host.equals("idmuslim.app", ignoreCase = true) &&
      (data.path?.startsWith("/paypal/subscription/") == true)
    if (!isPayPalScheme && !isPayPalHttps) return

    val canceled = data.path?.contains("cancel", ignoreCase = true) == true
    val rawSubscriptionId = data.getQueryParameter("subscription_id")
      ?: data.getQueryParameter("subscriptionID")
    val safeSubscriptionId = rawSubscriptionId?.trim()
      ?.takeIf { com.example.payment.PayPalPaymentGateway.isValidPayPalReferenceFormat(it) }
    val trackingId = data.getQueryParameter("tracking")?.trim()?.takeIf { it.length <= 128 }
    PayPalSubscriptionReturnBus.notifyReturn(
      subscriptionId = safeSubscriptionId,
      canceled = canceled,
      trackingId = trackingId
    )
  }

  override fun onPause() {
    super.onPause()
    ProfileApduService.clearActivePayload()
  }

  private fun applyScreenSecurityFlag() {
    if (ApiClient.getSessionManager().isScreenSecurityEnabled()) {
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else {
      window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
  }

  private fun checkTimeoutAndAuthenticate() {
    val sessionManager = ApiClient.getSessionManager()
    if (!isBiometricPromptShowing && sessionManager.getAuthToken() != null && sessionManager.isBiometricLockEnabled()) {
      val currentTime = System.currentTimeMillis()
      if (currentTime - lastInteractionTime > TIMEOUT_MILLIS) {
        triggerBiometricReAuth()
      }
    }
  }

  private fun triggerBiometricReAuth() {
    if (BiometricHelper.canAuthenticate(this)) {
      isBiometricPromptShowing = true
      ProfileApduService.clearActivePayload()
      BiometricHelper.authenticate(
        activity = this,
        title = "Session Verrouillée",
        subtitle = "Veuillez vous réauthentifier pour continuer",
        onSuccess = {
          isBiometricPromptShowing = false
          lastInteractionTime = System.currentTimeMillis()
          ProfileApduService.markFreshAuthenticationNow()
        },
        onError = {
          // Do NOT reset lastInteractionTime on cancel/failure — keep session locked
          isBiometricPromptShowing = false
          ProfileApduService.clearActivePayload()
        }
      )
    }
  }
}
