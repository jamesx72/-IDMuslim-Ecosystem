package com.example.utils

import com.batoulapps.adhan.CalculationMethod
import com.batoulapps.adhan.CalculationParameters
import com.batoulapps.adhan.Coordinates
import com.batoulapps.adhan.HighLatitudeRule
import com.batoulapps.adhan.Madhab
import com.batoulapps.adhan.Prayer
import com.batoulapps.adhan.PrayerTimes
import com.batoulapps.adhan.Qibla
import com.batoulapps.adhan.data.DateComponents
import com.example.data.Timings
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class PrayerMethodOption(
    val id: Int,
    val shortName: String,
    val labelFr: String,
    val labelEn: String
)

data class PresetCity(
    val id: String,
    val name: String,
    val country: String,
    val latitude: Double,
    val longitude: Double,
    val defaultMethodId: Int
)

data class PrayerTimeEntry(
    val key: String,
    val labelFr: String,
    val labelEn: String,
    val labelAr: String,
    val timeMillis: Long,
    val formattedTime: String,
    val isFard: Boolean
)

data class PrayerScheduleResult(
    val latitude: Double,
    val longitude: Double,
    val entries: List<PrayerTimeEntry>,
    val currentPrayerKey: String?,
    val nextPrayerKey: String,
    val nextPrayerTimeMillis: Long,
    val nextPrayerIsTomorrow: Boolean,
    val qiblaBearing: Float,
    val distanceToKaabaKm: Double,
    val methodId: Int,
    val madhab: String,
    val highLatitudeRule: String,
    val hijriDateFr: String,
    val hijriDateEn: String,
    val gregorianDateFr: String,
    val gregorianDateEn: String
) {
    fun entryFor(key: String): PrayerTimeEntry? = entries.firstOrNull { it.key == key }

    fun toTimings(): Timings = Timings(
        Fajr = entryFor("FAJR")?.formattedTime ?: "05:00",
        Sunrise = entryFor("SUNRISE")?.formattedTime ?: "07:00",
        Dhuhr = entryFor("DHUHR")?.formattedTime ?: "13:00",
        Asr = entryFor("ASR")?.formattedTime ?: "16:30",
        Maghrib = entryFor("MAGHRIB")?.formattedTime ?: "20:00",
        Isha = entryFor("ISHA")?.formattedTime ?: "21:30"
    )
}

object PrayerTimesCalculator {

    const val MECCA_LATITUDE = 21.422487
    const val MECCA_LONGITUDE = 39.826206

    const val MADHAB_SHAFI = "SHAFI"
    const val MADHAB_HANAFI = "HANAFI"

    const val HIGH_LAT_MIDDLE_OF_NIGHT = "MIDDLE_OF_THE_NIGHT"
    const val HIGH_LAT_SEVENTH_OF_NIGHT = "SEVENTH_OF_THE_NIGHT"
    const val HIGH_LAT_TWILIGHT_ANGLE = "TWILIGHT_ANGLE"

    val CALCULATION_METHODS: List<PrayerMethodOption> = listOf(
        PrayerMethodOption(12, "UOIF (12°)", "UOIF - France (12° / 12°)", "UOIF - France (12° / 12°)"),
        PrayerMethodOption(3, "MWL", "Ligue Islamique Mondiale (MWL)", "Muslim World League (MWL)"),
        PrayerMethodOption(2, "ISNA", "ISNA - Amérique du Nord", "ISNA - North America"),
        PrayerMethodOption(4, "Umm al-Qura", "Oumm al-Qura (La Mecque)", "Umm al-Qura (Makkah)"),
        PrayerMethodOption(5, "Égypte", "Autorité Générale Égyptienne", "Egyptian General Authority"),
        PrayerMethodOption(1, "Karachi", "Karachi (Sciences Islamiques)", "Karachi (Islamic Sciences)"),
        PrayerMethodOption(13, "Diyanet", "Diyanet (Turquie)", "Diyanet (Turkey)"),
        PrayerMethodOption(9, "Koweït", "Ministère du Koweït", "Kuwait"),
        PrayerMethodOption(10, "Qatar", "Qatar", "Qatar"),
        PrayerMethodOption(11, "Singapour", "Singapour (MUIS)", "Singapore (MUIS)"),
        PrayerMethodOption(16, "Dubaï", "Dubaï", "Dubai")
    )

