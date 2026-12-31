package com.example

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.runtime.withFrameNanos
import com.example.network.ApiClient
import com.example.network.EmailService
import com.example.nfc.ProfileApduService
import com.example.payment.PayPalSubscriptionReturnBus
import com.example.security.BiometricHelper
import com.example.ui.IDMuslimApp
import com.example.ui.components.BiometricLockCard
import com.example.ui.screens.signOutWithCredentialManager
import com.example.ui.theme.IDMuslimTheme
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth

class MainActivity : FragmentActivity() {
  private var lastInteractionTime: Long = System.currentTimeMillis()
  private var leftForegroundAt: Long = 0L
  private var isBiometricPromptShowing by mutableStateOf(false)
  private var isSessionLocked by mutableStateOf(false)
  private var sessionLockError by mutableStateOf<String?>(null)
  private var hasAutoPromptedForLock = false
  private var hasFirstFrameRendered = false
  private var pendingNotificationRoute by mutableStateOf<String?>(null)

  @kotlin.OptIn(com.google.accompanist.permissions.ExperimentalPermissionsApi::class)
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    enableEdgeToEdge()

    // Initialize secure network stack, Firebase and middleware
    com.example.utils.FirebaseHelper.initialize(this)
    ApiClient.initialize(this)
    EmailService.initialize(ApiClient.getSessionManager())
    applyScreenSecurityFlag()

    // Lock immediately on cold start when biometric lock is enabled for an active session.
    // Avoid synchronous AndroidKeyStore decryption on the main thread during frame 1.
    val sessionManager = ApiClient.getSessionManager()
    val hasFirebaseUser = hasActiveFirebaseUser()
    if (savedInstanceState == null && sessionManager.isBiometricLockEnabled() &&
      (hasFirebaseUser || sessionManager.hasStoredAuthToken())
    ) {
      isSessionLocked = true
      ProfileApduService.clearActivePayload()
      if (!hasFirebaseUser) {
        lifecycleScope.launch(Dispatchers.IO) {
          val decryptedTokenValid = !sessionManager.getAuthToken().isNullOrBlank()
          if (!decryptedTokenValid && !hasActiveFirebaseUser()) {
            lifecycleScope.launch(Dispatchers.Main.immediate) {
              if (isSessionLocked && !isBiometricPromptShowing) {
                isSessionLocked = false
                hasAutoPromptedForLock = false
              }
            }
          }
        }
      }
    } else if (savedInstanceState != null) {
      isSessionLocked = savedInstanceState.getBoolean(STATE_SESSION_LOCKED, false)
    }

    lifecycleScope.launch(Dispatchers.IO) {
      com.example.notifications.PushNotificationManager.ensureNotificationChannels(applicationContext)
    }
    handlePayPalReturnIntent(intent)
    handleNotificationIntent(intent)
    setContent {
      LaunchedEffect(Unit) {
        // Wait for initial frame transactions to commit before initializing ads/consent/biometric overlays
        withFrameNanos { }
        withFrameNanos { }
        onFirstFrameCommitted()
      }
      if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        val permissionState = rememberPermissionState(
          android.Manifest.permission.POST_NOTIFICATIONS
        )
        LaunchedEffect(permissionState.status.isGranted) {
          // Wait until initial frame transaction commits so system permission dialog never stalls SurfaceSyncGroup
          withFrameNanos { }
          if (!permissionState.status.isGranted) {
            delay(500L)
            permissionState.launchPermissionRequest()
          } else if (isUserAuthenticated()) {
            com.example.notifications.PushNotificationManager.syncFcmConfiguration(this@MainActivity)
          }
        }
      } else {
        LaunchedEffect(Unit) {
          withFrameNanos { }
          if (isUserAuthenticated()) {
            com.example.notifications.PushNotificationManager.syncFcmConfiguration(this@MainActivity)
          }
        }
      }
      val startRoute = if (intent?.action == "OPEN_DIGITAL_ID") "profile" else "auth"
      val lockScope = rememberCoroutineScope()
      val isFrench = remember {
        ApiClient.getSessionManager().getLanguage().equals("fr", ignoreCase = true)
      }
      val canAuth = remember(isSessionLocked) {
        if (isSessionLocked) BiometricHelper.canAuthenticate(this) else false
      }
      val methodsLabel = remember(isSessionLocked, isFrench) {
        if (isSessionLocked) BiometricHelper.getSupportedMethodsLabel(this, isFrench) else ""
      }

