package com.example.ui.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.analytics.AnalyticsAggregator
import com.example.data.analytics.AnalyticsDashboardUiState
import com.example.data.analytics.AnalyticsRawSnapshot
import com.example.data.analytics.AnalyticsScope
import com.example.data.analytics.AnalyticsTimeWindow
import com.example.data.analytics.RealtimeAnalyticsRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalCoroutinesApi::class)
class AnalyticsDashboardViewModel(
    private val repository: RealtimeAnalyticsRepository,
    private val userId: String,
    private val isAdminEligible: Boolean,
    private val initialLanguage: String = "fr"
) : ViewModel() {

    private val selectedScope = MutableStateFlow(AnalyticsScope.PERSONAL)
    private val selectedWindow = MutableStateFlow(AnalyticsTimeWindow.DAYS_7)
    private val selectedCurrency = MutableStateFlow("EUR")
    private val language = MutableStateFlow(initialLanguage)
    private val refreshTick = MutableStateFlow(0L)

    private data class StreamEnvelope(
        val isLoading: Boolean,
        val isLiveConnected: Boolean,
        val snapshot: AnalyticsRawSnapshot,
        val errorMessage: String?
    )

    private data class StreamKey(
        val scope: AnalyticsScope,
        val window: AnalyticsTimeWindow,
        val tick: Long
    )

    private val rawStream = combine(selectedScope, selectedWindow, refreshTick) { scope, window, tick ->
        val effectiveScope = if (scope == AnalyticsScope.GLOBAL_ADMIN && isAdminEligible) {
            AnalyticsScope.GLOBAL_ADMIN
        } else {
            AnalyticsScope.PERSONAL
        }
        StreamKey(scope = effectiveScope, window = window, tick = tick)
    }.flatMapLatest { key ->
        val flow = if (key.scope == AnalyticsScope.GLOBAL_ADMIN) {
            repository.observeGlobalAdminAnalytics(key.window)
        } else {
            repository.observePersonalAnalytics(userId, key.window)
        }
        flow
            .map { result ->
                result.fold(
                    onSuccess = { snapshot ->
                        StreamEnvelope(
                            isLoading = false,
                            isLiveConnected = true,
                            snapshot = snapshot,
                            errorMessage = null
                        )
                    },
                    onFailure = { error ->
                        if (error is CancellationException) throw error
                        StreamEnvelope(
                            isLoading = false,
                            isLiveConnected = false,
                            snapshot = AnalyticsRawSnapshot(),
                            errorMessage = formatFriendlyError(error, language.value)
                        )
                    }
                )
            }
            .onStart {
                emit(
                    StreamEnvelope(
                        isLoading = true,
                        isLiveConnected = false,
                        snapshot = AnalyticsRawSnapshot(),
                        errorMessage = null
                    )
                )
            }
    }

    val uiState: StateFlow<AnalyticsDashboardUiState> = combine(
        rawStream,
        selectedScope,
        selectedWindow,
        selectedCurrency,
        language
    ) { envelope, scope, window, currency, lang ->
        val effectiveScope = if (scope == AnalyticsScope.GLOBAL_ADMIN && isAdminEligible) {
            AnalyticsScope.GLOBAL_ADMIN
        } else {
            AnalyticsScope.PERSONAL
        }
        val isFr = !lang.equals("en", ignoreCase = true)
        AnalyticsAggregator.computeDashboardState(
            raw = envelope.snapshot,
            scope = effectiveScope,
            window = window,
            requestedCurrency = currency,
            isAdminEligible = isAdminEligible,
            isLoading = envelope.isLoading,
            isLiveConnected = envelope.isLiveConnected,
            errorMessage = envelope.errorMessage,
            isFr = isFr
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AnalyticsDashboardUiState(
            isLoading = true,
            isAdminEligible = isAdminEligible
        )
    )

    fun selectWindow(window: AnalyticsTimeWindow) {
        selectedWindow.value = window
    }

    fun selectScope(scope: AnalyticsScope) {
        if (scope == AnalyticsScope.GLOBAL_ADMIN && !isAdminEligible) return
        selectedScope.value = scope
    }

    fun selectCurrency(currency: String) {
        selectedCurrency.value = AnalyticsAggregator.normalizeCurrency(currency)
    }

    fun updateLanguage(lang: String) {
        language.value = lang
    }

    fun refresh() {
        refreshTick.value += 1L
    }

    private fun formatFriendlyError(error: Throwable, lang: String): String {
        val isFr = !lang.equals("en", ignoreCase = true)
        val code = (error as? FirebaseFirestoreException)?.code
        return when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                if (isFr) "Accès Firestore refusé pour cette vue. Vérifiez votre session et vos droits."
                else "Firestore access denied for this view. Check your session and permissions."
            FirebaseFirestoreException.Code.FAILED_PRECONDITION ->
                if (isFr) "Index Firestore requis pour cette vue. Déployez firestore.indexes.json."
                else "A Firestore composite index is required for this view. Deploy firestore.indexes.json."
            else ->
                if (isFr) "Synchronisation temps réel temporairement indisponible."
                else "Real-time sync is temporarily unavailable."
        }
    }
}