    val PRESET_CITIES: List<PresetCity> = listOf(
        PresetCity("paris", "Paris", "France", 48.8566, 2.3522, 12),
        PresetCity("lyon", "Lyon", "France", 45.7640, 4.8357, 12),
        PresetCity("marseille", "Marseille", "France", 43.2965, 5.3698, 12),
        PresetCity("london", "London", "United Kingdom", 51.5072, -0.1276, 3),
        PresetCity("brussels", "Bruxelles", "Belgium", 50.8503, 4.3517, 3),
        PresetCity("new_york", "New York", "USA", 40.7128, -74.0060, 2),
        PresetCity("montreal", "Montréal", "Canada", 45.5017, -73.5673, 2),
        PresetCity("casablanca", "Casablanca", "Maroc", 33.5731, -7.5898, 3),
        PresetCity("algiers", "Alger", "Algérie", 36.7538, 3.0588, 3),
        PresetCity("tunis", "Tunis", "Tunisie", 36.8065, 10.1815, 3),
        PresetCity("cairo", "Le Caire", "Égypte", 30.0444, 31.2357, 5),
        PresetCity("istanbul", "Istanbul", "Turquie", 41.0082, 28.9784, 13),
        PresetCity("makkah", "La Mecque", "Arabie Saoudite", MECCA_LATITUDE, MECCA_LONGITUDE, 4),
        PresetCity("madinah", "Médine", "Arabie Saoudite", 24.4672, 39.6111, 4),
        PresetCity("kuala_lumpur", "Kuala Lumpur", "Malaisie", 3.1390, 101.6869, 11)
    )

    private val HIJRI_MONTHS_FR = arrayOf(
        "Mouharram", "Safar", "Rabi' al-Awwal", "Rabi' al-Thani",
        "Joumada al-Oula", "Joumada al-Thaniya", "Rajab", "Cha'bane",
        "Ramadan", "Chawwal", "Dhou al-Qa'da", "Dhou al-Hijja"
    )

    private val HIJRI_MONTHS_EN = arrayOf(
        "Muharram", "Safar", "Rabi' al-Awwal", "Rabi' al-Thani",
        "Jumada al-Ula", "Jumada al-Thani", "Rajab", "Sha'ban",
        "Ramadan", "Shawwal", "Dhu al-Qi'dah", "Dhu al-Hijjah"
    )

    fun methodLabel(methodId: Int, language: String): String {
        val option = CALCULATION_METHODS.firstOrNull { it.id == methodId } ?: CALCULATION_METHODS.first()
        return if (language == "fr") option.labelFr else option.labelEn
    }

    fun methodShortName(methodId: Int): String {
        return CALCULATION_METHODS.firstOrNull { it.id == methodId }?.shortName ?: "UOIF (12°)"
    }

    fun resolveParameters(
        methodId: Int,
        madhab: String = MADHAB_SHAFI,
        highLatitudeRule: String = HIGH_LAT_MIDDLE_OF_NIGHT
    ): CalculationParameters {
        val params = when (methodId) {
            1 -> CalculationMethod.KARACHI.parameters
            2 -> CalculationMethod.NORTH_AMERICA.parameters
            3 -> CalculationMethod.MUSLIM_WORLD_LEAGUE.parameters
            4 -> CalculationMethod.UMM_AL_QURA.parameters
            5 -> CalculationMethod.EGYPTIAN.parameters
            9 -> CalculationMethod.KUWAIT.parameters
            10 -> CalculationMethod.QATAR.parameters
            11 -> CalculationMethod.SINGAPORE.parameters
            13 -> CalculationMethod.OTHER.parameters.apply {
                fajrAngle = 18.0
                ishaAngle = 17.0
                adjustments.sunrise = -7
                adjustments.dhuhr = 5
                adjustments.asr = 4
                adjustments.maghrib = 7
            }
            16 -> CalculationMethod.DUBAI.parameters
            12 -> CalculationMethod.OTHER.parameters.apply {
                fajrAngle = 12.0
                ishaAngle = 12.0
            }
            else -> CalculationMethod.OTHER.parameters.apply {
                fajrAngle = 12.0
                ishaAngle = 12.0
            }
        }
        params.madhab = if (madhab.equals(MADHAB_HANAFI, ignoreCase = true)) {
            Madhab.HANAFI
        } else {
            Madhab.SHAFI
        }
        params.highLatitudeRule = when (highLatitudeRule.uppercase(Locale.ROOT)) {
            HIGH_LAT_SEVENTH_OF_NIGHT -> HighLatitudeRule.SEVENTH_OF_THE_NIGHT
            HIGH_LAT_TWILIGHT_ANGLE -> HighLatitudeRule.TWILIGHT_ANGLE
            else -> HighLatitudeRule.MIDDLE_OF_THE_NIGHT
        }
        return params
    }

