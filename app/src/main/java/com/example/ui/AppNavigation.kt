package com.example.ui

import android.app.Application
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.screens.CreateEventScreen
import com.example.ui.screens.DocumentScannerScreen
import com.example.ui.screens.ProfileScreen
import com.example.ui.screens.EventDetailScreen
import com.example.ui.screens.EventsScreen
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SplashScreen
import com.example.ui.screens.AdminDashboardScreen
import com.example.ui.screens.AuthScreen
import com.example.ui.viewmodels.EventViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.compose.material.icons.filled.AdminPanelSettings

import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.People
import com.example.ui.screens.ForumScreen
import com.example.ui.screens.QAScreen
import com.example.ui.locales.Translations

import androidx.compose.material.icons.filled.LocationOn
import com.example.ui.screens.CommunityMapScreen

sealed class Screen(val route: String, val title: String, val icon: ImageVector?) {
    object Splash : Screen("splash", "Splash", null)
    object Auth : Screen("auth", "Authentification", null)
    object Dashboard : Screen("dashboard", "Accueil", Icons.Default.Home)
    object Profile : Screen("profile", "Profil", Icons.Default.Badge)
    object Scanner : Screen("scanner", "Scanner", Icons.Default.QrCodeScanner)
    object Events : Screen("events", "Événements", Icons.Default.Event)
    object Map : Screen("map", "Carte", Icons.Default.LocationOn)
    object Forum : Screen("forum", "Communauté", Icons.Default.People)
    object QA : Screen("qa", "Questions", Icons.AutoMirrored.Filled.Chat)
    object Admin : Screen("admin", "Admin", Icons.Default.AdminPanelSettings)
    object Settings : Screen("settings", "Paramètres", Icons.Default.Settings)
    object Qibla : Screen("qibla", "Qibla", Icons.Default.Explore)
    object Tasbih : Screen("tasbih", "Tasbih", Icons.Default.TouchApp)
    object CreateEvent : Screen("create_event", "Créer un événement", null)
    object EditProfile : Screen("edit_profile", "Modifier le Profil", null)
    object DocumentScanner : Screen("document_scanner", "Scanner un document", null)
    object DigitalWallet : Screen("digital_wallet", "Portefeuille Chiffré", Icons.Default.EnhancedEncryption)
    object DigitalIdQr : Screen("digital_id_qr", "Carte QR Sécurisée", Icons.Default.QrCode2)
    object VerificationHistory : Screen("verification_history", "Historique des Vérifications", Icons.Default.History)
    object HalalVerifier : Screen("halal_verifier", "Vérification Halal", Icons.Default.Verified)
    object Analytics : Screen("analytics", "Analytique", Icons.Default.Analytics)
    object WaqfSubscription : Screen("waqf_subscription", "Abonnement Waqf", Icons.Default.VolunteerActivism)
    object EventDetail : Screen("event_detail/{eventId}", "Détails", null) {
        fun createRoute(eventId: Int) = "event_detail/$eventId"
    }
}

val baseBottomNavItems = listOf(
    Screen.Dashboard,
    Screen.Profile,
    Screen.Scanner,
    Screen.Events,
    Screen.Forum
)

val bottomNavItems = baseBottomNavItems

