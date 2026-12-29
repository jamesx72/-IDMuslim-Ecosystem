package com.example.ui.components

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.network.ApiClient
import com.example.notifications.PrayerNotificationScheduler
import com.example.utils.PrayerLocationHelper
import com.example.utils.PrayerLocationSource
import com.example.utils.PrayerScheduleResult
import com.example.utils.PrayerTimesCalculator
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PrayerTimesSection() {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val sessionManager = remember { ApiClient.getSessionManager() }
    val language = remember { sessionManager.getLanguage() }
    val isFr = language == "fr"

    val savedLocation = remember { sessionManager.getLastSolarLocation() }
    var latitude by remember { mutableDoubleStateOf(savedLocation.first) }
    var longitude by remember { mutableDoubleStateOf(savedLocation.second) }
    var locationLabel by remember { mutableStateOf(savedLocation.third ?: "Paris, France") }
    var locationSource by remember { mutableStateOf(PrayerLocationSource.DEFAULT) }
    var isLocating by remember { mutableStateOf(false) }
    var showAdhanSettingsDialog by remember { mutableStateOf(false) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var methodId by remember { mutableIntStateOf(sessionManager.getPrayerCalculationMethod()) }
    var madhab by remember { mutableStateOf(sessionManager.getPrayerMadhab()) }
    var highLatitudeRule by remember { mutableStateOf(sessionManager.getPrayerHighLatitudeRule()) }

    val fusedLocationClient = remember(context) {
        LocationServices.getFusedLocationProviderClient(context)
    }

    val schedule: PrayerScheduleResult = remember(
        latitude,
        longitude,
        methodId,
        madhab,
        highLatitudeRule,
        nowMillis / 60_000L
    ) {
        PrayerTimesCalculator.calculateSchedule(
            latitude = latitude,
            longitude = longitude,
            methodId = methodId,
            madhab = madhab,
            highLatitudeRule = highLatitudeRule,
            nowMillis = nowMillis
        )
    }

    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    LaunchedEffect(schedule.entries) {
        val timings = schedule.toTimings()
        if (sessionManager.getPrayerNotifications()) {
            PrayerNotificationScheduler.schedulePrayerNotifications(context, timings)
        } else {
            PrayerNotificationScheduler.cancelAllPrayerNotifications(context)
        }
    }

    val refreshLocation: () -> Unit = {
        coroutineScope.launch {
            isLocating = true
            val resolved = PrayerLocationHelper.fetchCurrentLocation(
                context = context,
                fusedLocationClient = fusedLocationClient,
                fallbackLat = latitude,
                fallbackLng = longitude,
                fallbackLabel = locationLabel
            )
            latitude = resolved.latitude
            longitude = resolved.longitude
            locationLabel = resolved.label
            locationSource = resolved.source
            if (resolved.source == PrayerLocationSource.GPS || resolved.source == PrayerLocationSource.LAST_KNOWN) {
                sessionManager.saveLastSolarLocation(resolved.latitude, resolved.longitude, resolved.label)
            }
            nowMillis = System.currentTimeMillis()
            isLocating = false
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        if (perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            refreshLocation()
        }
    }

    LaunchedEffect(Unit) {
        if (PrayerLocationHelper.hasLocationPermission(context)) {
            refreshLocation()
        }
    }

    val nextEntry = schedule.entryFor(schedule.nextPrayerKey)
    val remainingMillis = (schedule.nextPrayerTimeMillis - nowMillis).coerceAtLeast(0L)
    val remainingHours = (remainingMillis / 3_600_000L).toInt()
    val remainingMins = ((remainingMillis % 3_600_000L) / 60_000L).toInt()
    val remainingText = if (remainingHours > 0) "${remainingHours}h ${remainingMins}m" else "${remainingMins}m"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .testTag("prayer_times_section")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.LocationOn,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = if (isFr) "Horaires des Prières" else "Prayer Times",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$locationLabel · ${PrayerTimesCalculator.methodShortName(schedule.methodId)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            IconButton(
                onClick = {
                    if (PrayerLocationHelper.hasLocationPermission(context)) {
                        refreshLocation()
                    } else {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION
                            )
                        )
                    }
                },
                modifier = Modifier.testTag("prayer_section_refresh_location")
            ) {
                if (isLocating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = if (isFr) "Actualiser la position" else "Refresh location",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            IconButton(
                onClick = { showAdhanSettingsDialog = true },
                modifier = Modifier.testTag("prayer_section_adhan_settings")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (isFr) "Réglages Adhan" else "Adhan Settings",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }

        if (nextEntry != null) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Row(
                    modifier = Modifier
                        .padding(16.dp)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.NotificationsActive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFr) {
                                "Prochaine prière : ${nextEntry.labelFr} (${nextEntry.formattedTime})"
                            } else {
                                "Next prayer: ${nextEntry.labelEn} (${nextEntry.formattedTime})"
                            },
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = if (isFr) {
                                "Dans $remainingText · Calcul astronomique hors-ligne"
                            } else {
                                "In $remainingText · Offline astronomical calculation"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                    }

                    IconButton(onClick = { showAdhanSettingsDialog = true }) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = if (isFr) "Paramètres" else "Settings",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = if (isFr) schedule.hijriDateFr else schedule.hijriDateEn,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
                Text(
                    text = if (isFr) schedule.gregorianDateFr else schedule.gregorianDateEn,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    modifier = Modifier.padding(bottom = 10.dp)
                )
                HorizontalDivider(modifier = Modifier.padding(bottom = 10.dp))

                schedule.entries.forEach { entry ->
                    PrayerRow(
                        name = if (isFr) entry.labelFr else entry.labelEn,
                        time = entry.formattedTime,
                        isNext = schedule.nextPrayerKey == entry.key
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("prayer_section_qibla_summary"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Explore,
                            contentDescription = if (isFr) "Direction de la Qibla" else "Qibla direction",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFr) "Direction Qibla (Adhan)" else "Qibla Direction (Adhan)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    val distanceKm = schedule.distanceToKaabaKm.toInt()
                    Text(
                        text = "${schedule.qiblaBearing.toInt()}° · $distanceKm km",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                if (locationSource == PrayerLocationSource.DEFAULT && !PrayerLocationHelper.hasLocationPermission(context)) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isFr) {
                            "Position par défaut utilisée. Touchez l'icône d'actualisation pour utiliser le GPS."
                        } else {
                            "Using default location. Tap refresh to enable GPS."
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }

    if (showAdhanSettingsDialog) {
        AdhanSettingsDialog(
            onDismiss = {
                showAdhanSettingsDialog = false
                methodId = sessionManager.getPrayerCalculationMethod()
                madhab = sessionManager.getPrayerMadhab()
                highLatitudeRule = sessionManager.getPrayerHighLatitudeRule()
                nowMillis = System.currentTimeMillis()
                val updated = PrayerTimesCalculator.calculateSchedule(
                    latitude = latitude,
                    longitude = longitude,
                    methodId = methodId,
                    madhab = madhab,
                    highLatitudeRule = highLatitudeRule,
                    nowMillis = nowMillis
                )
                val timings = updated.toTimings()
                if (sessionManager.getPrayerNotifications()) {
                    PrayerNotificationScheduler.schedulePrayerNotifications(context, timings)
                } else {
                    PrayerNotificationScheduler.cancelAllPrayerNotifications(context)
                }
            },
            language = language
        )
    }
}

@Composable
fun PrayerRow(name: String, time: String, isNext: Boolean = false) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.NotificationsActive,
                contentDescription = null,
                tint = if (isNext) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                },
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = name,
                fontWeight = if (isNext) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isNext) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
            )
        }
        Text(
            text = time,
            color = if (isNext) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (isNext) FontWeight.Bold else FontWeight.Normal
        )
    }
}