      Box(modifier = Modifier.fillMaxSize()) {
        IDMuslimApp(
          startRoute = startRoute,
          pendingNotificationRoute = pendingNotificationRoute,
          onNotificationRouteConsumed = { pendingNotificationRoute = null }
        )

        if (isSessionLocked) {
          IDMuslimTheme {
            Box(
              modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(24.dp),
              contentAlignment = Alignment.Center
            ) {
              BiometricLockCard(
                title = if (isFrench) "Session IDMuslim verrouillée" else "IDMuslim Session Locked",
                subtitle = if (isFrench) {
                  "Déverrouillez votre identité numérique ($methodsLabel)."
                } else {
                  "Unlock your digital identity ($methodsLabel)."
                },
                unlockButtonLabel = if (isFrench) "Déverrouiller" else "Unlock",
                canAuthenticate = canAuth,
                isAuthenticating = isBiometricPromptShowing,
                errorMessage = sessionLockError,
                isFrench = isFrench,
                onUnlockClick = { triggerBiometricReAuth() },
                secondaryActionLabel = if (isFrench) "Se déconnecter" else "Sign out",
                onSecondaryAction = {
                  signOutWithCredentialManager(
                    context = this@MainActivity,
                    scope = lockScope,
                    onSignOutComplete = {
                      com.example.notifications.PushNotificationManager.unregisterOnSignOut(this@MainActivity)
                      ApiClient.getSessionManager().logout()
                      ProfileApduService.clearActivePayload()
                      isSessionLocked = false
                      sessionLockError = null
                      hasAutoPromptedForLock = false
                      recreate()
                    }
                  )
                },
                cardTestTag = "session_biometric_lock_card",
                buttonTestTag = "session_biometric_unlock_button",
                modifier = Modifier.widthIn(max = 460.dp)
              )
            }
          }
        }
      }
    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    super.onSaveInstanceState(outState)
    outState.putBoolean(STATE_SESSION_LOCKED, isSessionLocked)
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handlePayPalReturnIntent(intent)
    handleNotificationIntent(intent)
  }

  private fun handleNotificationIntent(incoming: Intent?) {
    val route = com.example.notifications.PushNotificationManager.extractTargetRouteFromIntent(incoming)
    if (!route.isNullOrBlank()) {
      pendingNotificationRoute = route
    }
  }

  override fun onUserInteraction() {
    super.onUserInteraction()
    if (!isSessionLocked && !isBiometricPromptShowing) {
      lastInteractionTime = System.currentTimeMillis()
    }
  }

  override fun onResume() {
    super.onResume()
    applyScreenSecurityFlag()
    if (hasFirstFrameRendered) {
      com.example.ads.AdsManager.onActivityResumed(this)
      com.example.ads.AdsManager.gatherConsentIfEligible(this)
    }
    checkTimeoutAndLock(returningFromBackground = leftForegroundAt > 0L)
    if (hasFirstFrameRendered && isSessionLocked && !isBiometricPromptShowing && !hasAutoPromptedForLock) {
      hasAutoPromptedForLock = true
      triggerBiometricReAuth()
    }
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

  override fun onStop() {
    super.onStop()
    if (!isBiometricPromptShowing) {
      leftForegroundAt = System.currentTimeMillis()
    }
  }

  override fun onDestroy() {
    com.example.ads.AdsManager.onActivityDestroyed(this)
    super.onDestroy()
  }

  private fun onFirstFrameCommitted() {
    if (hasFirstFrameRendered) return
    hasFirstFrameRendered = true
    if (isFinishing || isDestroyed) return
    com.example.ads.AdsManager.setup(applicationContext)
    if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
      com.example.ads.AdsManager.onActivityResumed(this)
      com.example.ads.AdsManager.gatherConsentIfEligible(this)
      if (isSessionLocked && !isBiometricPromptShowing && !hasAutoPromptedForLock) {
        hasAutoPromptedForLock = true
        triggerBiometricReAuth()
      }
    }
  }

  private fun hasActiveFirebaseUser(): Boolean = runCatching {
    FirebaseApp.getApps(this).isNotEmpty() && FirebaseAuth.getInstance().currentUser != null
  }.getOrDefault(false)

  private fun isUserAuthenticated(): Boolean {
    val sessionManager = ApiClient.getSessionManager()
    return hasActiveFirebaseUser() || sessionManager.hasStoredAuthToken()
  }

  private fun applyScreenSecurityFlag() {
    val shouldSecure = ApiClient.getSessionManager().isScreenSecurityEnabled()
    val isCurrentlySecure = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
    if (shouldSecure && !isCurrentlySecure) {
      window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    } else if (!shouldSecure && isCurrentlySecure) {
      window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
  }

  private fun checkTimeoutAndLock(returningFromBackground: Boolean) {
    val sessionManager = ApiClient.getSessionManager()
    val shouldLock = BiometricHelper.shouldLockSession(
      isLockEnabled = sessionManager.isBiometricLockEnabled(),
      isAuthenticated = isUserAuthenticated(),
      lastActiveMillis = if (leftForegroundAt > 0L) leftForegroundAt else lastInteractionTime,
      nowMillis = System.currentTimeMillis(),
      timeoutLabel = sessionManager.getAutoLockTimeout(),
      returningFromBackground = returningFromBackground
    )
    leftForegroundAt = 0L
    if (shouldLock && !isSessionLocked) {
      isSessionLocked = true
      sessionLockError = null
      hasAutoPromptedForLock = false
      ProfileApduService.clearActivePayload()
    }
  }

  private fun triggerBiometricReAuth() {
    val isFrench = ApiClient.getSessionManager().getLanguage().equals("fr", ignoreCase = true)
    if (!BiometricHelper.canAuthenticate(this)) {
      isBiometricPromptShowing = false
      sessionLockError = if (isFrench) {
        "Aucune empreinte, reconnaissance faciale ou code d'écran configuré sur cet appareil."
      } else {
        "No fingerprint, face recognition, or screen lock is configured on this device."
      }
      ProfileApduService.clearActivePayload()
      return
    }
    isBiometricPromptShowing = true
    sessionLockError = null
    ProfileApduService.clearActivePayload()
    BiometricHelper.authenticate(
      activity = this,
      title = if (isFrench) "Session Verrouillée" else "Session Locked",
      subtitle = if (isFrench) {
        "Confirmez avec votre empreinte, visage ou code appareil"
      } else {
        "Confirm with your fingerprint, face, or device passcode"
      },
      onSuccess = {
        isBiometricPromptShowing = false
        isSessionLocked = false
        sessionLockError = null
        hasAutoPromptedForLock = false
        lastInteractionTime = System.currentTimeMillis()
        ProfileApduService.markFreshAuthenticationNow()
      },
      onError = { err ->
        // Keep session locked on cancel or failure — never unlock silently
        isBiometricPromptShowing = false
        isSessionLocked = true
        sessionLockError = err
        ProfileApduService.clearActivePayload()
      }
    )
  }

  companion object {
    private const val STATE_SESSION_LOCKED = "state_session_locked"
  }
}