@Composable
fun IDMuslimApp(
    startRoute: String = "auth",
    pendingNotificationRoute: String? = null,
    onNotificationRouteConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    val context = LocalContext.current
    var isAdminOrModerator by remember { mutableStateOf(false) }
    var isStrictAdmin by remember { mutableStateOf(false) }
    DisposableEffect(context) {
        if (com.google.firebase.FirebaseApp.getApps(context).isEmpty()) {
            isAdminOrModerator = false
            isStrictAdmin = false
            return@DisposableEffect onDispose {}
        }
        val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
        val listener = com.google.firebase.auth.FirebaseAuth.AuthStateListener { firebaseAuth ->
            val user = firebaseAuth.currentUser
            if (user == null) {
                isAdminOrModerator = false
                isStrictAdmin = false
            } else {
                user.getIdToken(false)
                    .addOnSuccessListener { tokenResult ->
                        val claims = tokenResult.claims
                        val role = (claims["role"] as? String)?.uppercase().orEmpty()
                        val isAdminClaim = claims["admin"] == true
                        isStrictAdmin = isAdminClaim || role in setOf("ADMIN", "SUPER_ADMIN")
                        isAdminOrModerator = isStrictAdmin || role == "MODERATOR"
                    }
                    .addOnFailureListener {
                        isAdminOrModerator = false
                        isStrictAdmin = false
                    }
            }
        }
        auth.addAuthStateListener(listener)
        onDispose {
            auth.removeAuthStateListener(listener)
        }
    }

    val visibleBottomNavItems = remember(isAdminOrModerator) {
        if (isAdminOrModerator) baseBottomNavItems + Screen.Admin else baseBottomNavItems
    }

    val showBottomNav = currentDestination?.route in visibleBottomNavItems.map { it.route }
    val eventViewModel: EventViewModel = viewModel(
        factory = ViewModelProvider.AndroidViewModelFactory.getInstance(context.applicationContext as Application)
    )

    val language by eventViewModel.language.collectAsState()
    val darkThemePref by eventViewModel.darkTheme.collectAsState(initial = "dark")
    val isSolarAdaptive by eventViewModel.isSolarAdaptiveTheme.collectAsState()
    val solarState by eventViewModel.solarState.collectAsState()

    val useDarkTheme = if (isSolarAdaptive) {
        when (solarState.phase) {
            com.example.utils.SolarPhase.NIGHT -> true
            com.example.utils.SolarPhase.SUNSET_EVENING -> true
            com.example.utils.SolarPhase.DAWN -> false
            com.example.utils.SolarPhase.DAY -> false
        }
    } else {
        when (darkThemePref) {
            "dark" -> true
            "light" -> false
            else -> androidx.compose.foundation.isSystemInDarkTheme()
        }
    }

    val syncConflict by eventViewModel.syncConflict.collectAsState()
    val syncStatusMessage by eventViewModel.syncStatusMessage.collectAsState()

    syncStatusMessage?.let { msg ->
        androidx.compose.runtime.LaunchedEffect(msg) {
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
            eventViewModel.clearSyncStatusMessage()
        }
    }

    val currentRoute = currentDestination?.route
    androidx.compose.runtime.LaunchedEffect(pendingNotificationRoute, currentRoute) {
        val target = pendingNotificationRoute ?: return@LaunchedEffect
        val isLoggedIn = com.google.firebase.FirebaseApp.getApps(context).isNotEmpty() &&
            com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null
        if (currentRoute == null || currentRoute == Screen.Splash.route) return@LaunchedEffect
        if (!isLoggedIn || currentRoute == Screen.Auth.route) {
            onNotificationRouteConsumed()
            return@LaunchedEffect
        }
        if (target in com.example.notifications.PushNotificationManager.ALLOWED_DEEP_LINK_ROUTES) {
            navController.navigate(target) {
                launchSingleTop = true
            }
        }
        onNotificationRouteConsumed()
    }

    syncConflict?.let { conflict ->
        com.example.ui.components.SyncConflictDialog(
            conflict = conflict,
            onUseLocal = { eventViewModel.resolveConflictUseLocal(it) },
            onUseCloud = { eventViewModel.resolveConflictUseCloud(it) },
            onDismiss = { eventViewModel.dismissConflict() }
        )
    }

    val themeAnimationKey = if (isSolarAdaptive) "${solarState.phase.name}_$useDarkTheme" else "$useDarkTheme"

    val layoutDirection = if (language.equals("ar", ignoreCase = true)) {
        LayoutDirection.Rtl
    } else {
        LayoutDirection.Ltr
    }

    Crossfade(
        targetState = themeAnimationKey,
        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
        label = "theme_crossfade_root"
    ) { _ ->
        CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
            com.example.ui.theme.IDMuslimTheme(
                darkTheme = useDarkTheme,
                solarAdaptive = isSolarAdaptive,
                solarState = solarState
            ) {
            Scaffold(
                bottomBar = {
                    if (showBottomNav) {
                        androidx.compose.foundation.layout.Column {
                            androidx.compose.material3.HorizontalDivider(
                                thickness = 0.75.dp,
                                color = androidx.compose.material3.MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)
                            )
                            NavigationBar(
                                containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow,
                                contentColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                                tonalElevation = 0.dp
                            ) {
                                visibleBottomNavItems.forEach { screen ->
                                    NavigationBarItem(
                                        colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                            selectedIconColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                                            selectedTextColor = androidx.compose.material3.MaterialTheme.colorScheme.secondary,
                                            unselectedIconColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                            unselectedTextColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                                            indicatorColor = androidx.compose.material3.MaterialTheme.colorScheme.primaryContainer
                                        ),
                                        icon = { Icon(screen.icon!!, contentDescription = Translations.get(language, "nav_" + screen.route)) },
                                        label = { Text(Translations.get(language, "nav_" + screen.route), maxLines = 1) },
                                        selected = currentDestination?.hierarchy?.any { it.route == screen.route } == true,
                                        onClick = {
                                            navController.navigate(screen.route) {
                                                popUpTo(navController.graph.findStartDestination().id) {
                                                    saveState = true
                                                }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                NavHost(
                    navController = navController,
                    startDestination = Screen.Splash.route,
                    modifier = Modifier.padding(innerPadding),
                    enterTransition = { fadeIn(animationSpec = tween(300, easing = FastOutSlowInEasing)) },
                    exitTransition = { fadeOut(animationSpec = tween(300, easing = FastOutSlowInEasing)) },
                    popEnterTransition = { fadeIn(animationSpec = tween(300, easing = FastOutSlowInEasing)) },
                    popExitTransition = { fadeOut(animationSpec = tween(300, easing = FastOutSlowInEasing)) }
                ) {
                    composable(Screen.Splash.route) {
                        SplashScreen(onSplashFinished = {
                            val isUserLoggedIn = com.google.firebase.FirebaseApp.getApps(context).isNotEmpty() &&
                                com.google.firebase.auth.FirebaseAuth.getInstance().currentUser != null
                            if (isUserLoggedIn) {
                                val postSplashRoute = if (startRoute == Screen.Profile.route) Screen.Profile.route else Screen.Dashboard.route
                                navController.navigate(postSplashRoute) {
                                    popUpTo(Screen.Splash.route) { inclusive = true }
                                }
                            } else {
                                navController.navigate(Screen.Auth.route) {
                                    popUpTo(Screen.Splash.route) { inclusive = true }
                                }
                            }
                        })
                    }
                    composable(Screen.Auth.route) {
                        AuthScreen(language = language, onAuthSuccess = {
                            eventViewModel.onUserAuthenticated()
                            navController.navigate(Screen.Dashboard.route) {
                                popUpTo(Screen.Auth.route) { inclusive = true }
                            }
                        })
                    }
                    composable(Screen.Dashboard.route) {
                        com.example.ui.screens.DashboardScreen(
                            viewModel = eventViewModel,
                            isAdminOrModerator = isAdminOrModerator,
                            isDarkThemeActive = useDarkTheme,
                            onNavigateToProfile = {
                                navController.navigate(Screen.Profile.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onNavigateToDigitalIdQr = { navController.navigate(Screen.DigitalIdQr.route) },
                            onNavigateToScanner = {
                                navController.navigate(Screen.Scanner.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onNavigateToDigitalWallet = { navController.navigate(Screen.DigitalWallet.route) },
                            onNavigateToQibla = { navController.navigate(Screen.Qibla.route) },
                            onNavigateToTasbih = { navController.navigate(Screen.Tasbih.route) },
                            onNavigateToHalalVerifier = { navController.navigate(Screen.HalalVerifier.route) },
                            onNavigateToMap = { navController.navigate(Screen.Map.route) },
                            onNavigateToEvents = {
                                navController.navigate(Screen.Events.route) {
                                    popUpTo(navController.graph.findStartDestination().id) {
                                        saveState = true
                                    }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            },
                            onNavigateToVerificationHistory = { navController.navigate(Screen.VerificationHistory.route) },
                            onNavigateToSettings = { navController.navigate(Screen.Settings.route) },
                            onNavigateToAdmin = {
                                navController.navigate(Screen.Admin.route) {
                                    launchSingleTop = true
                                }
                            }
                        )
                    }
                    composable(Screen.Profile.route) {
                        ProfileScreen(
                            viewModel = eventViewModel,
                            onLogout = {
                                navController.navigate(Screen.Auth.route) {
                                    popUpTo(0) { inclusive = true }
                                }
                            },
                            onNavigateToSettings = {
                                navController.navigate(Screen.Settings.route)
                            },
                            onNavigateToEditProfile = {
                                navController.navigate(Screen.EditProfile.route)
                            },
                            onNavigateToDocumentScanner = {
                                navController.navigate(Screen.DocumentScanner.route)
                            },
                            onNavigateToQibla = {
                                navController.navigate(Screen.Qibla.route)
                            },
                            onNavigateToDigitalWallet = {
                                navController.navigate(Screen.DigitalWallet.route)
                            },
                            onNavigateToDigitalIdQr = {
                                navController.navigate(Screen.DigitalIdQr.route)
                            },
                            onNavigateToVerificationHistory = {
                                navController.navigate(Screen.VerificationHistory.route)
                            },
                            onNavigateToHalalVerifier = {
                                navController.navigate(Screen.HalalVerifier.route)
                            },
                            onNavigateToAnalytics = {
                                navController.navigate(Screen.Analytics.route)
                            },
                            onNavigateToMap = {
                                navController.navigate(Screen.Map.route)
                            },
                            onNavigateToWaqfSubscription = {
                                navController.navigate(Screen.WaqfSubscription.route)
                            },
                            onNavigateToTasbih = {
                                navController.navigate(Screen.Tasbih.route)
                            }
                        )
                    }
                    composable(Screen.WaqfSubscription.route) {
                        com.example.ui.screens.WaqfSubscriptionScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.DigitalIdQr.route) {
                        com.example.ui.screens.DigitalIdQrScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() },
                            onOpenCameraScanner = { navController.navigate(Screen.Scanner.route) }
                        )
                    }
                    composable(Screen.VerificationHistory.route) {
                        com.example.ui.screens.VerificationHistoryScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.HalalVerifier.route) {
                        com.example.ui.screens.HalalCertificateVerifierScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.Analytics.route) {
                        val activeUid = com.google.firebase.auth.FirebaseAuth.getInstance().currentUser?.uid.orEmpty()
                        com.example.ui.screens.AnalyticsDashboardScreen(
                            userId = activeUid,
                            isAdminEligible = isStrictAdmin,
                            language = language,
                            onNavigateBack = { navController.popBackStack() },
                            onNavigateToWaqfSubscription = {
                                navController.navigate(Screen.WaqfSubscription.route)
                            }
                        )
                    }
                    composable(Screen.DigitalWallet.route) {
                        com.example.ui.screens.DigitalWalletScreen(
                            eventViewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() },
                            onNavigateToDocumentScanner = { navController.navigate(Screen.DocumentScanner.route) }
                        )
                    }
                    composable(Screen.Qibla.route) {
                        com.example.ui.screens.QiblaCompassScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.Tasbih.route) {
                        val lang by eventViewModel.language.collectAsState()
                        com.example.ui.screens.TasbihScreen(
                            language = lang,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.EditProfile.route) {
                        com.example.ui.screens.EditProfileScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.Scanner.route) {
                        ScannerScreen(viewModel = eventViewModel)
                    }
                    composable(Screen.Map.route) {
                        CommunityMapScreen(
                            viewModel = eventViewModel,
                            initialShowListView = true,
                            onNavigateToDetail = { eventId -> navController.navigate(Screen.EventDetail.createRoute(eventId)) },
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.DocumentScanner.route) {
                        DocumentScannerScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(Screen.Forum.route) {
                        ForumScreen(viewModel = eventViewModel)
                    }
                    composable(Screen.QA.route) {
                        QAScreen()
                    }
                    composable(Screen.Settings.route) {
                        SettingsScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() },
                            onNavigateToEditProfile = { navController.navigate(Screen.EditProfile.route) },
                            onNavigateToDigitalWallet = { navController.navigate(Screen.DigitalWallet.route) },
                            onNavigateToWaqfSubscription = { navController.navigate(Screen.WaqfSubscription.route) }
                        )
                    }
                    composable(Screen.Events.route) {
                        EventsScreen(
                            viewModel = eventViewModel,
                            onNavigateToCreate = { navController.navigate(Screen.CreateEvent.route) },
                            onNavigateToDetail = { eventId -> navController.navigate(Screen.EventDetail.createRoute(eventId)) }
                        )
                    }
                    composable(Screen.Admin.route) {
                        if (isAdminOrModerator) {
                            AdminDashboardScreen(
                                viewModel = eventViewModel,
                                onOpenAnalytics = { navController.navigate(Screen.Analytics.route) }
                            )
                        } else {
                            Box(
                                modifier = Modifier.fillMaxSize().padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("Accès refusé : privilèges administrateur ou modérateur requis.")
                            }
                        }
                    }
                    composable(Screen.CreateEvent.route) {
                        CreateEventScreen(
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                    composable(
                        route = Screen.EventDetail.route,
                        arguments = listOf(navArgument("eventId") { type = NavType.IntType })
                    ) { backStackEntry ->
                        val eventId = backStackEntry.arguments?.getInt("eventId") ?: return@composable
                        EventDetailScreen(
                            eventId = eventId,
                            viewModel = eventViewModel,
                            onNavigateBack = { navController.popBackStack() }
                        )
                    }
                }
            }
            }
        }
    }
}