    fun calculateQiblaBearing(latitude: Double, longitude: Double): Float {
        val direction = Qibla(Coordinates(latitude, longitude)).direction
        val normalized = ((direction % 360.0) + 360.0) % 360.0
        return normalized.toFloat()
    }

    fun calculateDistanceToKaabaKm(latitude: Double, longitude: Double): Double {
        val earthRadiusKm = 6371.0
        val dLat = Math.toRadians(MECCA_LATITUDE - latitude)
        val dLng = Math.toRadians(MECCA_LONGITUDE - longitude)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(latitude)) * cos(Math.toRadians(MECCA_LATITUDE)) *
            sin(dLng / 2) * sin(dLng / 2)
        val c = 2 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return earthRadiusKm * c
    }

    fun calculateSchedule(
        latitude: Double,
        longitude: Double,
        methodId: Int = 12,
        madhab: String = MADHAB_SHAFI,
        highLatitudeRule: String = HIGH_LAT_MIDDLE_OF_NIGHT,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): PrayerScheduleResult {
        val safeLat = latitude.coerceIn(-89.9, 89.9)
        val safeLng = longitude.coerceIn(-180.0, 180.0)
        val coords = Coordinates(safeLat, safeLng)
        val params = resolveParameters(methodId, madhab, highLatitudeRule)

        val todayCal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        val todayComponents = DateComponents(
            todayCal.get(Calendar.YEAR),
            todayCal.get(Calendar.MONTH) + 1,
            todayCal.get(Calendar.DAY_OF_MONTH)
        )
        val todayTimes = PrayerTimes(coords, todayComponents, params)

        val timeFormatter = SimpleDateFormat("HH:mm", Locale.US).apply {
            this.timeZone = timeZone
        }

        val entries = listOf(
            PrayerTimeEntry(
                key = "FAJR",
                labelFr = "Fajr",
                labelEn = "Fajr",
                labelAr = "الفجر",
                timeMillis = todayTimes.fajr.time,
                formattedTime = timeFormatter.format(todayTimes.fajr),
                isFard = true
            ),
            PrayerTimeEntry(
                key = "SUNRISE",
                labelFr = "Lever (Chourouq)",
                labelEn = "Sunrise",
                labelAr = "الشروق",
                timeMillis = todayTimes.sunrise.time,
                formattedTime = timeFormatter.format(todayTimes.sunrise),
                isFard = false
            ),
            PrayerTimeEntry(
                key = "DHUHR",
                labelFr = "Dhuhr",
                labelEn = "Dhuhr",
                labelAr = "الظهر",
                timeMillis = todayTimes.dhuhr.time,
                formattedTime = timeFormatter.format(todayTimes.dhuhr),
                isFard = true
            ),
            PrayerTimeEntry(
                key = "ASR",
                labelFr = "Asr",
                labelEn = "Asr",
                labelAr = "العصر",
                timeMillis = todayTimes.asr.time,
                formattedTime = timeFormatter.format(todayTimes.asr),
                isFard = true
            ),
            PrayerTimeEntry(
                key = "MAGHRIB",
                labelFr = "Maghrib",
                labelEn = "Maghrib",
                labelAr = "المغرب",
                timeMillis = todayTimes.maghrib.time,
                formattedTime = timeFormatter.format(todayTimes.maghrib),
                isFard = true
            ),
            PrayerTimeEntry(
                key = "ISHA",
                labelFr = "Isha",
                labelEn = "Isha",
                labelAr = "العشاء",
                timeMillis = todayTimes.isha.time,
                formattedTime = timeFormatter.format(todayTimes.isha),
                isFard = true
            )
        )

        val nowDate = Date(nowMillis)
        val currentPrayerKey = prayerToKey(todayTimes.currentPrayer(nowDate))
        val nextPrayer = todayTimes.nextPrayer(nowDate)

        val nextPrayerKey: String
        val nextPrayerTimeMillis: Long
        val nextPrayerIsTomorrow: Boolean

        if (nextPrayer != Prayer.NONE) {
            nextPrayerKey = prayerToKey(nextPrayer) ?: "FAJR"
            nextPrayerTimeMillis = todayTimes.timeForPrayer(nextPrayer)?.time ?: todayTimes.fajr.time
            nextPrayerIsTomorrow = false
        } else {
            val tomorrowCal = Calendar.getInstance(timeZone).apply {
                timeInMillis = nowMillis
                add(Calendar.DAY_OF_YEAR, 1)
            }
            val tomorrowComponents = DateComponents(
                tomorrowCal.get(Calendar.YEAR),
                tomorrowCal.get(Calendar.MONTH) + 1,
                tomorrowCal.get(Calendar.DAY_OF_MONTH)
            )
            val tomorrowTimes = PrayerTimes(coords, tomorrowComponents, params)
            nextPrayerKey = "FAJR"
            nextPrayerTimeMillis = tomorrowTimes.fajr.time
            nextPrayerIsTomorrow = true
        }

        val (hijriFr, hijriEn) = formatHijriDates(nowMillis, timeZone)
        val gregorianFr = SimpleDateFormat("EEEE d MMMM yyyy", Locale.FRENCH).apply {
            this.timeZone = timeZone
        }.format(nowDate).replaceFirstChar { it.titlecase(Locale.FRENCH) }
        val gregorianEn = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.ENGLISH).apply {
            this.timeZone = timeZone
        }.format(nowDate)

        return PrayerScheduleResult(
            latitude = safeLat,
            longitude = safeLng,
            entries = entries,
            currentPrayerKey = currentPrayerKey,
            nextPrayerKey = nextPrayerKey,
            nextPrayerTimeMillis = nextPrayerTimeMillis,
            nextPrayerIsTomorrow = nextPrayerIsTomorrow,
            qiblaBearing = calculateQiblaBearing(safeLat, safeLng),
            distanceToKaabaKm = calculateDistanceToKaabaKm(safeLat, safeLng),
            methodId = methodId,
            madhab = madhab,
            highLatitudeRule = highLatitudeRule,
            hijriDateFr = hijriFr,
            hijriDateEn = hijriEn,
            gregorianDateFr = gregorianFr,
            gregorianDateEn = gregorianEn
        )
    }

    fun formatCountdown(remainingMillis: Long): String {
        val totalSeconds = (remainingMillis / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    }

    private fun prayerToKey(prayer: Prayer?): String? = when (prayer) {
        Prayer.FAJR -> "FAJR"
        Prayer.SUNRISE -> "SUNRISE"
        Prayer.DHUHR -> "DHUHR"
        Prayer.ASR -> "ASR"
        Prayer.MAGHRIB -> "MAGHRIB"
        Prayer.ISHA -> "ISHA"
        Prayer.NONE, null -> null
    }

    private fun formatHijriDates(nowMillis: Long, timeZone: TimeZone): Pair<String, String> {
        return try {
            val tz = android.icu.util.TimeZone.getTimeZone(timeZone.id)
            val islamicCal = android.icu.util.IslamicCalendar(tz).apply {
                timeInMillis = nowMillis
            }
            val day = islamicCal.get(android.icu.util.Calendar.DAY_OF_MONTH)
            val monthIndex = islamicCal.get(android.icu.util.Calendar.MONTH).coerceIn(0, 11)
            val year = islamicCal.get(android.icu.util.Calendar.YEAR)
            val fr = "$day ${HIJRI_MONTHS_FR[monthIndex]} $year AH"
            val en = "$day ${HIJRI_MONTHS_EN[monthIndex]} $year AH"
            fr to en
        } catch (_: Throwable) {
            // Plain JVM unit-test fallback (android.icu is stubbed on JVM without Robolectric)
            val fmt = SimpleDateFormat("dd/MM/yyyy", Locale.US).apply {
                this.timeZone = timeZone
            }
            val fallback = fmt.format(Date(nowMillis))
            fallback to fallback
        }
    }
}
