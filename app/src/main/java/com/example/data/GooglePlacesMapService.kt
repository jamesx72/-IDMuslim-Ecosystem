package com.example.data

import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import retrofit2.HttpException
import java.io.IOException
import java.util.Locale

sealed interface PlacesFetchState {
    data object Idle : PlacesFetchState
    data object Loading : PlacesFetchState
    data class Success(
        val count: Int,
        val mosqueCount: Int,
        val halalCount: Int,
        val lastUpdatedAt: Long,
        val queryLabel: String? = null
    ) : PlacesFetchState
    data object MissingApiKey : PlacesFetchState
    data class Error(val message: String, val isNetworkError: Boolean = false) : PlacesFetchState
}

/**
 * Fetches real nearby mosques and halal establishments from Google Places API (New) v1.
 * Never fabricates placeholder locations when the API key is missing or a request fails.
 */
class GooglePlacesMapService(
    private val api: PlacesApi = PlacesApiClient.api,
    private val apiKeyProvider: () -> String = { BuildConfig.PLACES_API_KEY }
) {
    companion object {
        const val PLACEHOLDER_API_KEY = "YOUR_GOOGLE_PLACES_API_KEY"
        const val MIN_RADIUS_METERS = 500.0
        const val MAX_RADIUS_METERS = 50_000.0
        const val DEFAULT_RADIUS_METERS = 5_000.0
        const val GOOGLE_PLACE_ID_PREFIX = "gplace_"

        private val MARKET_KEYWORDS = listOf(
            "butcher", "boucherie", "grocery", "market", "supermarket", "épicerie", "epicerie",
            "meat", "halal shop", "bazaar", "bakery", "boulangerie", "charcuterie"
        )

        private val MARKET_TYPES = setOf(
            "butcher_shop", "grocery_store", "supermarket", "market", "convenience_store",
            "food_store", "asian_grocery_store", "middle_eastern_grocery_store", "specialty_grocery_store"
        )

        private val RESTAURANT_TYPES = setOf(
            "restaurant", "fast_food_restaurant", "meal_takeaway", "meal_delivery", "cafe",
            "kebab_shop", "turkish_restaurant", "lebanese_restaurant", "middle_eastern_restaurant",
            "indian_restaurant", "pakistani_restaurant", "moroccan_restaurant", "mediterranean_restaurant"
        )

        fun isValidApiKey(rawKey: String?): Boolean {
            val trimmed = rawKey?.trim().orEmpty()
            return trimmed.isNotEmpty() &&
                trimmed != PLACEHOLDER_API_KEY &&
                !trimmed.startsWith("YOUR_", ignoreCase = true)
        }

        fun resolveLanguageCode(appLanguage: String): String = when (appLanguage.lowercase(Locale.ROOT)) {
            "fr" -> "fr"
            "ar" -> "ar"
            else -> "en"
        }

        fun classifyPlaceType(place: Place, defaultHint: CommunityPlaceType): CommunityPlaceType {
            val lowerTypes = place.types.orEmpty().map { it.lowercase(Locale.ROOT) }.toSet()
            val primaryType = place.primaryType?.lowercase(Locale.ROOT).orEmpty()
            val nameLower = place.displayName?.text?.lowercase(Locale.ROOT).orEmpty()

            if (primaryType == "mosque" || "mosque" in lowerTypes ||
                nameLower.contains("mosquée") || nameLower.contains("mosquee") ||
                nameLower.contains("mosque") || nameLower.contains("مسجد") ||
                nameLower.contains("masjid")
            ) {
                return CommunityPlaceType.MOSQUE
            }

            if (primaryType in MARKET_TYPES || lowerTypes.any { it in MARKET_TYPES } ||
                MARKET_KEYWORDS.any { nameLower.contains(it) }
            ) {
                return CommunityPlaceType.HALAL_MARKET
            }

            if (primaryType in RESTAURANT_TYPES || lowerTypes.any { it in RESTAURANT_TYPES }) {
                return CommunityPlaceType.HALAL_RESTAURANT
            }

            return defaultHint
        }

        fun formatOpeningHours(hours: OpeningHours?, languageCode: String): String? {
            if (hours == null) return null
            val openStatus = when (hours.openNow) {
                true -> when (languageCode) {
                    "fr" -> "Ouvert maintenant"
                    "ar" -> "مفتوح الآن"
                    else -> "Open now"
                }
                false -> when (languageCode) {
                    "fr" -> "Fermé actuellement"
                    "ar" -> "مغلق حالياً"
                    else -> "Closed now"
                }
                null -> null
            }
            val firstDay = hours.weekdayDescriptions?.firstOrNull()?.takeIf { it.isNotBlank() }
            return when {
                openStatus != null && firstDay != null -> "$openStatus • $firstDay"
                openStatus != null -> openStatus
                else -> firstDay
            }
        }

        fun toCommunityPlace(
            place: Place,
            defaultHint: CommunityPlaceType,
            languageCode: String
        ): CommunityPlace? {
            if (place.businessStatus.equals("CLOSED_PERMANENTLY", ignoreCase = true)) {
                return null
            }
            val lat = place.location?.latitude ?: return null
            val lng = place.location?.longitude ?: return null
            val name = place.displayName?.text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val stableId = place.id?.trim()?.takeIf { it.isNotEmpty() }
                ?: "${name.lowercase(Locale.ROOT)}_${String.format(Locale.US, "%.5f_%.5f", lat, lng)}".hashCode().toUInt().toString(16)
            val resolvedType = classifyPlaceType(place, defaultHint)

            val tags = buildList {
                place.primaryTypeDisplayName?.text?.takeIf { it.isNotBlank() }?.let { add(it) }
                if (place.businessStatus == "TEMPORARILY_CLOSED") {
                    add(
                        when (languageCode) {
                            "fr" -> "Temporairement fermé"
                            "ar" -> "مغلق مؤقتاً"
                            else -> "Temporarily closed"
                        }
                    )
                }
                if (place.currentOpeningHours?.openNow == true) {
                    add(
                        when (languageCode) {
                            "fr" -> "Ouvert"
                            "ar" -> "مفتوح"
                            else -> "Open"
                        }
                    )
                }
                place.websiteUri?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let {
                    add(it)
                }
                add("Google Places")
            }

            val description = when (resolvedType) {
                CommunityPlaceType.MOSQUE -> when (languageCode) {
                    "fr" -> "Lieu de culte répertorié via Google Places."
                    "ar" -> "مكان عبادة مدرج عبر خرائط Google Places."
                    else -> "Mosque listed via Google Places."
                }
                CommunityPlaceType.HALAL_MARKET -> when (languageCode) {
                    "fr" -> "Boucherie ou épicerie halal répertoriée via Google Places. Vérifiez la certification sur place."
                    "ar" -> "ملحمة أو بقالة حلال مدرجة عبر Google Places. يرجى التحقق من الشهادة في المكان."
                    else -> "Halal butcher or grocery listed via Google Places. Verify certification in store."
                }
                CommunityPlaceType.HALAL_RESTAURANT -> when (languageCode) {
                    "fr" -> "Restaurant halal répertorié via Google Places. Vérifiez la certification sur place."
                    "ar" -> "مطعم حلال مدرج عبر Google Places. يرجى التحقق من الشهادة في المكان."
                    else -> "Halal restaurant listed via Google Places. Verify certification on site."
                }
                CommunityPlaceType.COMMUNITY_EVENT -> ""
            }

            return CommunityPlace(
                id = "$GOOGLE_PLACE_ID_PREFIX$stableId",
                name = name,
                type = resolvedType,
                latitude = lat,
                longitude = lng,
                address = place.formattedAddress?.trim().orEmpty().ifBlank {
                    String.format(Locale.US, "%.4f, %.4f", lat, lng)
                },
                description = description,
                openingHours = formatOpeningHours(place.currentOpeningHours, languageCode),
                phone = place.internationalPhoneNumber?.takeIf { it.isNotBlank() }
                    ?: place.nationalPhoneNumber?.takeIf { it.isNotBlank() },
                rating = place.rating?.toFloat(),
                reviewCount = place.userRatingCount,
                services = tags,
                eventId = null,
                // Google Places does not attest IDMuslim Shield certification.
                isCertified = false,
                halalCertifier = null
            )
        }

        fun deduplicatePlaces(places: List<CommunityPlace>): List<CommunityPlace> {
            return places.distinctBy { it.id }
        }
    }

    suspend fun fetchNearbyMosquesAndHalal(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double = DEFAULT_RADIUS_METERS,
        appLanguage: String = "fr"
    ): Result<List<CommunityPlace>> {
        val apiKey = apiKeyProvider().trim()
        if (!isValidApiKey(apiKey)) {
            return Result.failure(MissingPlacesApiKeyException())
        }

        val boundedRadius = radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
        val lang = resolveLanguageCode(appLanguage)
        val circle = LocationRestriction(
            circle = Circle(center = LatLng(latitude, longitude), radius = boundedRadius)
        )

        return try {
            coroutineScope {
                val mosquesDeferred = async {
                    runCatching {
                        api.searchNearby(
                            apiKey = apiKey,
                            request = SearchNearbyRequest(
                                includedTypes = listOf("mosque"),
                                maxResultCount = 20,
                                locationRestriction = circle,
                                rankPreference = "DISTANCE",
                                languageCode = lang
                            )
                        ).places.orEmpty()
                    }
                }
                val halalRestaurantsDeferred = async {
                    runCatching {
                        api.searchText(
                            apiKey = apiKey,
                            request = SearchTextRequest(
                                textQuery = "halal restaurant",
                                maxResultCount = 20,
                                locationBias = circle,
                                rankPreference = "DISTANCE",
                                languageCode = lang
                            )
                        ).places.orEmpty()
                    }
                }
                val halalMarketsDeferred = async {
                    runCatching {
                        api.searchText(
                            apiKey = apiKey,
                            request = SearchTextRequest(
                                textQuery = "halal butcher grocery",
                                maxResultCount = 15,
                                locationBias = circle,
                                rankPreference = "DISTANCE",
                                languageCode = lang
                            )
                        ).places.orEmpty()
                    }
                }

                val mosquesResult = mosquesDeferred.await()
                val restaurantsResult = halalRestaurantsDeferred.await()
                val marketsResult = halalMarketsDeferred.await()

                val allFailed = mosquesResult.isFailure && restaurantsResult.isFailure && marketsResult.isFailure
                if (allFailed) {
                    val primaryError = mosquesResult.exceptionOrNull()
                        ?: restaurantsResult.exceptionOrNull()
                        ?: marketsResult.exceptionOrNull()
                        ?: IOException("Unable to reach Google Places API")
                    if (primaryError is CancellationException) throw primaryError
                    return@coroutineScope Result.failure(primaryError)
                }

                val mapped = buildList {
                    mosquesResult.getOrDefault(emptyList()).forEach { place ->
                        toCommunityPlace(place, CommunityPlaceType.MOSQUE, lang)?.let(::add)
                    }
                    restaurantsResult.getOrDefault(emptyList()).forEach { place ->
                        toCommunityPlace(place, CommunityPlaceType.HALAL_RESTAURANT, lang)?.let(::add)
                    }
                    marketsResult.getOrDefault(emptyList()).forEach { place ->
                        toCommunityPlace(place, CommunityPlaceType.HALAL_MARKET, lang)?.let(::add)
                    }
                }

                val filtered = deduplicatePlaces(mapped).filter {
                    CommunityMapRepository.calculateDistanceMeters(
                        latitude, longitude, it.latitude, it.longitude
                    ) <= boundedRadius * 1.35
                }
                Result.success(filtered)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun searchPlacesByText(
        query: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double = DEFAULT_RADIUS_METERS,
        appLanguage: String = "fr"
    ): Result<List<CommunityPlace>> {
        val trimmedQuery = query.trim()
        if (trimmedQuery.isEmpty()) {
            return fetchNearbyMosquesAndHalal(latitude, longitude, radiusMeters, appLanguage)
        }

        val apiKey = apiKeyProvider().trim()
        if (!isValidApiKey(apiKey)) {
            return Result.failure(MissingPlacesApiKeyException())
        }

        val boundedRadius = radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
        val lang = resolveLanguageCode(appLanguage)
        val circle = LocationRestriction(
            circle = Circle(center = LatLng(latitude, longitude), radius = boundedRadius)
        )

        return try {
            val response = api.searchText(
                apiKey = apiKey,
                request = SearchTextRequest(
                    textQuery = trimmedQuery,
                    maxResultCount = 20,
                    locationBias = circle,
                    languageCode = lang
                )
            )
            val defaultHint = if (trimmedQuery.contains("mosqu", ignoreCase = true) ||
                trimmedQuery.contains("masjid", ignoreCase = true)
            ) {
                CommunityPlaceType.MOSQUE
            } else {
                CommunityPlaceType.HALAL_RESTAURANT
            }
            val places = response.places.orEmpty().mapNotNull {
                toCommunityPlace(it, defaultHint, lang)
            }
            Result.success(deduplicatePlaces(places))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun toErrorState(throwable: Throwable, appLanguage: String): PlacesFetchState {
        if (throwable is MissingPlacesApiKeyException) {
            return PlacesFetchState.MissingApiKey
        }
        val lang = resolveLanguageCode(appLanguage)
        val message = when (throwable) {
            is HttpException -> when (throwable.code()) {
                403 -> when (lang) {
                    "fr" -> "Accès refusé par Google Places (403). Vérifiez la clé API et les restrictions."
                    "ar" -> "تم رفض الوصول من Google Places (403). تحقق من مفتاح API."
                    else -> "Google Places access denied (403). Check API key and restrictions."
                }
                429 -> when (lang) {
                    "fr" -> "Quota Google Places dépassé (429). Réessayez plus tard."
                    "ar" -> "تم تجاوز حصة Google Places (429). حاول لاحقاً."
                    else -> "Google Places quota exceeded (429). Try again later."
                }
                else -> when (lang) {
                    "fr" -> "Erreur Google Places (HTTP ${throwable.code()})."
                    "ar" -> "خطأ في Google Places (HTTP ${throwable.code()})."
                    else -> "Google Places error (HTTP ${throwable.code()})."
                }
            }
            is IOException -> when (lang) {
                "fr" -> "Réseau indisponible. Lieux en cache affichés."
                "ar" -> "لا يوجد اتصال بالشبكة. يتم عرض البيانات المحفوظة."
                else -> "Network unavailable. Showing cached places."
            }
            else -> throwable.localizedMessage ?: "Places request failed"
        }
        return PlacesFetchState.Error(message = message, isNetworkError = throwable is IOException)
    }
}

class MissingPlacesApiKeyException : IllegalStateException(
    "PLACES_API_KEY is not configured in BuildConfig."
)
