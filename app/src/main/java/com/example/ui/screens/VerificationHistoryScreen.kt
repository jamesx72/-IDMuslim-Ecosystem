package com.example.ui.screens

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.security.AuditCategory
import com.example.security.RawAuditEntry
import com.example.security.VerificationAuditChain
import com.example.security.VerifiedAuditEntry
import com.example.ui.viewmodels.EventViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerificationHistoryScreen(
    viewModel: EventViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val language by viewModel.language.collectAsStateWithLifecycle()
    val cloudLogs by viewModel.userActivityLogs.collectAsStateWithLifecycle()
    val localLogs by viewModel.activityLogs.collectAsStateWithLifecycle()
    val hasMoreActivityLogs by viewModel.hasMoreActivityLogs.collectAsStateWithLifecycle()
    val isFrench = language.equals("fr", ignoreCase = true)

    BackHandler(onBack = onNavigateBack)

    LaunchedEffect(Unit) {
        viewModel.loadUserActivityLogs(force = false)
    }

    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<AuditCategory?>(null) }
    var selectedEntry by remember { mutableStateOf<VerifiedAuditEntry?>(null) }

    val chainedEntries = remember(cloudLogs, localLogs) {
        val rawCloud = cloudLogs.map {
            RawAuditEntry(
                id = "cloud_${it.id}",
                timestamp = it.timestamp,
                actionType = it.actionType,
                description = it.description,
                location = it.location,
                isCloudBacked = true
            )
        }
        val rawLocal = localLogs.map {
            RawAuditEntry(
                id = "local_${it.id}",
                timestamp = it.timestamp,
                actionType = it.actionType,
                description = it.description,
                location = it.location,
                isCloudBacked = false
            )
        }
        val merged = VerificationAuditChain.mergeAndDeduplicate(rawCloud, rawLocal)
        VerificationAuditChain.buildChainedEntries(merged)
    }

    val chainRoot = remember(chainedEntries) {
        VerificationAuditChain.computeChainRootSha256(chainedEntries)
    }

    val filteredEntries = remember(chainedEntries, searchQuery, selectedCategory) {
        val q = searchQuery.trim().lowercase(Locale.getDefault())
        chainedEntries.filter { entry ->
            val matchesCat = selectedCategory == null || entry.category == selectedCategory
            val matchesQuery = q.isEmpty() ||
                entry.actionType.lowercase(Locale.getDefault()).contains(q) ||
                entry.description.lowercase(Locale.getDefault()).contains(q) ||
                entry.location.lowercase(Locale.getDefault()).contains(q) ||
                entry.entryHashSha256.lowercase(Locale.getDefault()).contains(q)
            matchesCat && matchesQuery
        }
    }

    val cloudCount = remember(chainedEntries) { chainedEntries.count { it.isCloudBacked } }
    val verificationCount = remember(chainedEntries) {
        chainedEntries.count { it.category == AuditCategory.VERIFICATION }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isFrench) "Historique des Vérifications" else "Verification History",
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("verification_history_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isFrench) "Retour" else "Back"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.loadUserActivityLogs() },
                        modifier = Modifier.testTag("verification_history_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = if (isFrench) "Actualiser le journal" else "Refresh audit log"
                        )
                    }
                    if (chainRoot.isNotBlank()) {
                        IconButton(
                            onClick = {
                                copySensitiveAuditText(
                                    context = context,
                                    label = "IDMuslim Audit Chain Root SHA-256",
                                    value = "SHA-256:$chainRoot",
                                    toastMessage = if (isFrench) {
                                        "Empreinte racine SHA-256 copiée."
                                    } else {
                                        "SHA-256 chain root copied."
                                    }
                                )
                            },
                            modifier = Modifier.testTag("verification_history_copy_root_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = if (isFrench) "Copier l'empreinte racine" else "Copy chain root"
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.06f),
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
                .padding(innerPadding)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .align(Alignment.TopCenter)
                    .testTag("verification_history_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "integrity_summary") {
                    AuditIntegrityHeaderCard(
                        totalEntries = chainedEntries.size,
                        cloudEntries = cloudCount,
                        verificationEntries = verificationCount,
                        chainRoot = chainRoot,
                        isFrench = isFrench
                    )
                }

                item(key = "search_bar") {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = {
                            Text(
                                text = if (isFrench) {
                                    "Rechercher une vérification, un lieu ou un hash..."
                                } else {
                                    "Search a verification, location, or hash..."
                                }
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null
                            )
                        },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = if (isFrench) "Effacer la recherche" else "Clear search"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("verification_history_search_input")
                    )
                }

                item(key = "category_chips") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val chipOptions = listOf(
                            null to (if (isFrench) "Toutes" else "All"),
                            AuditCategory.VERIFICATION to (if (isFrench) "Vérifications" else "Verifications"),
                            AuditCategory.IDENTITY_SECURITY to (if (isFrench) "Identité & Sécurité" else "Identity & Security"),
                            AuditCategory.VAULT_DOCUMENTS to (if (isFrench) "Coffre & Docs" else "Vault & Docs"),
                            AuditCategory.PAYMENTS to (if (isFrench) "Paiements" else "Payments")
                        )
                        chipOptions.forEach { (category, label) ->
                            val selected = selectedCategory == category
                            FilterChip(
                                selected = selected,
                                onClick = { selectedCategory = category },
                                label = {
                                    Text(
                                        text = label,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("audit_filter_${category?.name?.lowercase(Locale.US) ?: "all"}")
                            )
                        }
                    }
                }

                if (filteredEntries.isEmpty()) {
                    item(key = "empty_state") {
                        AuditEmptyStateCard(
                            hasSearchOrFilter = searchQuery.isNotBlank() || selectedCategory != null,
                            isFrench = isFrench,
                            onResetFilters = {
                                searchQuery = ""
                                selectedCategory = null
                            }
                        )
                    }
                } else {
                    items(items = filteredEntries, key = { it.id }) { entry ->
                        AuditLogEntryCard(
                            entry = entry,
                            isFrench = isFrench,
                            onClick = { selectedEntry = entry }
                        )
                    }
                }

                if (hasMoreActivityLogs) {
                    item(key = "load_more") {
                        OutlinedButton(
                            onClick = { viewModel.loadMoreUserActivityLogs() },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("verification_history_load_more_button")
                        ) {
                            Text(
                                text = if (isFrench) "Charger plus d'entrées" else "Load more entries",
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                item(key = "bottom_spacer") {
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }

    selectedEntry?.let { entry ->
        AuditEntryDetailDialog(
            entry = entry,
            isFrench = isFrench,
            onCopyProof = {
                val proofText = buildString {
                    append("IDMuslim Audit Proof\n")
                    append("Action: ${entry.actionType}\n")
                    append("Timestamp (UTC): ${entry.isoTimestampUtc}\n")
                    append("Epoch (ms): ${entry.timestamp}\n")
                    append("Location: ${entry.location}\n")
                    append("Source: ${if (entry.isCloudBacked) "FIRESTORE" else "LOCAL_ROOM"}\n")
                    append("Previous Hash: ${entry.previousHashShort}\n")
                    append("SHA-256: ${entry.entryHashSha256}\n")
                    append("Details: ${entry.description}")
                }
                copySensitiveAuditText(
                    context = context,
                    label = "IDMuslim Verification Audit Entry",
                    value = proofText,
                    toastMessage = if (isFrench) "Entrée d'audit copiée." else "Audit entry copied."
                )
            },
            onDismiss = { selectedEntry = null }
        )
    }
}

@Composable
private fun AuditIntegrityHeaderCard(
    totalEntries: Int,
    cloudEntries: Int,
    verificationEntries: Int,
    chainRoot: String,
    isFrench: Boolean
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.3f)),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("verification_history_integrity_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.VerifiedUser,
                            contentDescription = if (isFrench) "Journal chaîné SHA-256" else "SHA-256 chained audit log",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isFrench) "Chaîne d'audit SHA-256 active" else "SHA-256 audit chain active",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = if (isFrench) {
                            "Chaque entrée est horodatée en UTC et chaînée cryptographiquement."
                        } else {
                            "Each entry is UTC-timestamped and cryptographically hash-chained."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AuditStatPill(
                    label = if (isFrench) "Total" else "Total",
                    value = totalEntries.toString(),
                    modifier = Modifier.weight(1f)
                )
                AuditStatPill(
                    label = if (isFrench) "Vérifications" else "Checks",
                    value = verificationEntries.toString(),
                    modifier = Modifier.weight(1f)
                )
                AuditStatPill(
                    label = if (isFrench) "Cloud" else "Cloud",
                    value = cloudEntries.toString(),
                    modifier = Modifier.weight(1f)
                )
            }

            if (chainRoot.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isFrench) "Racine : " else "Root: ",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = VerificationAuditChain.formatReadableHash(chainRoot),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AuditStatPill(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 8.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun AuditLogEntryCard(
    entry: VerifiedAuditEntry,
    isFrench: Boolean,
    onClick: () -> Unit
) {
    val (icon, categoryLabel) = categoryVisuals(entry.category, isFrench)
    val accentColor = when (entry.category) {
        AuditCategory.VERIFICATION -> MaterialTheme.colorScheme.primary
        AuditCategory.IDENTITY_SECURITY -> MaterialTheme.colorScheme.tertiary
        AuditCategory.VAULT_DOCUMENTS -> MaterialTheme.colorScheme.secondary
        AuditCategory.PAYMENTS -> MaterialTheme.colorScheme.primary
        AuditCategory.OTHER -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("audit_entry_card_${entry.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = accentColor.copy(alpha = 0.14f),
                    modifier = Modifier.size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = categoryLabel,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.actionType.replace('_', ' '),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = categoryLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = accentColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (entry.isCloudBacked) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (entry.isCloudBacked) Icons.Default.CloudDone else Icons.Default.PhoneAndroid,
                            contentDescription = null,
                            tint = if (entry.isCloudBacked) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = if (entry.isCloudBacked) "Cloud" else if (isFrench) "Local" else "Local",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (entry.isCloudBacked) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }

            if (entry.description.isNotBlank()) {
                Text(
                    text = entry.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = formatLocalDateTime(entry.timestamp, isFrench),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Text(
                    text = "#${entry.entryHashSha256.take(10).uppercase(Locale.US)}",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun AuditEmptyStateCard(
    hasSearchOrFilter: Boolean,
    isFrench: Boolean,
    onResetFilters: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp)
            .testTag("verification_history_empty_state")
    ) {
        Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = when {
                    hasSearchOrFilter && isFrench -> "Aucun événement ne correspond"
                    hasSearchOrFilter -> "No matching events"
                    isFrench -> "Aucune vérification enregistrée"
                    else -> "No verification events yet"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Text(
                text = when {
                    hasSearchOrFilter && isFrench -> "Modifiez votre recherche ou réinitialisez les filtres."
                    hasSearchOrFilter -> "Try adjusting your search query or reset filters."
                    isFrench -> "Vos scans, vérifications d'identité et événements de sécurité apparaîtront ici avec un horodatage sécurisé."
                    else -> "Your identity scans, verification requests, and security events will appear here with secure timestamps."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (hasSearchOrFilter) {
                OutlinedButton(
                    onClick = onResetFilters,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(if (isFrench) "Réinitialiser les filtres" else "Reset filters")
                }
            }
        }
    }
}

@Composable
private fun AuditEntryDetailDialog(
    entry: VerifiedAuditEntry,
    isFrench: Boolean,
    onCopyProof: () -> Unit,
    onDismiss: () -> Unit
) {
    val (icon, categoryLabel) = categoryVisuals(entry.category, isFrench)
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = RoundedCornerShape(26.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 10.dp),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .padding(vertical = 24.dp)
                .testTag("audit_entry_detail_dialog")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = entry.actionType.replace('_', ' '),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = categoryLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("audit_detail_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = if (isFrench) "Fermer" else "Close"
                        )
                    }
                }

                HorizontalDivider()

                AuditDetailField(
                    label = if (isFrench) "Description" else "Description",
                    value = entry.description.ifBlank { "—" }
                )
                AuditDetailField(
                    label = if (isFrench) "Horodatage local" else "Local timestamp",
                    value = formatLocalDateTime(entry.timestamp, isFrench)
                )
                AuditDetailField(
                    label = if (isFrench) "Horodatage UTC (ISO-8601)" else "UTC timestamp (ISO-8601)",
                    value = "${entry.isoTimestampUtc} (${entry.timestamp} ms)",
                    monospace = true
                )
                AuditDetailField(
                    label = if (isFrench) "Lieu" else "Location",
                    value = entry.location,
                    leadingIcon = Icons.Default.LocationOn
                )
                AuditDetailField(
                    label = if (isFrench) "Source de journalisation" else "Log source",
                    value = if (entry.isCloudBacked) {
                        if (isFrench) "Synchronisé Firestore" else "Synced to Firestore"
                    } else {
                        if (isFrench) "Stockage local Room" else "Local Room storage"
                    }
                )
                AuditDetailField(
                    label = if (isFrench) "Lien précédent (chaîne)" else "Previous hash link",
                    value = entry.previousHashShort,
                    monospace = true,
                    leadingIcon = Icons.Default.Link
                )
                AuditDetailField(
                    label = if (isFrench) "Empreinte SHA-256 de l'entrée" else "Entry SHA-256 hash",
                    value = entry.entryHashSha256,
                    monospace = true,
                    leadingIcon = Icons.Default.Shield
                )

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onCopyProof,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("audit_detail_copy_button")
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isFrench) "Copier la preuve d'audit" else "Copy audit proof",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun AuditDetailField(
    label: String,
    value: String,
    monospace: Boolean = false,
    leadingIcon: ImageVector? = null
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(14.dp)
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

private fun categoryVisuals(category: AuditCategory, isFrench: Boolean): Pair<ImageVector, String> =
    when (category) {
        AuditCategory.VERIFICATION -> Icons.Default.QrCodeScanner to (if (isFrench) "Vérification" else "Verification")
        AuditCategory.IDENTITY_SECURITY -> Icons.Default.Security to (if (isFrench) "Identité & Sécurité" else "Identity & Security")
        AuditCategory.VAULT_DOCUMENTS -> Icons.Default.AccountBalanceWallet to (if (isFrench) "Coffre & Docs" else "Vault & Docs")
        AuditCategory.PAYMENTS -> Icons.Default.Payments to (if (isFrench) "Paiements" else "Payments")
        AuditCategory.OTHER -> Icons.Default.History to (if (isFrench) "Autre" else "Other")
    }

private fun formatLocalDateTime(epochMillis: Long, isFrench: Boolean): String {
    val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
    val pattern = if (isFrench) "dd MMM yyyy 'à' HH:mm:ss" else "MMM dd, yyyy HH:mm:ss"
    return SimpleDateFormat(pattern, locale).format(Date(epochMillis.coerceAtLeast(0L)))
}

private fun copySensitiveAuditText(
    context: Context,
    label: String,
    value: String,
    toastMessage: String
) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    val clip = ClipData.newPlainText(label, value).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
    }
    cm.setPrimaryClip(clip)
    Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
}
