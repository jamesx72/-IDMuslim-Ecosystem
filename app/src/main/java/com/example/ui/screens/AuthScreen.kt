package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mosque
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.network.ApiClient
import com.example.network.EmailService
import com.example.network.SessionManager
import com.google.firebase.auth.FirebaseAuth
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.common.api.ApiException
import kotlinx.coroutines.launch
import kotlin.random.Random
import com.example.ui.locales.Translations
import com.example.utils.HapticHelper
import androidx.compose.ui.platform.LocalHapticFeedback

import androidx.compose.ui.platform.testTag

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthScreen(language: String = "fr", onAuthSuccess: () -> Unit) {
    var isSignUp by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }

    var isPasswordVisible by remember { mutableStateOf(false) }
    var isConfirmPasswordVisible by remember { mutableStateOf(false) }

    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }

    var mfaResolver by remember { mutableStateOf<com.google.firebase.auth.MultiFactorResolver?>(null) }
    var mfaVerificationId by remember { mutableStateOf<String?>(null) }
    var mfaCode by remember { mutableStateOf("") }
    var showMfaDialog by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val textToolbar = LocalTextToolbar.current
    val isFrench = language.equals("fr", ignoreCase = true)

    fun dismissInputOverlays() {
        runCatching { textToolbar.hide() }
        keyboardController?.hide()
        focusManager.clearFocus(force = false)
    }

    fun formatAuthError(exception: Exception?, fallback: String): String {
        val raw = exception?.localizedMessage.orEmpty()
        if (raw.contains("API key not valid", ignoreCase = true) ||
            raw.contains("API_KEY_INVALID", ignoreCase = true)
        ) {
            return if (isFrench) {
                "Clé API Firebase invalide. Vérifiez FIREBASE_API_KEY (commence par AIza...) et FIREBASE_APP_ID (1:<numéro>:android:<hash>) dans le panneau Secrets d'AI Studio."
            } else {
                "Invalid Firebase API key. Verify FIREBASE_API_KEY (starts with AIza...) and FIREBASE_APP_ID (1:<number>:android:<hash>) in AI Studio's Secrets panel."
            }
        }
        return raw.ifBlank { fallback }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { textToolbar.hide() }
        }
    }

    val isFirebaseInitialized = remember(context) {
        com.google.firebase.FirebaseApp.getApps(context).isNotEmpty()
    }
    if (!isFirebaseInitialized) {
        val configIssues = remember(language) {
            com.example.utils.FirebaseHelper.getConfigurationIssues(language)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF064E3B), Color(0xFF047857), MaterialTheme.colorScheme.background)
                    )
                )
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.25.dp, Color(0xFFD97706)),
                shadowElevation = 8.dp,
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
                        tint = Color(0xFFD97706),
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = if (isFrench) "Configuration Firebase requise" else "Firebase configuration required",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF064E3B),
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (isFrench) {
                            "Mettez à jour ces variables dans le panneau Secrets d'AI Studio (ou ajoutez app/google-services.json) puis relancez l'application :"
                        } else {
                            "Update these values in AI Studio's Secrets panel (or add app/google-services.json) and restart the app:"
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
    val auth = FirebaseAuth.getInstance()
    val coroutineScope = rememberCoroutineScope()

    // Resolve Google OAuth Web Client ID from Android string resources (default_web_client_id)
    val webClientId = remember(context) {
        val resId = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)
        if (resId != 0) context.getString(resId).trim().takeIf { it.isNotBlank() } else null
    }
    val googleSignInClient = remember(context, webClientId) {
        val builder = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestEmail()
            .requestProfile()
        if (!webClientId.isNullOrBlank()) {
            builder.requestIdToken(webClientId)
        }
        GoogleSignIn.getClient(context, builder.build())
    }

    val googleSignInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            isLoading = true
            errorMessage = null
            successMessage = null
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            try {
                val account = task.getResult(ApiException::class.java)
                val idToken = account?.idToken
                if (idToken != null) {
                    val credential = com.google.firebase.auth.GoogleAuthProvider.getCredential(idToken, null)
                    auth.signInWithCredential(credential)
                        .addOnCompleteListener { authTask ->
                            isLoading = false
                            if (authTask.isSuccessful) {
                                val firebaseUser = auth.currentUser
                                val fullName = firebaseUser?.displayName ?: account.displayName ?: "Citoyen IDMuslim"
                                ApiClient.getSessionManager().saveProfileFullName(fullName)
                                
                                // Ensure profile document exists in Firestore
                                if (firebaseUser != null) {
                                    val db = com.google.firebase.firestore.FirebaseFirestore.getInstance()
                                    db.collection("users").document(firebaseUser.uid).get().addOnSuccessListener { document ->
                                        if (!document.exists()) {
                                            db.collection("users").document(firebaseUser.uid).set(mapOf(
                                                "fullName" to fullName,
                                                "email" to (account.email ?: ""),
                                                "createdAt" to System.currentTimeMillis()
                                            ), com.google.firebase.firestore.SetOptions.merge())
                                        }
                                    }
                                }
                                
                                firebaseUser?.getIdToken(true)?.addOnCompleteListener { tokenTask ->
                                    if (tokenTask.isSuccessful) {
                                        ApiClient.getSessionManager().saveAuthToken(tokenTask.result.token ?: "")
                                    }
                                }
                                successMessage = "Connexion Google réussie !"
                                HapticHelper.performAuthSuccess(context)
                                onAuthSuccess()
                            } else {
                                errorMessage = authTask.exception?.localizedMessage ?: "Authentification avec Firebase échouée."
                                HapticHelper.performAuthError(context)
                            }
                        }
                } else {
                    isLoading = false
                    errorMessage = "Impossible d'obtenir le jeton Google Sign-In. Vérifiez votre connexion et réessayez."
                    HapticHelper.performAuthError(context)
                }
            } catch (e: Exception) {
                isLoading = false
                errorMessage = e.localizedMessage ?: "Échec de la connexion Google. Veuillez réessayer."
                HapticHelper.performAuthError(context)
            }
        } else {
            isLoading = false
            errorMessage = "Connexion Google annulée."
            HapticHelper.performAuthError(context)
        }
    }

    // Fields error states
    var isEmailError by remember { mutableStateOf(false) }
    var isNameError by remember { mutableStateOf(false) }
    var isPasswordError by remember { mutableStateOf(false) }
    var isConfirmPasswordError by remember { mutableStateOf(false) }

    // Validation
    fun validateFields(): Boolean {
        var isValid = true
        isEmailError = false
        isNameError = false
        isPasswordError = false
        isConfirmPasswordError = false

        if (email.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            isEmailError = true
            isValid = false
        }
        if (isSignUp && name.isBlank()) {
            isNameError = true
            isValid = false
        }
        if (password.length < 6) {
            isPasswordError = true
            isValid = false
        }
        if (isSignUp && password != confirmPassword) {
            isConfirmPasswordError = true
            isValid = false
        }
        return isValid
    }

    Scaffold { paddingValues ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .background(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            MaterialTheme.colorScheme.background
                        ),
                        startY = 0f,
                        endY = 1000f
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // Header Logo
                Icon(
                    imageVector = Icons.Default.Mosque,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .size(80.dp)
                        .padding(bottom = 16.dp)
                )

                Text(
                    text = "IDMuslim",
                    style = MaterialTheme.typography.displaySmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(bottom = 4.dp)
                )

                Text(
                    text = if (isSignUp) Translations.get(language, "auth_create_digital_id") else Translations.get(language, "auth_connect_digital_id"),
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color.White.copy(alpha = 0.85f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(bottom = 32.dp)
                )

                // Registration / Login Card Container
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // Error message banner
                        AnimatedVisibility(visible = errorMessage != null) {
                            errorMessage?.let { msg ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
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

                        // Success message banner
                        AnimatedVisibility(visible = successMessage != null) {
                            successMessage?.let { msg ->
                                Card(
                                    colors = CardDefaults.cardColors(containerColor = Color(0xFFD1F2E5)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 16.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(
                                        text = msg,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(0xFF0F5132),
                                        modifier = Modifier.padding(12.dp),
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }

                        Text(
                            text = if (isSignUp) Translations.get(language, "auth_sign_up") else Translations.get(language, "auth_sign_in"),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(bottom = 20.dp)
                        )

                        // Name Field (Sign Up Only)
                        AnimatedVisibility(visible = isSignUp) {
                            Column {
                                OutlinedTextField(
                                    value = name,
                                    onValueChange = { name = it },
                                    label = { Text(Translations.get(language, "full_name")) },
                                    leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 16.dp)
                                        .testTag("name_field"),
                                    singleLine = true,
                                    isError = isNameError,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                if (isNameError) {
                                    Text(
                                        text = Translations.get(language, "auth_name_empty_error"),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                                    )
                                }
                            }
                        }

                        // Email Field
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text(Translations.get(language, "email")) },
                            leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("email_field"),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            isError = isEmailError,
                            shape = RoundedCornerShape(12.dp)
                        )
                        if (isEmailError) {
                            Text(
                                text = Translations.get(language, "auth_email_invalid_error"),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .align(Alignment.Start)
                                    .padding(start = 8.dp, top = 4.dp, bottom = 12.dp)
                            )
                        } else {
                            Spacer(modifier = Modifier.height(16.dp))
                        }

                        // Password Field
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text(Translations.get(language, "password")) },
                            leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                            trailingIcon = {
                                IconButton(onClick = {
                                    runCatching { textToolbar.hide() }
                                    isPasswordVisible = !isPasswordVisible
                                }) {
                                    Icon(
                                        imageVector = if (isPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                        contentDescription = if (isFrench) "Afficher mot de passe" else "Show password"
                                    )
                                }
                            },
                            visualTransformation = if (isPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("password_field"),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            isError = isPasswordError,
                            shape = RoundedCornerShape(12.dp)
                        )
                        if (isPasswordError) {
                            Text(
                                text = Translations.get(language, "auth_password_length_error"),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .align(Alignment.Start)
                                    .padding(start = 8.dp, top = 4.dp, bottom = 12.dp)
                            )
                        } else {
                            Spacer(modifier = Modifier.height(16.dp))
                        }

                        // Confirm Password Field (Sign Up Only)
                        AnimatedVisibility(visible = isSignUp) {
                            Column {
                                OutlinedTextField(
                                    value = confirmPassword,
                                    onValueChange = { confirmPassword = it },
                                    label = { Text(Translations.get(language, "confirm_password")) },
                                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                    trailingIcon = {
                                        IconButton(onClick = {
                                            runCatching { textToolbar.hide() }
                                            isConfirmPasswordVisible = !isConfirmPasswordVisible
                                        }) {
                                            Icon(
                                                imageVector = if (isConfirmPasswordVisible) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                                contentDescription = if (isFrench) "Afficher mot de passe" else "Show password"
                                            )
                                        }
                                    },
                                    visualTransformation = if (isConfirmPasswordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 16.dp)
                                        .testTag("confirm_password_field"),
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                    isError = isConfirmPasswordError,
                                    shape = RoundedCornerShape(12.dp)
                                )
                                if (isConfirmPasswordError) {
                                    Text(
                                        text = Translations.get(language, "auth_passwords_dont_match_error"),
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
                                    )
                                }
                            }
                        }

                        // Forgot Password (Sign In Only)
                        AnimatedVisibility(visible = !isSignUp) {
                            TextButton(
                                onClick = {
                                    if (email.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                                        isEmailError = true
                                        errorMessage = Translations.get(language, "auth_enter_email_for_reset")
                                    } else {
                                        dismissInputOverlays()
                                        isLoading = true
                                        errorMessage = null
                                        successMessage = null
                                        auth.sendPasswordResetEmail(email)
                                            .addOnCompleteListener { task ->
                                                isLoading = false
                                                if (task.isSuccessful) {
                                                    successMessage = String.format(Translations.get(language, "auth_reset_email_sent"), email)
                                                } else {
                                                    errorMessage = formatAuthError(task.exception, Translations.get(language, "auth_reset_email_failed"))
                                                }
                                            }
                                    }
                                },
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .padding(bottom = 16.dp)
                                    .testTag("forgot_password_button")
                            ) {
                                Text(
                                    text = Translations.get(language, "auth_forgot_password"),
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        // Main Submit Button
                        Button(
                            onClick = {
                                if (validateFields()) {
                                    dismissInputOverlays()
                                    isLoading = true
                                    errorMessage = null
                                    successMessage = null
                                    if (isSignUp) {
                                        auth.createUserWithEmailAndPassword(email, password)
                                            .addOnCompleteListener { task ->
                                                isLoading = false
                                                if (task.isSuccessful) {
                                                    // Registering locally and in FB Profile
                                                    val user = auth.currentUser
                                                    val userProfileChange = com.google.firebase.auth.userProfileChangeRequest {
                                                        displayName = name
                                                    }
                                                    user?.updateProfile(userProfileChange)
                                                    
                                                    // Save initial profile to Firestore to initialize the IDMuslim profile
                                                    if (user != null) {
                                                        val userMap = mapOf(
                                                            "fullName" to name,
                                                            "email" to email,
                                                            "createdAt" to System.currentTimeMillis()
                                                        )
                                                        com.google.firebase.firestore.FirebaseFirestore.getInstance().collection("users").document(user.uid)
                                                            .set(userMap, com.google.firebase.firestore.SetOptions.merge())
                                                    }
                                                    
                                                    // Store auth tokens locally to integrate with existing interceptor
                                                    user?.getIdToken(true)?.addOnCompleteListener { tokenTask ->
                                                        if (tokenTask.isSuccessful) {
                                                            val token = tokenTask.result.token ?: ""
                                                            ApiClient.getSessionManager().saveAuthToken(token)
                                                        }
                                                    }

                                                    ApiClient.getSessionManager().saveUserEmail(email)
                                                    user?.sendEmailVerification()
                                                    successMessage = "Inscription réussie. Un lien de vérification a été envoyé à votre email."
                                                    // Immediately switch to login so they can login after clicking the link
                                                    isSignUp = false
                                                    auth.signOut() 
                                                } else {
                                                    errorMessage = formatAuthError(task.exception, "L'inscription a échoué. Vérifiez la configuration Firebase.")
                                                    HapticHelper.performAuthError(context)
                                                }
                                            }
                                    } else {
                                        auth.signInWithEmailAndPassword(email, password)
                                            .addOnCompleteListener { task ->
                                                isLoading = false
                                                if (task.isSuccessful) {
                                                    val user = auth.currentUser
                                                    if (user?.isEmailVerified == true) {
                                                        user.getIdToken(true).addOnCompleteListener { tokenTask ->
                                                            if (tokenTask.isSuccessful) {
                                                                val token = tokenTask.result.token ?: ""
                                                                ApiClient.getSessionManager().saveAuthToken(token)
                                                            }
                                                        }
                                                        ApiClient.getSessionManager().saveUserEmail(email)
                                                        successMessage = "Connexion réussie!"
                                                        HapticHelper.performAuthSuccess(context)
                                                        dismissInputOverlays()
                                                        onAuthSuccess()
                                                    } else {
                                                        errorMessage = "Veuillez vérifier votre email (cliquez sur le lien envoyé) avant de vous connecter."
                                                        HapticHelper.performAuthError(context)
                                                        auth.signOut()
                                                    }
                                                } else {
                                                    val exception = task.exception
                                                    if (exception is com.google.firebase.auth.FirebaseAuthMultiFactorException) {
                                                        mfaResolver = exception.resolver
                                                        showMfaDialog = true
                                                    } else {
                                                        errorMessage = formatAuthError(exception, "Connexion échouée. Vérifiez vos identifiants et la configuration Firebase.")
                                                        HapticHelper.performAuthError(context)
                                                    }
                                                }
                                            }
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .padding(vertical = 4.dp)
                                .testTag("submit_button"),
                            shape = RoundedCornerShape(12.dp),
                            enabled = !isLoading,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(24.dp),
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Text(
                                    text = if (isSignUp) Translations.get(language, "auth_sign_up_btn") else Translations.get(language, "auth_sign_in_btn"),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        // Google Sign-In Action Button
                        OutlinedButton(
                            onClick = {
                                if (webClientId.isNullOrBlank()) {
                                    errorMessage = "Connexion Google non configurée (default_web_client_id manquant)."
                                    HapticHelper.performAuthError(context)
                                } else {
                                    val signInIntent = googleSignInClient.signInIntent
                                    googleSignInLauncher.launch(signInIntent)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .padding(vertical = 4.dp)
                                .testTag("google_signin_button"),
                            shape = RoundedCornerShape(12.dp),
                            enabled = !isLoading,
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                contentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            border = androidx.compose.foundation.BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFFEA4335))
                                        .align(Alignment.CenterVertically)
                                ) {
                                    Text(
                                        text = "G",
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = if (isSignUp) Translations.get(language, "auth_sign_up_google") else Translations.get(language, "auth_sign_in_google"),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Switch signup <-> login triggers
                        TextButton(
                            onClick = {
                                dismissInputOverlays()
                                isSignUp = !isSignUp
                                errorMessage = null
                                successMessage = null
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("switch_auth_mode_button")
                        ) {
                            Text(
                                text = if (isSignUp) Translations.get(language, "auth_already_have_account") else Translations.get(language, "auth_new_member_sign_up"),
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }

    if (showMfaDialog && mfaResolver != null) {
        AlertDialog(
            onDismissRequest = { showMfaDialog = false },
            title = { Text(Translations.get(language, "mfa_verification_title") ?: "Vérification en deux étapes") },
            text = {
                Column {
                    Text(Translations.get(language, "mfa_verification_desc") ?: "Veuillez entrer le code SMS envoyé à votre numéro de téléphone.")
                    Spacer(modifier = Modifier.height(16.dp))
                    OutlinedTextField(
                        value = mfaCode,
                        onValueChange = { mfaCode = it },
                        label = { Text(Translations.get(language, "mfa_verification_code") ?: "Code de vérification") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            val hint = mfaResolver!!.hints.firstOrNull() as? com.google.firebase.auth.PhoneMultiFactorInfo
                            val hostActivity = generateSequence(context) { ctx ->
                                (ctx as? android.content.ContextWrapper)?.baseContext
                            }.filterIsInstance<android.app.Activity>().firstOrNull()
                            if (hint != null && hostActivity != null) {
                                val options = com.google.firebase.auth.PhoneAuthOptions.newBuilder(auth)
                                    .setMultiFactorHint(hint)
                                    .setMultiFactorSession(mfaResolver!!.session)
                                    .setCallbacks(object : com.google.firebase.auth.PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                                        override fun onVerificationCompleted(credential: com.google.firebase.auth.PhoneAuthCredential) {}
                                        override fun onVerificationFailed(e: com.google.firebase.FirebaseException) {
                                            errorMessage = e.message
                                        }
                                        override fun onCodeSent(verificationId: String, token: com.google.firebase.auth.PhoneAuthProvider.ForceResendingToken) {
                                            mfaVerificationId = verificationId
                                        }
                                    })
                                    .setActivity(hostActivity)
                                    .build()
                                com.google.firebase.auth.PhoneAuthProvider.verifyPhoneNumber(options)
                            } else {
                                errorMessage = if (hostActivity == null) "Activité introuvable pour la vérification MFA." else "Aucun numéro de téléphone disponible."
                            }
                        },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text(Translations.get(language, "mfa_send_code") ?: "Envoyer le code")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (mfaVerificationId != null && mfaCode.isNotBlank()) {
                            isLoading = true
                            showMfaDialog = false
                            val credential = com.google.firebase.auth.PhoneAuthProvider.getCredential(mfaVerificationId!!, mfaCode)
                            val assertion = com.google.firebase.auth.PhoneMultiFactorGenerator.getAssertion(credential)
                            mfaResolver!!.resolveSignIn(assertion).addOnCompleteListener { resolveTask ->
                                isLoading = false
                                if (resolveTask.isSuccessful) {
                                    val user = auth.currentUser
                                    user?.getIdToken(true)?.addOnCompleteListener { tokenTask ->
                                        if (tokenTask.isSuccessful) {
                                            val token = tokenTask.result.token ?: ""
                                            ApiClient.getSessionManager().saveAuthToken(token)
                                        }
                                    }
                                    ApiClient.getSessionManager().saveUserEmail(email)
                                    successMessage = "Connexion réussie avec MFA!"
                                    onAuthSuccess()
                                } else {
                                    errorMessage = resolveTask.exception?.localizedMessage ?: "Erreur MFA"
                                }
                            }
                        } else {
                            errorMessage = "Veuillez envoyer le code et le saisir."
                        }
                    }
                ) {
                    Text(Translations.get(language, "verify") ?: "Vérifier")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMfaDialog = false }) {
                    Text(Translations.get(language, "cancel") ?: "Annuler")
                }
            }
        )
    }
}
