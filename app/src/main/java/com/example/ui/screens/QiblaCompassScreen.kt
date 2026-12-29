package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.network.ApiClient
import com.example.notifications.PrayerNotificationScheduler
import com.example.ui.components.AdhanSettingsDialog
import com.example.ui.components.NextPrayerHeroCard
import com.example.ui.components.PrayerCalculationSettingsDialog
import com.example.ui.components.PrayerCityPickerDialog
import com.example.ui.components.PrayerScheduleCard
import com.example.ui.components.QiblaCompassPanel
import com.example.ui.viewmodels.EventViewModel
import com.example.utils.HapticHelper
import com.example.utils.PrayerLocationHelper
import com.example.utils.PrayerLocationSource
import com.example.utils.PrayerTimesCalculator
import com.example.utils.QiblaCompassManager
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QiblaCompassScreen(
    viewModel: EventViewModel,
    onNavigateBack: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val sessionManager = remember { ApiClient.getSessionManager() }

    val language by viewModel.language.collectAsState()
    val isFr = language == "fr"
    val prayerCalculationMethod by viewModel.prayerCalculationMethod.collectAsState()
    val masterNotificationsEnabled by viewModel.prayerNotifications.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Prayer Times, 1 = Qibla Compass
    var madhab by remember { mutableStateOf(sessionManager.getPrayerMadhab()) }
    var highLatRule by remember { mutableStateOf(sessionManager.getPrayerHighLatitudeRule()) }

    val initialLocation = remember { sessionManager.getLastSolarLocation() }
    var latitude by remember { mutableDoubleStateOf(initialLocation.first) }
    var longitude by remember { mutableDoubleStateOf(initialLocation.second) }
    var locationLabel by remember { mutableStateOf(initialLocation.third ?: "Paris, France") }
    var locationSource by remember { mutableStateOf(PrayerLocationSource.DEFAULT) }
    var isLocating by remember { mutableStateOf(false) }

    var showCityPicker by remember { mutableStateOf(false) }
    var showCalculationDialog by remember { mutableStateOf(false) }
    var showAdhanSettingsDialog by remember { mutableStateOf(false) }

    val alertStates = remember {
        mutableStateMapOf(
            "FAJR" to sessionManager.isPrayerAlertEnabled("FAJR"),
            "DHUHR" to sessionManager.isPrayerAlertEnabled("DHUHR"),
            "ASR" to sessionManager.isPrayerAlertEnabled("ASR"),
            "MAGHRIB" to sessionManager.isPrayerAlertEnabled("MAGHRIB"),
            "ISHA" to sessionManager.isPrayerAlertEnabled("ISHA")
        )
    }

    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            nowMillis = System.currentTimeMillis()
        }
    }

    val compassManager = remember(context) { QiblaCompassManager(context) }
    val azimuth by compassManager.azimuth.collectAsState()
    val sensorAccuracy by compassManager.accuracy.collectAsState()
    val isSensorAvailable by compassManager.isSensorAvailable.collectAsState()
    val declinationDegrees by compassManager.declinationDegrees.collectAsState()

    val fusedLocationClient = remember(context) {
        LocationServices.getFusedLocationProviderClient(context)
    }

    val schedule = remember(
        latitude,
        longitude,
        prayerCalculationMethod,
        madhab,
        highLatRule,
        nowMillis / 60_000L
    ) {
        PrayerTimesCalculator.calculateSchedule(
            latitude = latitude,
            longitude = longitude,
            methodId = prayerCalculationMethod,
            madhab = madhab,
            highLatitudeRule = highLatRule,
            nowMillis = nowMillis
        )
    }

    // Keep True-North geomagnetic declination and solar-adaptive theme synced with active location
    LaunchedEffect(latitude, longitude, locationLabel) {
        compassManager.updateLocation(latitude, longitude)
    }

    LaunchedEffect(schedule.entries, masterNotificationsEnabled) {
        val timings = schedule.toTimings()
        viewModel.refreshSolarState(timings)
        if (masterNotificationsEnabled) {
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
                viewModel.updateSolarLocation(resolved.latitude, resolved.longitude, resolved.label)
            }
            nowMillis = System.currentTimeMillis()
            isLocating = false
        }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        val granted = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            refreshLocation()
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Scheduling proceeds gracefully with user preference respected
    }

    LaunchedEffect(Unit) {
        compassManager.startListening()
        if (PrayerLocationHelper.hasLocationPermission(context)) {
            refreshLocation()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                )
            )
        }
    }

    DisposableEffect(compassManager) {
        onDispose {
            compassManager.stopListening()
        }
    }

    var previousAlignedState by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = if (isFr) "Prières & Boussole Qibla" else "Prayer Times & Qibla",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (isFr) {
                                "Calcul astronomique • Nord vrai"
                            } else {
                                "Astronomical calculation • True North"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("qibla_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isFr) "Retour" else "Back"
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { showCalculationDialog = true },
                        modifier = Modifier.testTag("prayer_calculation_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = if (isFr) "Méthode de calcul" else "Calculation method"
                        )
                    }
                    IconButton(
                        onClick = { showAdhanSettingsDialog = true },
                        modifier = Modifier.testTag("prayer_adhan_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                            contentDescription = if (isFr) "Réglages Adhan" else "Adhan settings"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
        ) {
            TabRow(
                selectedTabIndex = selectedTab,
                modifier = Modifier.fillMaxWidth()
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(if (isFr) "Horaires" else "Prayer Times") },
                    icon = { Icon(Icons.Default.Schedule, contentDescription = null) },
                    modifier = Modifier.testTag("tab_prayer_times")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(if (isFr) "Boussole Qibla" else "Qibla Compass") },
                    icon = { Icon(Icons.Default.Explore, contentDescription = null) },
                    modifier = Modifier.testTag("tab_qibla_compass")
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 600.dp)
                    .align(Alignment.CenterHorizontally),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (selectedTab == 0) {
                    NextPrayerHeroCard(
                        schedule = schedule,
                        nowMillis = nowMillis,
                        locationLabel = locationLabel,
                        locationSource = locationSource,
                        isLocating = isLocating,
                        isFr = isFr,
                        onOpenCityPicker = { showCityPicker = true },
                        onRefreshLocation = {
                            if (PrayerLocationHelper.hasLocationPermission(context)) {
                                refreshLocation()
                            } else {
                                locationPermissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            }
                        }
                    )

                    PrayerScheduleCard(
                        entries = schedule.entries,
                        currentPrayerKey = schedule.currentPrayerKey,
                        nextPrayerKey = schedule.nextPrayerKey,
                        masterNotificationsEnabled = masterNotificationsEnabled,
                        alertStates = alertStates,
                        isFr = isFr,
                        onTogglePrayerAlert = { key, enabled ->
                            alertStates[key] = enabled
                            sessionManager.savePrayerAlertEnabled(key, enabled)
                            if (enabled && !masterNotificationsEnabled) {
                                viewModel.updatePrayerNotifications(true)
                            }
                            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                            PrayerNotificationScheduler.schedulePrayerNotifications(context, schedule.toTimings())
                            HapticHelper.performClick(context, haptic)
                        }
                    )

                    OutlinedButton(
                        onClick = { selectedTab = 1 },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("open_qibla_tab_button")
                    ) {
                        Icon(Icons.Default.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFr) {
                                "Ouvrir la boussole Qibla (${schedule.qiblaBearing.toInt()}°)"
                            } else {
                                "Open Qibla compass (${schedule.qiblaBearing.toInt()}°)"
                            }
                        )
                    }
                } else {
                    QiblaCompassPanel(
                        azimuth = azimuth,
                        qiblaBearing = schedule.qiblaBearing,
                        distanceKm = schedule.distanceToKaabaKm,
                        declinationDegrees = declinationDegrees,
                        sensorAccuracy = sensorAccuracy,
                        isSensorAvailable = isSensorAvailable,
                        locationLabel = locationLabel,
                        locationSource = locationSource,
                        isFr = isFr,
                        onAlignedChanged = { isAligned ->
                            if (isAligned && !previousAlignedState) {
                                HapticHelper.performSuccess(context, haptic)
                            }
                            previousAlignedState = isAligned
                        }
                    )

                    OutlinedButton(
                        onClick = { showCityPicker = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("qibla_change_city_button")
                    ) {
                        Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (isFr) "Changer de ville ou actualiser le GPS" else "Change city or refresh GPS")
                    }
                }
            }
        }
    }

    if (showCityPicker) {
        PrayerCityPickerDialog(
            isFr = isFr,
            selectedCityLabel = locationLabel,
            onUseGps = {
                if (PrayerLocationHelper.hasLocationPermission(context)) {
                    refreshLocation()
                } else {
                    locationPermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            },
            onSelectCity = { city ->
                latitude = city.latitude
                longitude = city.longitude
                locationLabel = "${city.name}, ${city.country}"
                locationSource = PrayerLocationSource.MANUAL
                viewModel.updateSolarLocation(city.latitude, city.longitude, locationLabel)
                viewModel.updatePrayerCalculationMethod(city.defaultMethodId)
                nowMillis = System.currentTimeMillis()
            },
            onDismiss = { showCityPicker = false }
        )
    }

    if (showCalculationDialog) {
        PrayerCalculationSettingsDialog(
            selectedMethodId = prayerCalculationMethod,
            selectedMadhab = madhab,
            selectedHighLatRule = highLatRule,
            isFr = isFr,
            onSelectMethod = { viewModel.updatePrayerCalculationMethod(it) },
            onSelectMadhab = {
                madhab = it
                sessionManager.savePrayerMadhab(it)
            },
            onSelectHighLatRule = {
                highLatRule = it
                sessionManager.savePrayerHighLatitudeRule(it)
            },
            onDismiss = { showCalculationDialog = false }
        )
    }

    if (showAdhanSettingsDialog) {
        AdhanSettingsDialog(
            onDismiss = {
                showAdhanSettingsDialog = false
                viewModel.updatePrayerNotifications(sessionManager.getPrayerNotifications())
                if (sessionManager.getPrayerNotifications()) {
                    PrayerNotificationScheduler.schedulePrayerNotifications(context, schedule.toTimings())
                } else {
                    PrayerNotificationScheduler.cancelAllPrayerNotifications(context)
                }
            },
            language = language
        )
    }
}
