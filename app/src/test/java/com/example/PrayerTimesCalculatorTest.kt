package com.example

import com.example.utils.PrayerTimesCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class PrayerTimesCalculatorTest {

    @Test
    fun qiblaBearingForParisAndNewYorkAreAstronomicallyAccurate() {
        val parisBearing = PrayerTimesCalculator.calculateQiblaBearing(48.8566, 2.3522)
        // Expected Qibla from Paris is ~119° (ESE)
        assertEquals(119.16f, parisBearing, 1.0f)

        val nyBearing = PrayerTimesCalculator.calculateQiblaBearing(40.7128, -74.0060)
        // Expected Qibla from New York is ~58.5° (ENE)
        assertEquals(58.48f, nyBearing, 1.0f)

        val parisDistance = PrayerTimesCalculator.calculateDistanceToKaabaKm(48.8566, 2.3522)
        assertEquals(4495.0, parisDistance, 50.0)
    }

    @Test
    fun prayerTimesAreStrictlyChronologicalForParis() {
        val tz = TimeZone.getTimeZone("Europe/Paris")
        val midday = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JUNE, 21, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val schedule = PrayerTimesCalculator.calculateSchedule(
            latitude = 48.8566,
            longitude = 2.3522,
            methodId = 12, // UOIF
            madhab = PrayerTimesCalculator.MADHAB_SHAFI,
            highLatitudeRule = PrayerTimesCalculator.HIGH_LAT_MIDDLE_OF_NIGHT,
            nowMillis = midday,
            timeZone = tz
        )

        assertEquals(6, schedule.entries.size)
        for (i in 0 until schedule.entries.size - 1) {
            assertTrue(
                "Expected ${schedule.entries[i].key} before ${schedule.entries[i + 1].key}",
                schedule.entries[i].timeMillis < schedule.entries[i + 1].timeMillis
            )
        }
        assertFalse(schedule.nextPrayerIsTomorrow)
    }

    @Test
    fun hanafiAsrIsLaterThanShafiAsr() {
        val tz = TimeZone.getTimeZone("Europe/Paris")
        val refTime = Calendar.getInstance(tz).apply {
            set(2026, Calendar.APRIL, 15, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val shafi = PrayerTimesCalculator.calculateSchedule(
            latitude = 48.8566,
            longitude = 2.3522,
            methodId = 3,
            madhab = PrayerTimesCalculator.MADHAB_SHAFI,
            nowMillis = refTime,
            timeZone = tz
        )
        val hanafi = PrayerTimesCalculator.calculateSchedule(
            latitude = 48.8566,
            longitude = 2.3522,
            methodId = 3,
            madhab = PrayerTimesCalculator.MADHAB_HANAFI,
            nowMillis = refTime,
            timeZone = tz
        )

        val shafiAsr = shafi.entryFor("ASR")!!.timeMillis
        val hanafiAsr = hanafi.entryFor("ASR")!!.timeMillis
        assertTrue("Hanafi Asr must be later than Shafi Asr", hanafiAsr > shafiAsr)
    }

    @Test
    fun nextPrayerRollsOverToTomorrowsFajrAfterIsha() {
        val tz = TimeZone.getTimeZone("Asia/Riyadh")
        val lateNight = Calendar.getInstance(tz).apply {
            set(2026, Calendar.JANUARY, 10, 23, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val schedule = PrayerTimesCalculator.calculateSchedule(
            latitude = PrayerTimesCalculator.MECCA_LATITUDE,
            longitude = PrayerTimesCalculator.MECCA_LONGITUDE,
            methodId = 4, // Umm al-Qura
            nowMillis = lateNight,
            timeZone = tz
        )

        assertEquals("FAJR", schedule.nextPrayerKey)
        assertTrue(schedule.nextPrayerIsTomorrow)
        assertTrue(schedule.nextPrayerTimeMillis > lateNight)
    }

    @Test
    fun calculationMethodAffectsFajrTime() {
        val tz = TimeZone.getTimeZone("Europe/Paris")
        val morning = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MARCH, 20, 8, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val uoif = PrayerTimesCalculator.calculateSchedule(
            latitude = 48.8566,
            longitude = 2.3522,
            methodId = 12, // 12°
            nowMillis = morning,
            timeZone = tz
        )
        val mwl = PrayerTimesCalculator.calculateSchedule(
            latitude = 48.8566,
            longitude = 2.3522,
            methodId = 3, // 18°
            nowMillis = morning,
            timeZone = tz
        )

        // Larger depression angle (18° MWL) produces an earlier Fajr than 12° UOIF
        assertTrue(mwl.entryFor("FAJR")!!.timeMillis < uoif.entryFor("FAJR")!!.timeMillis)
    }

    @Test
    fun countdownFormattingPadsHoursMinutesSeconds() {
        assertEquals("00:00:00", PrayerTimesCalculator.formatCountdown(-5_000L))
        assertEquals("01:05:09", PrayerTimesCalculator.formatCountdown(((1 * 3600) + (5 * 60) + 9) * 1000L))
    }
}
