package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.CommunityMapRepository
import com.example.data.CommunityPlace
import com.example.data.CommunityPlaceType
import com.example.data.PlacesFetchState
import com.example.network.ApiClient
import com.example.ui.components.CommunityPlaceDetailCard
import com.example.ui.components.MapMarkerHelper
import com.example.ui.components.NearbyPlacesListView
import com.example.ui.locales.Translations
import com.example.ui.viewmodels.EventViewModel
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import org.osmdroid.config.Configuration
import org.osmdroid.events.MapListener
import org.osmdroid.events.ScrollEvent
import org.osmdroid.events.ZoomEvent
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import java.io.File

enum class MapFilterCategory { ALL, MOSQUES, HALAL, EVENTS }

private val SEARCH_RADIUS_OPTIONS_METERS = listOf(2_000.0, 5_000.0, 10_000.0, 25_000.0)

@SuppressLint("MissingPermission")
@Composable
fun CommunityMapScreen(
    viewModel: EventViewModel,
    modifier: Modifier = Modifier,
    initialSelectedEventId: Int? = null,
    initialShowListView: Boolean = true,
    onNavigateToDetail: (Int) -> Unit = {},
    onNavigateBack: (() -> Unit)? = null
) {
    if (onNavigateBack != null) {
        BackHandler(onBack = onNavigateBack)
    }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val language by viewModel.language.collectAsState()
    val events by viewModel.allEvents.collectAsState()
    val isOnline by viewModel.isOnline.collectAsState()
    val cachedPlacesFromDb by viewModel.cachedCommunityPlaces.collectAsState()
    val liveGooglePlaces by viewModel.liveGooglePlaces.collectAsState()
    val placesFetchState by viewModel.placesFetchState.collectAsState()
    val searchRadiusMeters by viewModel.mapSearchRadiusMeters.collectAsState()

    val sessionManager = remember { ApiClient.getSessionManager() }
    val (savedLat, savedLng, _) = remember { sessionManager.getLastSolarLocation() }
    val initialLat = if (savedLat != 0.0) savedLat else CommunityMapRepository.DEFAULT_LAT
    val initialLng = if (savedLng != 0.0) savedLng else CommunityMapRepository.DEFAULT_LNG

    var userLat by remember { mutableDoubleStateOf(initialLat) }
    var userLng by remember { mutableDoubleStateOf(initialLng) }
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    var locationPermissionDenied by remember { mutableStateOf(false) }

    var queryCenterLat by remember { mutableDoubleStateOf(initialLat) }
    var queryCenterLng by remember { mutableDoubleStateOf(initialLng) }
    var currentMapCenterLat by remember { mutableDoubleStateOf(initialLat) }
    var currentMapCenterLng by remember { mutableDoubleStateOf(initialLng) }
    var showSearchThisArea by remember { mutableStateOf(false) }

    var selectedFilter by remember { mutableStateOf(MapFilterCategory.ALL) }
    var verifiedOnly by remember { mutableStateOf(false) }
    var openNowOnly by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPlace by remember { mutableStateOf<CommunityPlace?>(null) }
    var showListView by remember { mutableStateOf(initialShowListView) }
    var mapViewInstance by remember { mutableStateOf<MapView?>(null) }
    var pendingMapTarget by remember { mutableStateOf<GeoPoint?>(null) }
    var hasCenteredOnLiveGps by remember { mutableStateOf(false) }

    val fusedLocationClient = remember(context) {
        LocationServices.getFusedLocationProviderClient(context)
    }

    val fetchDeviceLocation: (Boolean) -> Unit = { recenterMap ->
        val tokenSource = CancellationTokenSource()
        fusedLocationClient.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, tokenSource.token)
            .addOnSuccessListener { location ->
                if (location != null) {
                    userLat = location.latitude
                    userLng = location.longitude
                    if (recenterMap || !hasCenteredOnLiveGps) {
                        hasCenteredOnLiveGps = true
                        queryCenterLat = location.latitude
                        queryCenterLng = location.longitude
                        mapViewInstance?.controller?.animateTo(GeoPoint(location.latitude, location.longitude))
                        showSearchThisArea = false
                        viewModel.fetchNearbyPlacesFromGoogle(location.latitude, location.longitude, searchRadiusMeters)
                    }
                } else {
                    fusedLocationClient.lastLocation.addOnSuccessListener { lastLoc ->
                        if (lastLoc != null) {
                            userLat = lastLoc.latitude
                            userLng = lastLoc.longitude
                            if (recenterMap || !hasCenteredOnLiveGps) {
                                hasCenteredOnLiveGps = true
                                queryCenterLat = lastLoc.latitude
                                queryCenterLng = lastLoc.longitude
                                mapViewInstance?.controller?.animateTo(GeoPoint(lastLoc.latitude, lastLoc.longitude))
                                showSearchThisArea = false
                                viewModel.fetchNearbyPlacesFromGoogle(lastLoc.latitude, lastLoc.longitude, searchRadiusMeters)
                            }
                        }
                    }
                }
            }
            .addOnFailureListener {
                // Keep default/saved center cleanly when location lookup fails.
            }
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        hasLocationPermission = granted
        locationPermissionDenied = !granted
        if (granted) {
            fetchDeviceLocation(true)
        } else {
            viewModel.fetchNearbyPlacesFromGoogle(userLat, userLng, searchRadiusMeters)
        }
    }

    // Initial permission check & real Google Places fetch.
    LaunchedEffect(Unit) {
        if (hasLocationPermission) {
            fetchDeviceLocation(false)
        } else {
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
        viewModel.fetchNearbyPlacesFromGoogle(userLat, userLng, searchRadiusMeters)
    }

    val repository = remember { CommunityMapRepository() }
    val allPlaces = remember(liveGooglePlaces, cachedPlacesFromDb, userLat, userLng, events) {
        val base = if (cachedPlacesFromDb.isNotEmpty()) {
            cachedPlacesFromDb
        } else {
            repository.getPlaces(userLat, userLng, events)
        }
        // Prefer fresh Google Places results first, keep community events & offline cache.
        (liveGooglePlaces + base).distinctBy { it.id }
    }

    val filteredPlaces = remember(allPlaces, selectedFilter, verifiedOnly, openNowOnly, searchQuery) {
        val q = searchQuery.trim().lowercase()
        allPlaces.filter { place ->
            val matchesCategory = when (selectedFilter) {
                MapFilterCategory.ALL -> true
                MapFilterCategory.MOSQUES -> place.type == CommunityPlaceType.MOSQUE
                MapFilterCategory.HALAL -> place.type == CommunityPlaceType.HALAL_RESTAURANT || place.type == CommunityPlaceType.HALAL_MARKET
                MapFilterCategory.EVENTS -> place.type == CommunityPlaceType.COMMUNITY_EVENT
            }
            val matchesVerified = !verifiedOnly || place.isCertified
            val matchesOpenNow = !openNowOnly || place.services.any { tag ->
                tag.equals("Ouvert", ignoreCase = true) ||
                    tag.equals("Open", ignoreCase = true) ||
                    tag == "مفتوح"
            } || (place.openingHours?.let { hours ->
                hours.startsWith("Ouvert", ignoreCase = true) ||
                    hours.startsWith("Open now", ignoreCase = true) ||
                    hours.startsWith("مفتوح")
            } == true)
            val matchesQuery = q.isEmpty() ||
                place.name.lowercase().contains(q) ||
                place.address.lowercase().contains(q) ||
                place.description.lowercase().contains(q) ||
                place.services.any { it.lowercase().contains(q) }
            matchesCategory && matchesVerified && matchesOpenNow && matchesQuery
        }
    }

    LaunchedEffect(initialSelectedEventId, allPlaces) {
        if (initialSelectedEventId != null) {
            val target = allPlaces.find { it.eventId == initialSelectedEventId }
            if (target != null) {
                selectedPlace = target
                selectedFilter = MapFilterCategory.EVENTS
                showListView = false
                mapViewInstance?.controller?.animateTo(GeoPoint(target.latitude, target.longitude))
                mapViewInstance?.controller?.setZoom(16.0)
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapViewInstance?.onResume()
                Lifecycle.Event.ON_PAUSE -> mapViewInstance?.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mapViewInstance?.onDetach()
        }
    }

    val primaryColorInt = MaterialTheme.colorScheme.primary.toArgb()
    val radiusFillColorInt = AndroidColor.argb(
        26,
        AndroidColor.red(primaryColorInt),
        AndroidColor.green(primaryColorInt),
        AndroidColor.blue(primaryColorInt)
    )
    val radiusStrokeColorInt = AndroidColor.argb(
        140,
        AndroidColor.red(primaryColorInt),
        AndroidColor.green(primaryColorInt),
        AndroidColor.blue(primaryColorInt)
    )

    Box(modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (!showListView) {
            AndroidView(
                factory = { ctx ->
                    Configuration.getInstance().userAgentValue = ctx.packageName
                    Configuration.getInstance().osmdroidBasePath = ctx.cacheDir
                    Configuration.getInstance().osmdroidTileCache = File(ctx.cacheDir, "osmdroid_tiles")
                    MapView(ctx).apply {
                        setTileSource(TileSourceFactory.MAPNIK)
                        setMultiTouchControls(true)
                        zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
                        controller.setZoom(if (pendingMapTarget != null) 16.0 else 13.5)
                        controller.setCenter(pendingMapTarget ?: GeoPoint(initialLat, initialLng))
                        pendingMapTarget = null
                        addMapListener(object : MapListener {
                            override fun onScroll(event: ScrollEvent?): Boolean {
                                val center = mapCenter
                                currentMapCenterLat = center.latitude
                                currentMapCenterLng = center.longitude
                                val movedMeters = CommunityMapRepository.calculateDistanceMeters(
                                    queryCenterLat, queryCenterLng, center.latitude, center.longitude
                                )
                                val threshold = (searchRadiusMeters * 0.25).coerceAtLeast(400.0)
                                if (movedMeters > threshold && !showSearchThisArea) {
                                    showSearchThisArea = true
                                }
                                return false
                            }

                            override fun onZoom(event: ZoomEvent?): Boolean = false
                        })
                        mapViewInstance = this
                    }
                },
                update = { mapView ->
                    mapViewInstance = mapView
                    mapView.overlays.clear()

                    // Search radius circle around the active query center.
                    val circlePolygon = Polygon(mapView).apply {
                        points = Polygon.pointsAsCircle(
                            GeoPoint(queryCenterLat, queryCenterLng),
                            searchRadiusMeters
                        )
                        fillPaint.color = radiusFillColorInt
                        outlinePaint.color = radiusStrokeColorInt
                        outlinePaint.strokeWidth = 3f
                        setOnClickListener { _, _, _ -> false }
                    }
                    mapView.overlays.add(circlePolygon)

                    // User location marker.
                    val userMarker = Marker(mapView).apply {
                        position = GeoPoint(userLat, userLng)
                        icon = MapMarkerHelper.createUserLocationDrawable(context)
                        setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                        title = Translations.get(language, "map_my_location")
                    }
                    mapView.overlays.add(userMarker)

                    // Filtered mosque, halal, and event markers.
                    filteredPlaces.forEach { place ->
                        val isSelected = selectedPlace?.id == place.id
                        val marker = Marker(mapView).apply {
                            position = GeoPoint(place.latitude, place.longitude)
                            icon = MapMarkerHelper.createMarkerDrawable(context, place.type, isSelected)
                            setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                            title = place.name
                            snippet = place.address
                            setOnMarkerClickListener { _, _ ->
                                selectedPlace = place
                                mapView.controller.animateTo(GeoPoint(place.latitude, place.longitude))
                                true
                            }
                        }
                        mapView.overlays.add(marker)
                    }

                    mapView.invalidate()
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("osmdroid_community_map")
            )
        } else {
            // In directory list mode, render list below the controls column via padding managed in outer layout below.
            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        }

        // Top Controls (and List body in List mode so banners never overlap cards)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (showListView) Modifier.fillMaxHeight() else Modifier)
                .align(Alignment.TopCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 6.dp,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .padding(start = if (onNavigateBack != null) 4.dp else 14.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onNavigateBack != null) {
                            IconButton(
                                onClick = onNavigateBack,
                                modifier = Modifier.testTag("map_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "Retour",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        } else {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                keyboardController?.hide()
                                queryCenterLat = currentMapCenterLat
                                queryCenterLng = currentMapCenterLng
                                showSearchThisArea = false
                                viewModel.searchPlacesOnGoogle(
                                    query = searchQuery,
                                    latitude = currentMapCenterLat,
                                    longitude = currentMapCenterLng,
                                    radiusMeters = searchRadiusMeters
                                )
                            }
                        ),
                        decorationBox = { innerTextField ->
                            if (searchQuery.isEmpty()) {
                                Text(
                                    text = Translations.get(language, "map_search_placeholder"),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            innerTextField()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("map_search_input")
                    )
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = {
                                searchQuery = ""
                                viewModel.fetchNearbyPlacesFromGoogle(
                                    queryCenterLat, queryCenterLng, searchRadiusMeters, force = true
                                )
                            },
                            modifier = Modifier.testTag("map_search_clear_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    IconButton(
                        onClick = { showListView = !showListView },
                        modifier = Modifier.testTag("map_list_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (showListView) Icons.Default.Map else Icons.AutoMirrored.Filled.List,
                            contentDescription = Translations.get(
                                language,
                                if (showListView) "map_map_view" else "map_list_view"
                            ),
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            // Category filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val mosqueCount = allPlaces.count { it.type == CommunityPlaceType.MOSQUE }
                val halalCount = allPlaces.count {
                    it.type == CommunityPlaceType.HALAL_RESTAURANT || it.type == CommunityPlaceType.HALAL_MARKET
                }
                val eventCount = allPlaces.count { it.type == CommunityPlaceType.COMMUNITY_EVENT }

                MapCategoryChip(
                    label = Translations.get(language, "map_filter_all"),
                    count = allPlaces.size,
                    iconEmoji = "🌐",
                    isSelected = selectedFilter == MapFilterCategory.ALL,
                    testTag = "map_chip_all",
                    onClick = { selectedFilter = MapFilterCategory.ALL }
                )
                MapCategoryChip(
                    label = Translations.get(language, "map_filter_mosques"),
                    count = mosqueCount,
                    iconEmoji = "🕌",
                    isSelected = selectedFilter == MapFilterCategory.MOSQUES,
                    testTag = "map_chip_mosques",
                    onClick = { selectedFilter = MapFilterCategory.MOSQUES }
                )
                MapCategoryChip(
                    label = Translations.get(language, "map_filter_halal"),
                    count = halalCount,
                    iconEmoji = "🍽️",
                    isSelected = selectedFilter == MapFilterCategory.HALAL,
                    testTag = "map_chip_halal",
                    onClick = { selectedFilter = MapFilterCategory.HALAL }
                )
                MapCategoryChip(
                    label = Translations.get(language, "map_filter_events"),
                    count = eventCount,
                    iconEmoji = "📅",
                    isSelected = selectedFilter == MapFilterCategory.EVENTS,
                    testTag = "map_chip_events",
                    onClick = { selectedFilter = MapFilterCategory.EVENTS }
                )
            }

            // Radius chips + Verified / Open-now filter chips + live source badge
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = verifiedOnly,
                    onClick = { verifiedOnly = !verifiedOnly },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = Translations.get(language, "map_filter_verified"),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (verifiedOnly) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("map_filter_verified_chip")
                )

                FilterChip(
                    selected = openNowOnly,
                    onClick = { openNowOnly = !openNowOnly },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    },
                    label = {
                        Text(
                            text = Translations.get(language, "map_filter_open_now"),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (openNowOnly) FontWeight.Bold else FontWeight.Medium
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("map_filter_open_chip")
                )

                SEARCH_RADIUS_OPTIONS_METERS.forEach { radius ->
                    val km = (radius / 1000.0).toInt()
                    val selected = searchRadiusMeters == radius
                    FilterChip(
                        selected = selected,
                        onClick = {
                            viewModel.updateMapSearchRadius(radius)
                            showSearchThisArea = false
                            viewModel.fetchNearbyPlacesFromGoogle(
                                queryCenterLat, queryCenterLng, radius, force = true
                            )
                        },
                        label = {
                            Text(
                                text = "$km km",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("map_radius_${km}km")
                    )
                }

                if (placesFetchState is PlacesFetchState.Success) {
                    val success = placesFetchState as PlacesFetchState.Success
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
                    ) {
                        Text(
                            text = "${Translations.get(language, "map_live_places_badge")} • ${success.count}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            // Status banners (loading / missing API key / error / offline / permission denied)
            when (val state = placesFetchState) {
                PlacesFetchState.Loading -> {
                    MapStatusBanner(
                        icon = { CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp) },
                        message = Translations.get(language, "map_loading_places"),
                        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                }
                PlacesFetchState.MissingApiKey -> {
                    MapStatusBanner(
                        icon = { Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        message = Translations.get(language, "map_missing_api_key"),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.95f),
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                is PlacesFetchState.Error -> {
                    MapStatusBanner(
                        icon = { Icon(Icons.Default.WifiOff, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        message = state.message,
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.95f),
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        actionLabel = Translations.get(language, "map_retry"),
                        onAction = {
                            viewModel.fetchNearbyPlacesFromGoogle(
                                queryCenterLat, queryCenterLng, searchRadiusMeters, force = true
                            )
                        }
                    )
                }
                else -> Unit
            }

            if (!isOnline && placesFetchState !is PlacesFetchState.Error) {
                MapStatusBanner(
                    icon = { Icon(Icons.Default.WifiOff, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    message = Translations.get(language, "map_offline_mode"),
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.95f),
                    contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                )
            } else if (locationPermissionDenied) {
                MapStatusBanner(
                    icon = { Icon(Icons.Default.LocationOff, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    message = Translations.get(language, "map_location_denied"),
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    actionLabel = Translations.get(language, "map_enable_location"),
                    onAction = {
                        locationPermissionLauncher.launch(
                            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                        )
                    }
                )
            }

            if (!showListView && showSearchThisArea) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ElevatedButton(
                        onClick = {
                            queryCenterLat = currentMapCenterLat
                            queryCenterLng = currentMapCenterLng
                            showSearchThisArea = false
                            viewModel.fetchNearbyPlacesFromGoogle(
                                currentMapCenterLat, currentMapCenterLng, searchRadiusMeters, force = true
                            )
                        },
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("map_search_this_area_button")
                    ) {
                        Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = Translations.get(language, "map_search_this_area"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            } // end top controls padding column

            if (showListView) {
                NearbyPlacesListView(
                    places = filteredPlaces,
                    userLat = userLat,
                    userLng = userLng,
                    language = language,
                    emptyMessage = if (verifiedOnly) Translations.get(language, "map_no_verified_results") else null,
                    onPlaceSelected = { place -> selectedPlace = place },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Right-side Floating Action Controls (all >= 48.dp touch target)
        if (!showListView) {
            Column(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SmallFloatingActionButton(
                    onClick = {
                        if (hasLocationPermission) {
                            fetchDeviceLocation(true)
                        } else {
                            locationPermissionLauncher.launch(
                                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                            )
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("map_my_location_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.MyLocation,
                        contentDescription = Translations.get(language, "map_my_location")
                    )
                }

                SmallFloatingActionButton(
                    onClick = {
                        val mosques = allPlaces.filter { it.type == CommunityPlaceType.MOSQUE }
                        val nearest = mosques.minByOrNull {
                            CommunityMapRepository.calculateDistanceMeters(userLat, userLng, it.latitude, it.longitude)
                        }
                        if (nearest != null) {
                            selectedPlace = nearest
                            selectedFilter = MapFilterCategory.MOSQUES
                            mapViewInstance?.controller?.animateTo(GeoPoint(nearest.latitude, nearest.longitude))
                            mapViewInstance?.controller?.setZoom(16.0)
                        }
                    },
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("map_nearest_mosque_button")
                ) {
                    Text("🕌", fontSize = 18.sp)
                }

                SmallFloatingActionButton(
                    onClick = {
                        viewModel.refreshMapPlacesCache(queryCenterLat, queryCenterLng)
                        Toast.makeText(
                            context,
                            Translations.get(language, "map_cache_synced"),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("map_sync_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Sync,
                        contentDescription = Translations.get(language, "map_sync_cache_btn")
                    )
                }

                SmallFloatingActionButton(
                    onClick = { mapViewInstance?.controller?.zoomIn() },
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("map_zoom_in_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Zoom In")
                }

                SmallFloatingActionButton(
                    onClick = { mapViewInstance?.controller?.zoomOut() },
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("map_zoom_out_button")
                ) {
                    Icon(Icons.Default.Remove, contentDescription = "Zoom Out")
                }
            }
        }

        // OpenStreetMap attribution pill
        if (!showListView && selectedPlace == null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp),
                shape = RoundedCornerShape(8.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)
            ) {
                Text(
                    text = "© OpenStreetMap contributors",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        // Selected Place Detail Bottom Card (available in both Directory List and Map modes)
        AnimatedVisibility(
            visible = selectedPlace != null,
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 16.dp)
        ) {
            selectedPlace?.let { place ->
                val distanceText = CommunityMapRepository.formatDistance(
                    CommunityMapRepository.calculateDistanceMeters(
                        userLat, userLng, place.latitude, place.longitude
                    )
                )
                CommunityPlaceDetailCard(
                    place = place,
                    distanceText = distanceText,
                    language = language,
                    onDismiss = { selectedPlace = null },
                    onNavigateToDetail = onNavigateToDetail,
                    onViewOnMap = if (showListView) {
                        {
                            val target = GeoPoint(place.latitude, place.longitude)
                            pendingMapTarget = target
                            showListView = false
                            mapViewInstance?.controller?.animateTo(target)
                            mapViewInstance?.controller?.setZoom(16.0)
                        }
                    } else null
                )
            }
        }
    }
}

@Composable
private fun MapCategoryChip(
    label: String,
    count: Int,
    iconEmoji: String,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        tonalElevation = if (isSelected) 4.dp else 2.dp,
        shadowElevation = 4.dp,
        border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(iconEmoji, fontSize = 14.sp)
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f)
                        else MaterialTheme.colorScheme.primaryContainer
                    )
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun MapStatusBanner(
    icon: @Composable () -> Unit,
    message: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
        shadowElevation = 4.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                icon()
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                modifier = Modifier.weight(1f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = onAction,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = actionLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = contentColor
                    )
                }
            }
        }
    }
}
