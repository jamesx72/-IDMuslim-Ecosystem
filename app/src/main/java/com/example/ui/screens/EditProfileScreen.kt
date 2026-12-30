package com.example.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Cake
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.network.PlacesApiClient
import com.example.ui.components.ProfileAttachedDocumentRow
import com.example.ui.components.ProfileIdentityHeaderCard
import com.example.ui.components.ProfileLinkedAuthAccountCard
import com.example.ui.components.ProfileOcrScanBanner
import com.example.ui.components.ProfileSectionCard
import com.example.ui.components.ProfileUnsavedChangesBanner
import com.example.ui.locales.Translations
import com.example.ui.viewmodels.EventViewModel
import com.example.utils.DocumentOcrProcessor
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

private const val DEFAULT_DOC_TYPE = "Passport"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditProfileScreen(
    viewModel: EventViewModel,
    onNavigateBack: () -> Unit
) {
    val language by viewModel.language.collectAsStateWithLifecycle()
    val isFrench = language.equals("fr", ignoreCase = true)
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val profilePhotoBase64 by viewModel.profilePhotoBase64.collectAsStateWithLifecycle()
    val currentFullName by viewModel.profileFullName.collectAsStateWithLifecycle()
    val currentDob by viewModel.profileDob.collectAsStateWithLifecycle()
    val currentResidency by viewModel.profileResidency.collectAsStateWithLifecycle()
    val currentCommunity by viewModel.profileCommunityAffiliation.collectAsStateWithLifecycle()
    val currentPassport by viewModel.profilePassportNumber.collectAsStateWithLifecycle()
    val currentLicense by viewModel.profileLicenseNumber.collectAsStateWithLifecycle()
    val currentDocType by viewModel.profileDocType.collectAsStateWithLifecycle()
    val currentDocNumber by viewModel.profileDocNumber.collectAsStateWithLifecycle()
    val currentIssuingCountry by viewModel.profileIssuingCountry.collectAsStateWithLifecycle()
    val currentExpiryDate by viewModel.profileExpiryDate.collectAsStateWithLifecycle()

    val verificationStatus by viewModel.verificationStatus.collectAsStateWithLifecycle()
    val isUserVerified by viewModel.isUserVerified.collectAsStateWithLifecycle()
    val isAccountSuspended by viewModel.isAccountSuspended.collectAsStateWithLifecycle()
    val cachedProfile by viewModel.cachedUserProfile.collectAsStateWithLifecycle()
    val cardTheme by viewModel.cardTheme.collectAsStateWithLifecycle()
    val isOnline by viewModel.isOnline.collectAsStateWithLifecycle()
    val userDocs by viewModel.userDocuments.collectAsStateWithLifecycle()
    val hasMoreDocs by viewModel.hasMoreDocuments.collectAsStateWithLifecycle()

    val currentUser = remember {
        runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
    }
    val resolvedMemberId = remember(cachedProfile, currentUser) {
        cachedProfile?.idNumber?.takeIf { it.isNotBlank() }
            ?: currentUser?.uid?.let { "IDM-${it.take(8).uppercase()}" }
            ?: "IDM-LOCAL"
    }

    var fullName by remember { mutableStateOf(currentFullName.orEmpty()) }
    var dob by remember { mutableStateOf(currentDob.orEmpty()) }
    var residency by remember { mutableStateOf(currentResidency.orEmpty()) }
    var community by remember { mutableStateOf(currentCommunity.orEmpty()) }
    var passportNumber by remember { mutableStateOf(currentPassport.orEmpty()) }
    var licenseNumber by remember { mutableStateOf(currentLicense.orEmpty()) }
    var docType by remember { mutableStateOf(currentDocType?.takeIf { it.isNotBlank() } ?: DEFAULT_DOC_TYPE) }
    var docNumber by remember { mutableStateOf(currentDocNumber.orEmpty()) }
    var issuingCountry by remember { mutableStateOf(currentIssuingCountry.orEmpty()) }
    var docExpiryDate by remember { mutableStateOf(currentExpiryDate.orEmpty()) }

    // Tracks fields explicitly modified by the user or OCR so async Room/Firestore hydration never overwrites edits.
    var editedFields by remember { mutableStateOf(emptySet<String>()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isProcessingPhoto by remember { mutableStateOf(false) }
    var isUploadingDoc by remember { mutableStateOf(false) }

    val markEdited: (String) -> Unit = { key ->
        if (key !in editedFields) {
            editedFields = editedFields + key
        }
    }

    val decodedBitmap by produceState<Bitmap?>(initialValue = null, key1 = profilePhotoBase64) {
        value = if (profilePhotoBase64.isNullOrEmpty()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                try {
                    val decodedString = Base64.decode(profilePhotoBase64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(decodedString, 0, decodedString.size)
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    LaunchedEffect(
        currentFullName,
        currentDob,
        currentResidency,
        currentCommunity,
        currentPassport,
        currentLicense,
        currentDocType,
        currentDocNumber,
        currentIssuingCountry,
        currentExpiryDate
    ) {
        if ("fullName" !in editedFields && !currentFullName.isNullOrEmpty()) fullName = currentFullName.orEmpty()
        if ("dob" !in editedFields && !currentDob.isNullOrEmpty()) dob = currentDob.orEmpty()
        if ("residency" !in editedFields && !currentResidency.isNullOrEmpty()) residency = currentResidency.orEmpty()
        if ("community" !in editedFields && !currentCommunity.isNullOrEmpty()) community = currentCommunity.orEmpty()
        if ("passportNumber" !in editedFields && !currentPassport.isNullOrEmpty()) passportNumber = currentPassport.orEmpty()
        if ("licenseNumber" !in editedFields && !currentLicense.isNullOrEmpty()) licenseNumber = currentLicense.orEmpty()
        if ("docType" !in editedFields && !currentDocType.isNullOrBlank()) docType = currentDocType.orEmpty()
        if ("docNumber" !in editedFields && !currentDocNumber.isNullOrEmpty()) docNumber = currentDocNumber.orEmpty()
        if ("issuingCountry" !in editedFields && !currentIssuingCountry.isNullOrEmpty()) issuingCountry = currentIssuingCountry.orEmpty()
        if ("docExpiryDate" !in editedFields && !currentExpiryDate.isNullOrEmpty()) docExpiryDate = currentExpiryDate.orEmpty()
    }

    val hasUnsavedChanges by remember(
        fullName, dob, residency, community, passportNumber, licenseNumber,
        docType, docNumber, issuingCountry, docExpiryDate,
        currentFullName, currentDob, currentResidency, currentCommunity, currentPassport,
        currentLicense, currentDocType, currentDocNumber, currentIssuingCountry, currentExpiryDate
    ) {
        derivedStateOf {
            val savedDocType = currentDocType?.takeIf { it.isNotBlank() } ?: DEFAULT_DOC_TYPE
            fullName.trim() != currentFullName.orEmpty().trim() ||
                dob.trim() != currentDob.orEmpty().trim() ||
                residency.trim() != currentResidency.orEmpty().trim() ||
                community.trim() != currentCommunity.orEmpty().trim() ||
                passportNumber.trim() != currentPassport.orEmpty().trim() ||
                licenseNumber.trim() != currentLicense.orEmpty().trim() ||
                docType.trim() != savedDocType.trim() ||
                docNumber.trim() != currentDocNumber.orEmpty().trim() ||
                issuingCountry.trim() != currentIssuingCountry.orEmpty().trim() ||
                docExpiryDate.trim() != currentExpiryDate.orEmpty().trim()
        }
    }

    val processImageUri: (Uri) -> Unit = { uri ->
        coroutineScope.launch {
            isProcessingPhoto = true
            errorMessage = null
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = context.contentResolver
                    val orientation = try {
                        resolver.openInputStream(uri)?.use { stream ->
                            val exifInterface = ExifInterface(stream)
                            exifInterface.getAttributeInt(
                                ExifInterface.TAG_ORIENTATION,
                                ExifInterface.ORIENTATION_UNDEFINED
                            )
                        } ?: ExifInterface.ORIENTATION_UNDEFINED
                    } catch (_: Exception) {
                        ExifInterface.ORIENTATION_UNDEFINED
                    }

                    @Suppress("DEPRECATION")
                    val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val source = ImageDecoder.createSource(resolver, uri)
                        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                            decoder.isMutableRequired = true
                            val maxDim = maxOf(info.size.width, info.size.height)
                            if (maxDim > 1600) {
                                val factor = (maxDim / 1600f).toInt().coerceAtLeast(1)
                                decoder.setTargetSampleSize(factor)
                            }
                        }
                    } else {
                        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                            ?: throw IllegalStateException("Unable to decode image stream")
                    }

                    val matrix = Matrix()
                    when (orientation) {
                        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
                        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
                        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
                    }
                    val orientedBitmap = if (!matrix.isIdentity) {
                        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                    } else {
                        bitmap
                    }

                    val size = minOf(orientedBitmap.width, orientedBitmap.height)
                    val x = (orientedBitmap.width - size) / 2
                    val y = (orientedBitmap.height - size) / 2
                    var squaredBitmap = Bitmap.createBitmap(orientedBitmap, x, y, size, size)
                    if (squaredBitmap.config != Bitmap.Config.ARGB_8888) {
                        squaredBitmap = squaredBitmap.copy(Bitmap.Config.ARGB_8888, true)
                    }

                    val scaledBitmap = Bitmap.createScaledBitmap(squaredBitmap, 800, 800, true)
                    val outputStream = ByteArrayOutputStream()
                    scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 90, outputStream)
                    Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
                }
            }
            isProcessingPhoto = false
            result
                .onSuccess { base64 ->
                    viewModel.updateProfilePhoto(base64)
                    Toast.makeText(
                        context,
                        if (isFrench) "Photo de profil mise à jour." else "Profile photo updated.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .onFailure {
                    errorMessage = if (isFrench) {
                        "Impossible de traiter la photo sélectionnée. Veuillez réessayer."
                    } else {
                        "Unable to process the selected photo. Please try again."
                    }
                }
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            processImageUri(uri)
        }
    }

    val docOcrLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    val result = DocumentOcrProcessor.extractCredentialsFromImageUri(context, uri)
                    if (result.fullName.isNotBlank()) {
                        fullName = result.fullName
                        markEdited("fullName")
                    }
                    if (result.dateOfBirth.isNotBlank()) {
                        dob = result.dateOfBirth
                        markEdited("dob")
                    }
                    if (result.docNumber.isNotBlank()) {
                        docNumber = result.docNumber
                        markEdited("docNumber")
                        if (result.docType.contains("Passport", ignoreCase = true)) {
                            passportNumber = result.docNumber
                            markEdited("passportNumber")
                        }
                    }
                    if (result.docType.isNotBlank()) {
                        docType = result.docType
                        markEdited("docType")
                    }
                    if (result.issuingCountry.isNotBlank()) {
                        issuingCountry = result.issuingCountry
                        markEdited("issuingCountry")
                    }
                    if (result.expiryDate.isNotBlank()) {
                        docExpiryDate = result.expiryDate
                        markEdited("docExpiryDate")
                    }
                    Toast.makeText(
                        context,
                        if (isFrench) "OCR : données du document extraites !" else "OCR: document data extracted!",
                        Toast.LENGTH_SHORT
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        context,
                        if (isFrench) "Erreur OCR : ${e.message}" else "OCR error: ${e.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    val docPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            isUploadingDoc = true
            errorMessage = null
            val defaultLabel = if (isFrench) "Document joint" else "Attached document"
            viewModel.uploadUserDocument(uri, defaultLabel) { success ->
                isUploadingDoc = false
                if (success) {
                    Toast.makeText(
                        context,
                        if (isFrench) "Document ajouté au profil." else "Document added to profile.",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    errorMessage = if (isFrench) {
                        "Erreur lors du téléchargement du document."
                    } else {
                        "Failed to upload the selected document."
                    }
                }
            }
        }
    }

    val displayHeaderName = remember(fullName, currentFullName, cachedProfile, currentUser, isFrench) {
        fullName.takeIf { it.isNotBlank() }
            ?: currentFullName?.takeIf { it.isNotBlank() }
            ?: cachedProfile?.fullName?.takeIf { it.isNotBlank() }
            ?: currentUser?.displayName?.takeIf { it.isNotBlank() }
            ?: if (isFrench) "Membre IDMuslim" else "IDMuslim Member"
    }

    var communityExpanded by remember { mutableStateOf(false) }
    var communitySearchResults by remember { mutableStateOf(emptyList<String>()) }
    var suppressCommunitySearch by remember { mutableStateOf(true) }

    LaunchedEffect(community) {
        if (community.isBlank() || suppressCommunitySearch) {
            communityExpanded = false
            return@LaunchedEffect
        }
        delay(500)
        try {
            val apiKey = BuildConfig.PLACES_API_KEY
            if (apiKey.isNotEmpty() && apiKey != "YOUR_GOOGLE_PLACES_API_KEY") {
                val response = PlacesApiClient.api.getPlacePredictions(
                    input = community,
                    apiKey = apiKey
                )
                if (response.status == "OK") {
                    communitySearchResults = response.predictions?.map { it.description }.orEmpty()
                    communityExpanded = communitySearchResults.isNotEmpty()
                } else {
                    communitySearchResults = emptyList()
                    communityExpanded = false
                }
            }
        } catch (_: Exception) {
            communitySearchResults = emptyList()
            communityExpanded = false
        }
    }

    var docTypeMenuExpanded by remember { mutableStateOf(false) }
    val docTypes = remember { listOf("Passport", "CNI (National ID)", "Driver's License") }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = Translations.get(language, "edit_profile_title"),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("edit_profile_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.profile_back_cd)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                    navigationIconContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { paddingValues ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 680.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    ProfileIdentityHeaderCard(
                        displayName = displayHeaderName,
                        memberId = resolvedMemberId,
                        email = currentUser?.email,
                        verificationStatus = verificationStatus,
                        isVerified = isUserVerified,
                        isSuspended = isAccountSuspended,
                        isOnline = isOnline,
                        cardThemeIndex = cardTheme,
                        decodedPhoto = decodedBitmap,
                        isProcessingPhoto = isProcessingPhoto,
                        isFrench = isFrench,
                        onChangePhotoClick = {
                            galleryLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )

                    val providerLabel = remember(currentUser, isFrench) {
                        val providerIds = currentUser?.providerData?.map { it.providerId }.orEmpty()
                        when {
                            "google.com" in providerIds -> "Google ID"
                            "password" in providerIds -> if (isFrench) "Email" else "Email"
                            else -> "Firebase"
                        }
                    }
                    ProfileLinkedAuthAccountCard(
                        providerLabel = providerLabel,
                        email = currentUser?.email,
                        uid = currentUser?.uid,
                        memberId = resolvedMemberId,
                        isEmailVerified = currentUser?.isEmailVerified == true,
                        isFrench = isFrench
                    )

                    ProfileOcrScanBanner(
                        isFrench = isFrench,
                        onScanClick = {
                            docOcrLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }
                    )

                    ProfileSectionCard(
                        title = Translations.get(language, "personal_info"),
                        subtitle = if (isFrench) {
                            "Données affichées sur votre identité numérique"
                        } else {
                            "Details displayed on your digital identity"
                        },
                        icon = Icons.Default.Person
                    ) {
                        OutlinedTextField(
                            value = fullName,
                            onValueChange = {
                                fullName = it
                                markEdited("fullName")
                            },
                            label = { Text(Translations.get(language, "full_name")) },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_name_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = dob,
                            onValueChange = {
                                dob = it
                                markEdited("dob")
                            },
                            label = { Text(Translations.get(language, "dob_label")) },
                            placeholder = { Text(if (isFrench) "JJ/MM/AAAA" else "DD/MM/YYYY") },
                            leadingIcon = { Icon(Icons.Default.Cake, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_dob_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = residency,
                            onValueChange = {
                                residency = it
                                markEdited("residency")
                            },
                            label = { Text(Translations.get(language, "residence_label")) },
                            leadingIcon = { Icon(Icons.Default.Public, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_country_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        ExposedDropdownMenuBox(
                            expanded = communityExpanded,
                            onExpandedChange = { communityExpanded = !communityExpanded }
                        ) {
                            OutlinedTextField(
                                value = community,
                                onValueChange = {
                                    community = it
                                    markEdited("community")
                                    suppressCommunitySearch = false
                                },
                                label = { Text(Translations.get(language, "community_affiliation")) },
                                leadingIcon = { Icon(Icons.Default.Groups, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(MenuAnchorType.PrimaryEditable, true)
                                    .testTag("profile_community_input"),
                                shape = RoundedCornerShape(12.dp)
                            )
                            ExposedDropdownMenu(
                                expanded = communityExpanded,
                                onDismissRequest = { communityExpanded = false }
                            ) {
                                communitySearchResults.forEach { result ->
                                    DropdownMenuItem(
                                        text = { Text(result) },
                                        onClick = {
                                            community = result
                                            markEdited("community")
                                            suppressCommunitySearch = true
                                            communityExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    ProfileSectionCard(
                        title = if (isFrench) "Détails officiels de vérification" else "Official Verification Details",
                        subtitle = if (isFrench) {
                            "Utilisés uniquement pour la certification IDMuslim"
                        } else {
                            "Used strictly for IDMuslim identity verification"
                        },
                        icon = Icons.Default.Security
                    ) {
                        OutlinedTextField(
                            value = passportNumber,
                            onValueChange = {
                                passportNumber = it
                                markEdited("passportNumber")
                            },
                            label = { Text(if (isFrench) "Numéro de passeport" else "Passport number") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_passport_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = licenseNumber,
                            onValueChange = {
                                licenseNumber = it
                                markEdited("licenseNumber")
                            },
                            label = { Text(if (isFrench) "Numéro de permis" else "Driver's license number") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_license_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        ExposedDropdownMenuBox(
                            expanded = docTypeMenuExpanded,
                            onExpandedChange = { docTypeMenuExpanded = !docTypeMenuExpanded }
                        ) {
                            OutlinedTextField(
                                value = docType,
                                onValueChange = {},
                                readOnly = true,
                                label = {
                                    Text(if (isFrench) "Type de document d'identité" else "Identity document type")
                                },
                                leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null) },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = docTypeMenuExpanded) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .menuAnchor(MenuAnchorType.PrimaryNotEditable, true)
                                    .testTag("profile_doc_type_dropdown"),
                                shape = RoundedCornerShape(12.dp)
                            )
                            ExposedDropdownMenu(
                                expanded = docTypeMenuExpanded,
                                onDismissRequest = { docTypeMenuExpanded = false }
                            ) {
                                docTypes.forEach { type ->
                                    DropdownMenuItem(
                                        text = { Text(type) },
                                        onClick = {
                                            docType = type
                                            markEdited("docType")
                                            docTypeMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = docNumber,
                            onValueChange = {
                                docNumber = it
                                markEdited("docNumber")
                            },
                            label = {
                                Text(if (isFrench) "Numéro du document officiel" else "Official document number")
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_doc_number_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = issuingCountry,
                            onValueChange = {
                                issuingCountry = it
                                markEdited("issuingCountry")
                            },
                            label = { Text(if (isFrench) "Pays d'émission" else "Issuing country") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_issuing_country_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = docExpiryDate,
                            onValueChange = {
                                docExpiryDate = it
                                markEdited("docExpiryDate")
                            },
                            label = {
                                Text(
                                    if (isFrench) {
                                        "Date d'expiration (JJ/MM/AAAA)"
                                    } else {
                                        "Expiry date (DD/MM/YYYY)"
                                    }
                                )
                            },
                            placeholder = { Text(if (isFrench) "JJ/MM/AAAA" else "DD/MM/YYYY") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_doc_expiry_input"),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    ProfileSectionCard(
                        title = if (isFrench) "Documents joints" else "Attached documents",
                        subtitle = if (isFrench) {
                            "Pièces justificatives PDF stockées de manière sécurisée"
                        } else {
                            "Supporting PDF files stored securely"
                        },
                        icon = Icons.Default.FolderOpen
                    ) {
                        if (userDocs.isEmpty()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            ) {
                                Text(
                                    text = if (isFrench) {
                                        "Aucun document joint pour le moment."
                                    } else {
                                        "No documents attached yet."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 18.dp, horizontal = 16.dp)
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                userDocs.forEach { doc ->
                                    ProfileAttachedDocumentRow(
                                        docId = doc.id,
                                        docName = doc.name,
                                        uploadedAtMillis = doc.uploadedAt,
                                        onDeleteClick = {
                                            viewModel.deleteUserDocument(doc.id) { deleted ->
                                                if (deleted) {
                                                    Toast.makeText(
                                                        context,
                                                        if (isFrench) "Document supprimé." else "Document deleted.",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                    )
                                }
                            }
                            if (hasMoreDocs) {
                                Spacer(modifier = Modifier.height(10.dp))
                                OutlinedButton(
                                    onClick = { viewModel.loadMoreUserDocuments() },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("load_more_documents_button")
                                ) {
                                    Text(
                                        if (isFrench) "Charger plus de documents" else "Load more documents"
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Button(
                            onClick = { docPickerLauncher.launch("application/pdf") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("profile_add_document_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                            ),
                            shape = RoundedCornerShape(12.dp),
                            enabled = !isUploadingDoc
                        ) {
                            if (isUploadingDoc) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(Icons.Default.Add, contentDescription = null)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (isFrench) "Ajouter un document (PDF)" else "Add document (PDF)",
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    errorMessage?.let { msg ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = msg,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }

                    if (hasUnsavedChanges) {
                        ProfileUnsavedChangesBanner(isFrench = isFrench)
                    }

                    Button(
                        onClick = {
                            val trimmedName = fullName.trim()
                            val trimmedDob = dob.trim()
                            val trimmedResidency = residency.trim()
                            val trimmedCommunity = community.trim()
                            val trimmedPassport = passportNumber.trim()
                            val trimmedLicense = licenseNumber.trim()
                            val trimmedDocType = docType.trim()
                            val trimmedDocNumber = docNumber.trim()
                            val trimmedIssuingCountry = issuingCountry.trim()
                            val trimmedExpiry = docExpiryDate.trim()

                            if (trimmedName.isBlank() || trimmedDob.isBlank() || trimmedResidency.isBlank() || trimmedCommunity.isBlank()) {
                                errorMessage = Translations.get(language, "error_required_fields")
                                return@Button
                            }
                            if (!isStrictDateValid(trimmedDob)) {
                                errorMessage = Translations.get(language, "error_invalid_date")
                                return@Button
                            }
                            if (trimmedExpiry.isNotEmpty() && !isStrictDateValid(trimmedExpiry)) {
                                errorMessage = if (isFrench) {
                                    "La date d'expiration doit être une date valide au format JJ/MM/AAAA"
                                } else {
                                    "Expiry date must be a valid date in DD/MM/YYYY format"
                                }
                                return@Button
                            }
                            errorMessage = null

                            val hasChanged = (trimmedName != currentFullName.orEmpty().trim()) ||
                                (trimmedDob != currentDob.orEmpty().trim()) ||
                                (trimmedResidency != currentResidency.orEmpty().trim()) ||
                                (trimmedCommunity != currentCommunity.orEmpty().trim()) ||
                                (trimmedPassport != currentPassport.orEmpty().trim()) ||
                                (trimmedLicense != currentLicense.orEmpty().trim()) ||
                                (trimmedDocType != (currentDocType?.takeIf { it.isNotBlank() } ?: DEFAULT_DOC_TYPE).trim()) ||
                                (trimmedDocNumber != currentDocNumber.orEmpty().trim()) ||
                                (trimmedIssuingCountry != currentIssuingCountry.orEmpty().trim()) ||
                                (trimmedExpiry != currentExpiryDate.orEmpty().trim())

                            if (hasChanged) {
                                viewModel.updateProfileFullName(trimmedName)
                                viewModel.updateProfileDob(trimmedDob)
                                viewModel.updateProfileResidency(trimmedResidency)
                                viewModel.updateProfileCommunityAffiliation(trimmedCommunity)
                                viewModel.updateProfilePassportNumber(trimmedPassport)
                                viewModel.updateProfileLicenseNumber(trimmedLicense)
                                viewModel.updateProfileDocType(trimmedDocType)
                                viewModel.updateProfileDocNumber(trimmedDocNumber)
                                viewModel.updateProfileIssuingCountry(trimmedIssuingCountry)
                                viewModel.updateProfileExpiryDate(trimmedExpiry)

                                viewModel.saveProfileToFirestore(
                                    fullName = trimmedName,
                                    dob = trimmedDob,
                                    residency = trimmedResidency,
                                    community = trimmedCommunity,
                                    passportNumber = trimmedPassport,
                                    licenseNumber = trimmedLicense,
                                    docType = trimmedDocType,
                                    docNumber = trimmedDocNumber,
                                    issuingCountry = trimmedIssuingCountry,
                                    expiryDate = trimmedExpiry
                                )

                                viewModel.invalidateVerification()
                                viewModel.logActivity(
                                    "PROFILE_UPDATE",
                                    "User updated personal profile information and triggered ID re-verification."
                                )
                                Toast.makeText(
                                    context,
                                    if (isFrench) {
                                        "Profil mis à jour. Une re-vérification a été lancée."
                                    } else {
                                        "Profile updated. Identity re-verification triggered."
                                    },
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    if (isFrench) "Aucune modification détectée." else "No changes detected.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            onNavigateBack()
                        },
                        enabled = !isProcessingPhoto && !isUploadingDoc,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .testTag("profile_save_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Save,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = Translations.get(language, "save_changes"),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Text(
                        text = Translations.get(language, "reverification_warning"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 24.dp)
                    )
                }
            }
        }
    }
}

private fun isStrictDateValid(input: String): Boolean {
    if (!Regex("^\\d{2}/\\d{2}/\\d{4}$").matches(input)) return false
    return try {
        val formatter = SimpleDateFormat("dd/MM/yyyy", Locale.US).apply {
            isLenient = false
        }
        formatter.parse(input) != null
    } catch (_: Exception) {
        false
    }
}
