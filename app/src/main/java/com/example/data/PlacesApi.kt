package com.example.data

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST
import java.util.concurrent.TimeUnit

@JsonClass(generateAdapter = true)
data class SearchNearbyRequest(
    val includedTypes: List<String>,
    val maxResultCount: Int,
    val locationRestriction: LocationRestriction,
    val rankPreference: String? = null,
    val languageCode: String? = null
)

@JsonClass(generateAdapter = true)
data class SearchTextRequest(
    val textQuery: String,
    val maxResultCount: Int = 20,
    val locationBias: LocationRestriction? = null,
    val rankPreference: String? = null,
    val languageCode: String? = null
)

@JsonClass(generateAdapter = true)
data class LocationRestriction(
    val circle: Circle
)

@JsonClass(generateAdapter = true)
data class Circle(
    val center: LatLng,
    val radius: Double
)

@JsonClass(generateAdapter = true)
data class LatLng(
    val latitude: Double,
    val longitude: Double
)

@JsonClass(generateAdapter = true)
data class SearchNearbyResponse(
    val places: List<Place>? = null
)

@JsonClass(generateAdapter = true)
data class Place(
    val id: String? = null,
    val displayName: DisplayName? = null,
    val formattedAddress: String? = null,
    val location: LatLng? = null,
    val types: List<String>? = null,
    val primaryType: String? = null,
    val primaryTypeDisplayName: DisplayName? = null,
    val rating: Double? = null,
    val userRatingCount: Int? = null,
    val internationalPhoneNumber: String? = null,
    val nationalPhoneNumber: String? = null,
    val websiteUri: String? = null,
    val businessStatus: String? = null,
    val currentOpeningHours: OpeningHours? = null
)

@JsonClass(generateAdapter = true)
data class OpeningHours(
    val openNow: Boolean? = null,
    val weekdayDescriptions: List<String>? = null
)

@JsonClass(generateAdapter = true)
data class DisplayName(
    val text: String,
    val languageCode: String? = null
)

interface PlacesApi {
    @POST("places:searchNearby")
    suspend fun searchNearby(
        @Header("X-Goog-Api-Key") apiKey: String,
        @Header("X-Goog-FieldMask") fieldMask: String = DEFAULT_FIELD_MASK,
        @Body request: SearchNearbyRequest
    ): SearchNearbyResponse

    @POST("places:searchText")
    suspend fun searchText(
        @Header("X-Goog-Api-Key") apiKey: String,
        @Header("X-Goog-FieldMask") fieldMask: String = DEFAULT_FIELD_MASK,
        @Body request: SearchTextRequest
    ): SearchNearbyResponse

    companion object {
        const val DEFAULT_FIELD_MASK =
            "places.id,places.displayName,places.formattedAddress,places.location," +
                "places.types,places.primaryType,places.primaryTypeDisplayName," +
                "places.rating,places.userRatingCount,places.internationalPhoneNumber," +
                "places.nationalPhoneNumber,places.websiteUri,places.businessStatus," +
                "places.currentOpeningHours.openNow,places.currentOpeningHours.weekdayDescriptions"
    }
}

object PlacesApiClient {
    private const val BASE_URL = "https://places.googleapis.com/v1/"

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    val api: PlacesApi by lazy {
        val moshi = Moshi.Builder()
            .add(KotlinJsonAdapterFactory())
            .build()

        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(PlacesApi::class.java)
    }
}
