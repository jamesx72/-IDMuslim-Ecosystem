package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.viewmodels.EventViewModel
import com.patrykandpatrick.vico.compose.axis.horizontal.rememberBottomAxis
import com.patrykandpatrick.vico.compose.axis.vertical.rememberStartAxis
import com.patrykandpatrick.vico.compose.chart.Chart
import com.patrykandpatrick.vico.compose.chart.column.columnChart
import com.patrykandpatrick.vico.core.entry.entryModelOf

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(
    viewModel: EventViewModel,
    onOpenAnalytics: () -> Unit = {}
) {
    val events by viewModel.allEvents.collectAsState()
    val activityLogs by viewModel.activityLogs.collectAsState()
    val usersList by viewModel.usersList.collectAsState()
    val hasMoreUsers by viewModel.hasMoreUsers.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("Tous") }

    LaunchedEffect(selectedFilter) {
        val filterVerified = when (selectedFilter) {
            "Vérifiés" -> true
            "Non Vérifiés" -> false
            else -> null
        }
        viewModel.loadAllUsers(filterVerified = filterVerified)
    }

    val chartEntryModel = remember(activityLogs) {
        val counts = mutableMapOf<Int, Int>()
        val calendar = java.util.Calendar.getInstance()
        activityLogs.forEach { log ->
            calendar.timeInMillis = log.timestamp
            val dayOfYear = calendar.get(java.util.Calendar.DAY_OF_YEAR)
            counts[dayOfYear] = counts.getOrDefault(dayOfYear, 0) + 1
        }
        val today = java.util.Calendar.getInstance().get(java.util.Calendar.DAY_OF_YEAR)
        
        entryModelOf(
            counts.getOrDefault(today - 6, 0),
            counts.getOrDefault(today - 5, 0),
            counts.getOrDefault(today - 4, 0),
            counts.getOrDefault(today - 3, 0),
            counts.getOrDefault(today - 2, 0),
            counts.getOrDefault(today - 1, 0),
            counts.getOrDefault(today, 0)
        )
    }

    val totalEvents = events.size
    val totalRegistrations = events.sumOf { it.maxTickets - it.availableTickets }
    val totalRevenue = events.sumOf { (it.maxTickets - it.availableTickets) * it.price }

    val filteredMembers = remember(searchQuery, selectedFilter, usersList) {
        usersList.filter { member ->
            val matchesQuery = member.fullName.contains(searchQuery, ignoreCase = true) ||
                               member.uid.contains(searchQuery, ignoreCase = true) ||
                               member.idNumber.contains(searchQuery, ignoreCase = true)
            val matchesFilter = when (selectedFilter) {
                "Vérifiés" -> member.isVerified
                "Non Vérifiés" -> !member.isVerified
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Tableau de Bord Administrateur") },
                actions = {
                    IconButton(
                        onClick = onOpenAnalytics
                    ) {
                        Icon(
                            imageVector = Icons.Default.Analytics,
                            contentDescription = "Ouvrir le tableau analytique temps réel",
                            tint = MaterialTheme.colorScheme.secondary
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground
                )
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(
                    text = "Vue d'ensemble",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    DashboardCard(
                        modifier = Modifier.weight(1f),
                        title = "Inscriptions",
                        value = totalRegistrations.toString(),
                        icon = Icons.Default.People
                    )
                    DashboardCard(
                        modifier = Modifier.weight(1f),
                        title = "Revenus",
                        value = "$totalRevenue €",
                        icon = Icons.Default.AttachMoney
                    )
                }
            }

            item {
                Text(
                    text = "Tendances d'Activité (7 derniers jours)",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth().height(220.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        Chart(
                            chart = columnChart(),
                            model = chartEntryModel,
                            startAxis = rememberStartAxis(),
                            bottomAxis = rememberBottomAxis(),
                        )
                    }
                }
            }

            item {
                Text(
                    text = "Recherche de Membres",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("Rechercher par nom ou numéro ID...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Rechercher") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.FilterList, contentDescription = "Filtrer", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("Filtre :", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    
                    val filters = listOf("Tous", "Vérifiés", "Non Vérifiés")
                    filters.forEach { filter ->
                        FilterChip(
                            selected = selectedFilter == filter,
                            onClick = { selectedFilter = filter },
                            label = { Text(filter) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        )
                    }
                }
            }

            items(filteredMembers, key = { it.uid }) { member ->
                MemberListItem(
                    member = member,
                    onToggle = { viewModel.toggleUserVerification(member.uid, member.isVerified) },
                    onEditId = { newId -> viewModel.updateUserIdNumber(member.uid, newId) },
                    onSuspendToggle = { viewModel.toggleUserSuspension(member.uid, member.isSuspended) }
                )
            }

            if (hasMoreUsers) {
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        OutlinedButton(onClick = { viewModel.loadMoreUsers() }) {
                            Text("Charger plus de membres")
                        }
                    }
                }
            }
            
            if (filteredMembers.isEmpty()) {
                item {
                    Text(
                        text = "Aucun membre trouvé.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun MemberListItem(member: com.example.data.UserDto, onToggle: () -> Unit, onEditId: (String) -> Unit, onSuspendToggle: () -> Unit = {}) {
    var showEditDialog by remember { mutableStateOf(false) }
    
    if (showEditDialog) {
        var editIdValue by remember { mutableStateOf(member.idNumber) }
        AlertDialog(
            onDismissRequest = { showEditDialog = false },
            title = { Text("Modifier le N° de Citoyen") },
            text = {
                OutlinedTextField(
                    value = editIdValue,
                    onValueChange = { editIdValue = it },
                    label = { Text("N° de Citoyen") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    onEditId(editIdValue)
                    showEditDialog = false
                }) {
                    Text("Enregistrer")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditDialog = false }) {
                    Text("Annuler")
                }
            }
        )
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = member.fullName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = member.idNumber.ifEmpty { "ID: ${member.uid.take(8).uppercase()}" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    IconButton(onClick = { showEditDialog = true }, modifier = Modifier.size(24.dp)) {
                        Icon(
                            imageVector = Icons.Default.Edit, 
                            contentDescription = "Edit ID",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(
                    modifier = Modifier
                        .background(
                            if (member.isVerified) Color(0xFF34D399).copy(alpha = 0.2f) else Color(0xFFFBBF24).copy(alpha = 0.2f),
                            RoundedCornerShape(50)
                        )
                        .clickable { onToggle() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(if (member.isVerified) Color(0xFF34D399) else Color(0xFFFBBF24), CircleShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (member.isVerified) "Vérifié" else "Non Vérifié",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (member.isVerified) Color(0xFF0F5132) else Color(0xFF92400E),
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier
                        .background(
                            if (member.isSuspended) Color(0xFFEF4444).copy(alpha = 0.2f) else Color(0xFF6B7280).copy(alpha = 0.2f),
                            RoundedCornerShape(50)
                        )
                        .clickable { onSuspendToggle() }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(if (member.isSuspended) Color(0xFFEF4444) else Color(0xFF6B7280), CircleShape)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (member.isSuspended) "Suspendu" else "Suspendre",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (member.isSuspended) Color(0xFF991B1B) else Color(0xFF374151),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun DashboardCard(modifier: Modifier = Modifier, title: String, value: String, icon: ImageVector) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
            )
        }
    }
}
