package com.example

import com.example.data.CommunityPlaceType
import com.example.data.DisplayName
import com.example.data.GooglePlacesMapService
import com.example.data.LatLng
import com.example.data.OpeningHours
import com.example.data.Place
import com.example.data.PlacesApi
import com.example.data.PlacesFetchState
import com.example.data.SearchNearbyRequest
import com.example.data.SearchNearbyResponse
import com.example.data.SearchTextRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class GooglePlacesMapServiceTest {

    private class FakePlacesApi(
        private val nearbyHandler: (SearchNearbyRequest) -> SearchNearbyResponse = { SearchNearbyResponse(emptyList()) },
        private val textHandler: (SearchTextRequest) -> SearchNearbyResponse = { SearchNearbyResponse(emptyList()) }
    ) : PlacesApi {
        var lastNearbyRequest: SearchNearbyRequest? = null
        val textRequests = mutableListOf<SearchTextRequest>()

        override suspend fun searchNearby(
            apiKey: String,
            fieldMask: String,
            request: SearchNearbyRequest
        ): SearchNearbyResponse {
            lastNearbyRequest = request
            return nearbyHandler(request)
        }

        override suspend fun searchText(
            apiKey: String,
            fieldMask: String,
            request: SearchTextRequest
        ): SearchNearbyResponse {
            textRequests.add(request)
            return textHandler(request)
        }
    }

    @Test
    fun isValidApiKey_rejectsBlankAndPlaceholders() {
        assertFalse(GooglePlacesMapService.isValidApiKey(""))
        assertFalse(GooglePlacesMapService.isValidApiKey("   "))
        assertFalse(GooglePlacesMapService.isValidApiKey("YOUR_GOOGLE_PLACES_API_KEY"))
        assertFalse(GooglePlacesMapService.isValidApiKey("YOUR_OTHER_KEY"))
        assertTrue(GooglePlacesMapService.isValidApiKey("AIzaSyFakeTestValue123456"))
    }

    @Test
    fun fetchNearbyMosquesAndHalal_returnsMissingApiKeyStateWhenUnconfigured() = runTest {
        val fakeApi = FakePlacesApi()
        val service = GooglePlacesMapService(
            api = fakeApi,
            apiKeyProvider = { "YOUR_GOOGLE_PLACES_API_KEY" }
        )

        val result = service.fetchNearbyMosquesAndHalal(48.8566, 2.3522, 5_000.0, "fr")
        assertTrue(result.isFailure)
        val state = service.toErrorState(result.exceptionOrNull()!!, "fr")
        assertEquals(PlacesFetchState.MissingApiKey, state)
        assertEquals(null, fakeApi.lastNearbyRequest)
    }

    @Test
    fun fetchNearbyMosquesAndHalal_classifiesAndDeduplicatesRealPlaces() = runTest {
        val duplicateRestaurant = Place(
            id = "rest_1",
            displayName = DisplayName("Le Bon Halal"),
            formattedAddress = "10 Rue de Paris",
            location = LatLng(48.8570, 2.3530),
            types = listOf("restaurant"),
            primaryType = "restaurant",
            rating = 4.6,
            userRatingCount = 210,
            currentOpeningHours = OpeningHours(openNow = true, weekdayDescriptions = listOf("Monday: 11:00–23:00"))
        )
        val fakeApi = FakePlacesApi(
            nearbyHandler = {
                SearchNearbyResponse(
                    listOf(
                        Place(
                            id = "mosq_1",
                            displayName = DisplayName("Grande Mosquée"),
                            formattedAddress = "2 Place du Puits",
                            location = LatLng(48.8580, 2.3550),
                            types = listOf("mosque", "place_of_worship"),
                            primaryType = "mosque",
                            rating = 4.9,
                            userRatingCount = 1200
                        )
                    )
                )
            },
            textHandler = { req ->
                if (req.textQuery.contains("butcher")) {
                    SearchNearbyResponse(
                        listOf(
                            duplicateRestaurant,
                            Place(
                                id = "mkt_1",
                                displayName = DisplayName("Boucherie Al-Baraka"),
                                formattedAddress = "22 Avenue Voltaire",
                                location = LatLng(48.8560, 2.3510),
                                types = listOf("butcher_shop"),
                                primaryType = "butcher_shop",
                                rating = 4.8,
                                userRatingCount = 95
                            )
                        )
                    )
                } else {
                    SearchNearbyResponse(listOf(duplicateRestaurant))
                }
            }
        )

        val service = GooglePlacesMapService(
            api = fakeApi,
            apiKeyProvider = { "AIzaSyFakeTestValue123456" }
        )

        val result = service.fetchNearbyMosquesAndHalal(48.8566, 2.3522, 5_000.0, "en")
        assertTrue(result.isSuccess)
        val places = result.getOrThrow()
        assertEquals(3, places.size)
        assertEquals(1, places.count { it.type == CommunityPlaceType.MOSQUE })
        assertEquals(1, places.count { it.type == CommunityPlaceType.HALAL_RESTAURANT })
        assertEquals(1, places.count { it.type == CommunityPlaceType.HALAL_MARKET })
        // Google Places results must never be stamped as IDMuslim Shield certified.
        assertTrue(places.none { it.isCertified })
        assertTrue(places.first { it.id == "gplace_rest_1" }.openingHours?.startsWith("Open now") == true)
    }

    @Test
    fun fetchNearbyMosquesAndHalal_surfacesNetworkErrorWithoutFakeFallback() = runTest {
        val fakeApi = FakePlacesApi(
            nearbyHandler = { throw IOException("No connection") },
            textHandler = { throw IOException("No connection") }
        )
        val service = GooglePlacesMapService(
            api = fakeApi,
            apiKeyProvider = { "AIzaSyFakeTestValue123456" }
        )

        val result = service.fetchNearbyMosquesAndHalal(48.8566, 2.3522, 5_000.0, "en")
        assertTrue(result.isFailure)
        val state = service.toErrorState(result.exceptionOrNull()!!, "en")
        assertTrue(state is PlacesFetchState.Error && state.isNetworkError)
    }

    @Test
    fun searchPlacesByText_biasesToMapCenterAndMapsMosqueKeyword() = runTest {
        val fakeApi = FakePlacesApi(
            textHandler = {
                SearchNearbyResponse(
                    listOf(
                        Place(
                            id = "q_1",
                            displayName = DisplayName("Masjid Al-Noor"),
                            formattedAddress = "5 Rue Centrale",
                            location = LatLng(48.8600, 2.3500)
                        )
                    )
                )
            }
        )
        val service = GooglePlacesMapService(
            api = fakeApi,
            apiKeyProvider = { "AIzaSyFakeTestValue123456" }
        )

        val result = service.searchPlacesByText("masjid", 48.8566, 2.3522, 10_000.0, "fr")
        assertTrue(result.isSuccess)
        val place = result.getOrThrow().single()
        assertEquals(CommunityPlaceType.MOSQUE, place.type)
        assertEquals("fr", fakeApi.textRequests.single().languageCode)
        assertEquals(10_000.0, fakeApi.textRequests.single().locationBias?.circle?.radius)
    }

    @Test
    fun toCommunityPlace_excludesPermanentlyClosedPlaces() {
        val closed = Place(
            id = "closed_1",
            displayName = DisplayName("Ancienne Boucherie"),
            formattedAddress = "1 Rue Fermée",
            location = LatLng(48.8566, 2.3522),
            businessStatus = "CLOSED_PERMANENTLY"
        )
        assertEquals(
            null,
            GooglePlacesMapService.toCommunityPlace(closed, CommunityPlaceType.HALAL_MARKET, "fr")
        )
    }

    @Test
    fun communityMapRepository_doesNotFabricateLocalPlacesOutsideParis() {
        val repository = com.example.data.CommunityMapRepository()
        val places = repository.getPlaces(userLat = 45.7640, userLng = 4.8357, databaseEvents = emptyList())
        assertTrue(places.none { it.id.startsWith("local_") })
    }
}
