package com.example.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mosque
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import com.example.R
import com.example.network.ApiClient
import com.example.security.BiometricHelper
import com.example.ui.components.BiometricLockCard
import com.example.ui.components.findFragmentActivity
import com.example.ui.locales.Translations
import com.example.utils.FirebaseHelper
import com.example.utils.HapticHelper
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.firestore.SetOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val AUTH_TAG = "AuthScreen"

// Unwrap ContextWrapper (e.g. Compose ContextThemeWrapper) to host Activity
private tailrec fun Context?.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Clears Jetpack Credential Manager state before signing out of FirebaseAuth so
 * the account chooser displays properly on the next sign-in attempt.
 */
fun signOutWithCredentialManager(
    context: Context,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {}
) {
    val credentialManager = CredentialManager.create(context.applicationContext)
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(AUTH_TAG, "Failed to clear credential state: ${e.javaClass.simpleName}")
            } finally {
                runCatching { com.example.notifications.PushNotificationManager.unregisterOnSignOut(context) }
                runCatching { FirebaseAuth.getInstance().signOut() }
                onSignOutComplete()
            }
        }
    }
}

private suspend fun finalizeSignedInUser(
    context: Context,
    auth: FirebaseAuth,
    displayNameFallback: String?,
    emailFallback: String?
) {
    val firebaseUser = auth.currentUser ?: return
    val fullName = firebaseUser.displayName?.takeIf { it.isNotBlank() }
        ?: displayNameFallback?.takeIf { it.isNotBlank() }
        ?: "Citoyen IDMuslim"
    val email = firebaseUser.email?.takeIf { it.isNotBlank() } ?: emailFallback.orEmpty()
    val idNumber = "IDM-${firebaseUser.uid.take(8).uppercase()}"
    val photoHttpsUrl = firebaseUser.photoUrl
        ?.toString()
        ?.takeIf { it.startsWith("https://") && it.length <= 2048 }
    val now = System.currentTimeMillis()

    val sessionManager = ApiClient.getSessionManager()
    sessionManager.saveProfileFullName(fullName)
    if (email.isNotBlank()) {
        sessionManager.saveUserEmail(email)
    }

    try {
        val db = FirebaseHelper.getFirestore(context)
        val userRef = db.collection("users").document(firebaseUser.uid)
        val snapshot = userRef.get().await()
        if (!snapshot.exists()) {
            val initialProfile = mutableMapOf<String, Any>(
                "uid" to firebaseUser.uid,
                "fullName" to fullName,
                "idNumber" to idNumber,
                "createdAt" to now,
                "updatedAt" to now
            )
            if (email.isNotBlank()) {
                initialProfile["email"] = email
            }
            if (photoHttpsUrl != null) {
                initialProfile["avatarUrl"] = photoHttpsUrl
            }
            userRef.set(initialProfile, SetOptions.merge()).await()
        } else {
            val backfill = mutableMapOf<String, Any>()
            if (snapshot.getString("fullName").isNullOrBlank()) {
                backfill["fullName"] = fullName
            }
            if (snapshot.getString("idNumber").isNullOrBlank()) {
                backfill["idNumber"] = idNumber
            }
            if (snapshot.getString("email").isNullOrBlank() && email.isNotBlank()) {
                backfill["email"] = email
            }
            if (snapshot.getString("avatarUrl").isNullOrBlank() && photoHttpsUrl != null) {
                backfill["avatarUrl"] = photoHttpsUrl
            }
            if (backfill.isNotEmpty()) {
                backfill["updatedAt"] = now
                userRef.set(backfill, SetOptions.merge()).await()
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(AUTH_TAG, "Unable to bootstrap/link Firestore profile doc: ${e.javaClass.simpleName}")
    }

    try {
        val token = firebaseUser.getIdToken(false).await().token.orEmpty()
        if (token.isNotBlank()) {
            sessionManager.saveAuthToken(token)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(AUTH_TAG, "Unable to refresh ID token after sign-in: ${e.javaClass.simpleName}")
    }
}

private fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit,
    onRequireBiometric: () -> Unit,
    onUnauthenticated: () -> Unit
) {
    val auth = FirebaseAuth.getInstance()
    if (auth.currentUser != null) {
        if (ApiClient.getSessionManager().isBiometricLockEnabled()) {
            onRequireBiometric()
        } else {
            onAuthSuccess()
        }
        return
    }
    val activity = context.findActivity() ?: run {
        onUnauthenticated()
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id).trim()
    } catch (_: Exception) {
        onUnauthenticated()
        return
    }
    if (clientId.isBlank()) {
        onUnauthenticated()
        return
    }

    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    scope.launch {
        try {
            val credential = credentialManager.getCredential(activity, request).credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data)
                auth.signInWithCredential(GoogleAuthProvider.getCredential(googleIdToken.idToken, null)).await()
                finalizeSignedInUser(
                    context = context,
                    auth = auth,
                    displayNameFallback = googleIdToken.displayName,
                    emailFallback = googleIdToken.id
                )
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

private fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    isFrench: Boolean,
    scope: CoroutineScope,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    onAuthCancelled: () -> Unit
) {
    val activity = context.findActivity() ?: run {
        onAuthError(
            if (isFrench) "Impossible de lancer la connexion Google sans contexte Activity."
            else "Unable to launch Google Sign-In without an Activity context."
        )
        return
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id).trim()
    } catch (_: Exception) {
        ""
    }
    if (clientId.isBlank()) {
        onAuthError(
            if (isFrench) "Configuration Google Sign-In manquante (default_web_client_id introuvable)."
            else "Google Sign-In configuration missing (default_web_client_id not found)."
        )
        return
    }

    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    val auth = FirebaseAuth.getInstance()
    scope.launch {
        try {
            val credential = credentialManager.getCredential(activity, request).credential
            if (credential is CustomCredential && credential.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data)
                auth.signInWithCredential(GoogleAuthProvider.getCredential(googleIdToken.idToken, null)).await()
                finalizeSignedInUser(
                    context = context,
                    auth = auth,
                    displayNameFallback = googleIdToken.displayName,
                    emailFallback = googleIdToken.id
                )
                HapticHelper.performAuthSuccess(context)
                onAuthSuccess()
            } else {
                HapticHelper.performAuthError(context)
                onAuthError(
                    if (isFrench) "Type d'identifiant Google inattendu."
                    else "Unexpected credential type."
                )
            }
        } catch (e: GetCredentialCancellationException) {
            Log.w(AUTH_TAG, "Google Sign-In cancelled or dismissed: ${e.message}", e)
            onAuthCancelled()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AUTH_TAG, "Google Sign-In failed: ${e.javaClass.simpleName}", e)
            HapticHelper.performAuthError(context)
            val raw = e.localizedMessage.orEmpty()
            val formatted = when {
                raw.contains("API key not valid", ignoreCase = true) ||
                    raw.contains("API_KEY_INVALID", ignoreCase = true) ->
                    if (isFrench) "Clé API Firebase invalide. Vérifiez app/google-services.json."
                    else "Invalid Firebase API key. Verify app/google-services.json."
                raw.isNotBlank() -> raw
                else -> if (isFrench) "Échec de la connexion Google. Veuillez réessayer." else "Google Sign-In failed. Please try again."
            }
            onAuthError(formatted)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(language: String = "fr", onAuthSuccess: () -> Unit) {
    val context = LocalContext.current
    val isFrench = language.equals("fr", ignoreCase = true)

    val isFirebaseInitialized = remember(context) {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseHelper.initialize(context)
        }
        FirebaseApp.getApps(context).isNotEmpty()
    }

    if (!isFirebaseInitialized) {
        val configIssues = remember(context, language) {
            FirebaseHelper.getConfigurationIssues(context = context, language = language)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            com.example.ui.theme.BrandObsidian,
                            com.example.ui.theme.BrandEmeraldMidnight,
                            com.example.ui.theme.BrandObsidian
                        )
                    )
                )
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.25.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.6f)),
                shadowElevation = 12.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .testTag("firebase_config_error_card")
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = if (isFrench) "Configuration Firebase requise" else "Firebase configuration required",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (isFrench) {
                            "Ajoutez app/google-services.json valide (ou corrigez les variables du panneau Secrets d'AI Studio) puis relancez l'application :"
                        } else {
                            "Add a valid app/google-services.json (or fix the values in AI Studio's Secrets panel) and restart the app:"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    if (configIssues.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                configIssues.forEach { issue ->
                                    Text(
                                        text = "• $issue",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        return
    }

    val coroutineScope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    val fragmentActivity = remember(context) { context.findFragmentActivity() }
    val canBiometricAuth = remember(context) { BiometricHelper.canAuthenticate(context) }
    val biometricMethodsLabel = remember(context, isFrench) {
        BiometricHelper.getSupportedMethodsLabel(context, isFrench)
    }

    var isLoading by remember { mutableStateOf(false) }
    var isCheckingAutoSignIn by remember { mutableStateOf(true) }
    var requiresBiometricUnlock by remember { mutableStateOf(false) }
    var isBiometricAuthenticating by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun launchBiometricLogin() {
        val host = fragmentActivity
        if (host == null || !canBiometricAuth) {
            errorMessage = if (isFrench) {
                "Aucune empreinte, reconnaissance faciale ou code d'écran configuré sur cet appareil."
            } else {
                "No fingerprint, face recognition, or screen lock is configured on this device."
            }
            return
        }
        isBiometricAuthenticating = true
        errorMessage = null
        BiometricHelper.authenticate(
            activity = host,
            title = if (isFrench) "Connexion IDMuslim" else "IDMuslim Sign-In",
            subtitle = if (isFrench) {
                "Confirmez votre identité ($biometricMethodsLabel)"
            } else {
                "Confirm your identity ($biometricMethodsLabel)"
            },
            onSuccess = {
                isBiometricAuthenticating = false
                requiresBiometricUnlock = false
                onAuthSuccess()
            },
            onError = { err ->
                isBiometricAuthenticating = false
                errorMessage = err
            }
        )
    }

    LaunchedEffect(Unit) {
        attemptAutoSignIn(
            context = context,
            credentialManager = credentialManager,
            scope = coroutineScope,
            onAuthSuccess = {
                isCheckingAutoSignIn = false
                onAuthSuccess()
            },
            onRequireBiometric = {
                isCheckingAutoSignIn = false
                requiresBiometricUnlock = true
                if (canBiometricAuth && fragmentActivity != null) {
                    launchBiometricLogin()
                }
            },
            onUnauthenticated = {
                isCheckingAutoSignIn = false
            }
        )
    }

    Scaffold(
        containerColor = com.example.ui.theme.BrandObsidian
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            com.example.ui.theme.BrandObsidian,
                            com.example.ui.theme.BrandEmeraldDeep.copy(alpha = 0.65f),
                            com.example.ui.theme.BrandEmeraldMidnight,
                            MaterialTheme.colorScheme.background
                        )
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            com.example.ui.components.IslamicCardPatternBackground(
                themeIndex = 0,
                alphaMultiplier = 0.25f,
                modifier = Modifier.fillMaxSize()
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 520.dp)
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val logoPreviewPainter = if (androidx.compose.ui.platform.LocalInspectionMode.current) {
                    androidx.compose.ui.res.painterResource(com.example.R.drawable.img_idmuslim_logo)
                } else {
                    null
                }
                Surface(
                    shape = CircleShape,
                    color = com.example.ui.theme.BrandEmeraldDeep,
                    border = BorderStroke(
                        2.dp,
                        Brush.linearGradient(
                            listOf(
                                com.example.ui.theme.BrandGoldBright,
                                com.example.ui.theme.BrandGold,
                                com.example.ui.theme.BrandEmeraldGlow
                            )
                        )
                    ),
                    shadowElevation = 14.dp,
                    modifier = Modifier.size(108.dp)
                ) {
                    coil.compose.AsyncImage(
                        model = com.example.R.drawable.img_idmuslim_logo,
                        contentDescription = "Logo officiel IDMuslim",
                        placeholder = logoPreviewPainter,
                        error = logoPreviewPainter,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Text(
                    text = "IDMuslim",
                    style = MaterialTheme.typography.displaySmall.copy(letterSpacing = 1.sp),
                    fontWeight = FontWeight.Bold,
                    color = com.example.ui.theme.BrandGoldBright
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = Translations.get(language, "auth_connect_digital_id"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.86f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 28.dp)
                )

                if (requiresBiometricUnlock) {
                    BiometricLockCard(
                        title = if (isFrench) "Connexion biométrique" else "Biometric sign-in",
                        subtitle = if (isFrench) {
                            "Déverrouillez votre session active ($biometricMethodsLabel)."
                        } else {
                            "Unlock your active session ($biometricMethodsLabel)."
                        },
                        unlockButtonLabel = if (isFrench) "Se connecter par biométrie" else "Sign in with biometrics",
                        canAuthenticate = canBiometricAuth,
                        isAuthenticating = isBiometricAuthenticating,
                        errorMessage = errorMessage,
                        isFrench = isFrench,
                        onUnlockClick = { launchBiometricLogin() },
                        secondaryActionLabel = if (isFrench) "Changer de compte" else "Switch account",
                        onSecondaryAction = {
                            signOutWithCredentialManager(
                                context = context,
                                scope = coroutineScope,
                                onSignOutComplete = {
                                    requiresBiometricUnlock = false
                                    errorMessage = null
                                }
                            )
                        },
                        cardTestTag = "auth_biometric_lock_card",
                        buttonTestTag = "auth_biometric_unlock_button"
                    )
                } else {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f)),
                    border = BorderStroke(1.dp, com.example.ui.theme.BrandGold.copy(alpha = 0.42f)),
                    elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AnimatedVisibility(visible = errorMessage != null) {
                            errorMessage?.let { msg ->
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 16.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(12.dp),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        Text(
                            text = if (isFrench) "Connexion sécurisée" else "Secure sign-in",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        Text(
                            text = if (isFrench) {
                                "Connectez-vous avec votre compte Google pour accéder à votre carte d'identité numérique chiffrée, vos documents et votre espace membre."
                            } else {
                                "Sign in with your Google account to access your encrypted digital identity card, documents, and member workspace."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        Spacer(modifier = Modifier.height(24.dp))

                        Button(
                            onClick = {
                                errorMessage = null
                                isLoading = true
                                onGoogleSignInClicked(
                                    context = context,
                                    credentialManager = credentialManager,
                                    isFrench = isFrench,
                                    scope = coroutineScope,
                                    onAuthSuccess = {
                                        isLoading = false
                                        onAuthSuccess()
                                    },
                                    onAuthError = { msg ->
                                        isLoading = false
                                        errorMessage = msg
                                    },
                                    onAuthCancelled = {
                                        isLoading = false
                                    }
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("google_signin_button"),
                            shape = RoundedCornerShape(14.dp),
                            enabled = !isLoading && !isCheckingAutoSignIn,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            )
                        ) {
                            if (isLoading || isCheckingAutoSignIn) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(22.dp)
                                            .clip(CircleShape)
                                            .background(Color.White),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "G",
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 13.sp
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Text(
                                        text = Translations.get(language, "auth_sign_in_google"),
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(20.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isFrench) "Identité chiffrée & protégée" else "Encrypted & protected identity",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(14.dp))

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                        ) {
                            Text(
                                text = if (isFrench) {
                                    "La connexion Email / Mot de passe nécessite une activation manuelle dans la console Firebase."
                                } else {
                                    "Email/Password sign-in requires manual activation in the Firebase Console."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
                }
            }
        }
    }
}
