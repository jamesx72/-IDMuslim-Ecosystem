package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.floor

private val HeaderEmeraldDeep = Color(0xFF064E3B)
private val HeaderEmeraldMid = Color(0xFF047857)
private val HeaderGoldSoft = Color(0xFFFDE68A)
private val HeaderGoldRich = Color(0xFFD97706)

/**
 * Displays the current Hijri (Latin + Arabic) and Gregorian date with an interactive
 * lunar-sighting offset dialog.
 *
 * Uses pure Calendar/SimpleDateFormat + tabular Islamic conversion for full API 24+
 * compatibility (zero `java.time` API 26 calls).
 */
@Composable
fun IslamicDateHeader(
    language: String,
    modifier: Modifier = Modifier
) {
    var showAdjustDialog by remember { mutableStateOf(false) }
    var hijriOffset by remember { mutableIntStateOf(0) }
    val isFrench = language.equals("fr", ignoreCase = true)

    val displayedCalendar = remember(hijriOffset) {
        Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, hijriOffset)
        }
    }

    val hijriTriple = remember(displayedCalendar) {
        gregorianToHijri(
            year = displayedCalendar.get(Calendar.YEAR),
            month1Based = displayedCalendar.get(Calendar.MONTH) + 1,
            day = displayedCalendar.get(Calendar.DAY_OF_MONTH)
        )
    }

    val hijriDateStr = remember(hijriTriple, language) {
        val monthNames = getHijriMonthNames(hijriTriple.second, language)
        "${hijriTriple.third} ${monthNames.first} ${hijriTriple.first} H"
    }

    val hijriDateArabicStr = remember(hijriTriple) {
        val monthNames = getHijriMonthNames(hijriTriple.second, "ar")
        "${hijriTriple.third} ${monthNames.second} ${hijriTriple.first} هـ"
    }

    val gregorianDateStr = remember(displayedCalendar, language) {
        val pattern = if (isFrench) "EEEE d MMMM yyyy" else "EEEE, MMMM d, yyyy"
        val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
        val formatter = SimpleDateFormat(pattern, locale)
        formatter.format(displayedCalendar.time)
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(locale) else it.toString() }
    }

    val offsetSuffix = if (isFrench) "j" else "d"
    val daysUnit = if (isFrench) {
        if (kotlin.math.abs(hijriOffset) <= 1) "jour" else "jours"
    } else {
        if (kotlin.math.abs(hijriOffset) <= 1) "day" else "days"
    }

    // Refreshed premium emerald & gold card
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("islamic_date_card")
            .clickable { showAdjustDialog = true },
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        shadowElevation = 6.dp,
        border = BorderStroke(
            1.25.dp,
            Brush.linearGradient(
                listOf(
                    HeaderGoldSoft.copy(alpha = 0.75f),
                    HeaderGoldRich.copy(alpha = 0.45f),
                    HeaderGoldSoft.copy(alpha = 0.5f)
                )
            )
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(HeaderEmeraldDeep, HeaderEmeraldMid, Color(0xFF065F46))
                    )
                )
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = HeaderGoldSoft.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, HeaderGoldSoft.copy(alpha = 0.55f)),
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.DateRange,
                                contentDescription = if (isFrench) "Calendrier islamique" else "Islamic calendar",
                                tint = HeaderGoldSoft,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column {
                        Text(
                            text = if (isFrench) "DATE HIJRI" else "HIJRI DATE",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 9.5.sp,
                            letterSpacing = 1.4.sp,
                            fontWeight = FontWeight.Bold,
                            color = HeaderGoldSoft.copy(alpha = 0.85f)
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = hijriDateStr,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White
                        )
                        Spacer(modifier = Modifier.height(1.dp))
                        Text(
                            text = gregorianDateStr,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.82f)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = hijriDateArabicStr,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = HeaderGoldSoft,
                        fontFamily = FontFamily.SansSerif,
                        textAlign = TextAlign.End
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = Color.White.copy(alpha = 0.14f),
                        border = BorderStroke(0.5.dp, HeaderGoldSoft.copy(alpha = 0.45f))
                    ) {
                        val badgeText = when {
                            hijriOffset > 0 -> "+$hijriOffset $offsetSuffix"
                            hijriOffset < 0 -> "$hijriOffset $offsetSuffix"
                            isFrench -> "Ajuster"
                            else -> "Adjust"
                        }
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontSize = 9.5.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }

    if (showAdjustDialog) {
        Dialog(onDismissRequest = { showAdjustDialog = false }) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp)
                    .testTag("islamic_date_dialog"),
                shape = RoundedCornerShape(28.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, HeaderGoldRich.copy(alpha = 0.25f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Surface(
                        shape = CircleShape,
                        color = HeaderEmeraldDeep.copy(alpha = 0.1f),
                        modifier = Modifier.size(56.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.DateRange,
                                contentDescription = null,
                                tint = HeaderEmeraldDeep,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = if (isFrench) "CALENDRIER HIJRI" else "HIJRI CALENDAR",
                        style = MaterialTheme.typography.labelSmall,
                        color = HeaderGoldRich,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )

                    Text(
                        text = if (isFrench) "Ajustement du Calendrier" else "Calendar Adjustment",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.linearGradient(listOf(HeaderEmeraldDeep, HeaderEmeraldMid)),
                                RoundedCornerShape(20.dp)
                            )
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = hijriDateArabicStr,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = HeaderGoldSoft,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = hijriDateStr,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = gregorianDateStr,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Text(
                        text = if (isFrench) "Correction lunaire (+/- jours)" else "Lunar correction (+/- days)",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    // Accessible 48.dp touch-target stepper buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = { if (hijriOffset > -3) hijriOffset-- },
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
                                .testTag("hijri_offset_decrease")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronLeft,
                                contentDescription = if (isFrench) "Diminuer d'un jour" else "Decrease by one day",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Text(
                            text = if (hijriOffset >= 0) "+$hijriOffset $daysUnit" else "$hijriOffset $daysUnit",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .widthIn(min = 112.dp)
                                .padding(horizontal = 12.dp),
                            textAlign = TextAlign.Center
                        )

                        IconButton(
                            onClick = { if (hijriOffset < 3) hijriOffset++ },
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
                                .testTag("hijri_offset_increase")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = if (isFrench) "Augmenter d'un jour" else "Increase by one day",
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    if (hijriOffset != 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        TextButton(onClick = { hijriOffset = 0 }) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isFrench) "Réinitialiser (0)" else "Reset (0)")
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(HeaderEmeraldDeep.copy(alpha = 0.06f), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = HeaderEmeraldDeep,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFrench) {
                                "En raison des observations de la lune, la date Hijri peut varier de 1 à 2 jours selon les pays."
                            } else {
                                "Due to crescent moon sightings, the Hijri date may vary by 1 to 2 days across regions."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Spacer(modifier = Modifier.height(20.dp))

                    Button(
                        onClick = { showAdjustDialog = false },
                        colors = ButtonDefaults.buttonColors(containerColor = HeaderEmeraldDeep),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text(
                            text = if (isFrench) "Confirmer les réglages" else "Confirm settings",
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

/**
 * Pure Kotlin Kuwaiti/tabular civil Gregorian -> Islamic Hijri conversion (API 1+).
 * Returns Triple(hijriYear, hijriMonth1Based, hijriDay).
 */
internal fun gregorianToHijri(year: Int, month1Based: Int, day: Int): Triple<Int, Int, Int> {
    var y = year
    var m = month1Based
    if (m <= 2) {
        y -= 1
        m += 12
    }
    val a = floor(y / 100.0).toInt()
    val b = 2 - a + floor(a / 4.0).toInt()
    val jd = floor(365.25 * (y + 4716)).toInt() +
        floor(30.6001 * (m + 1)).toInt() +
        day + b - 1524

    val l0 = jd - 1948440 + 10632
    val n = floor((l0 - 1) / 10631.0).toInt()
    var l = l0 - 10631 * n + 354
    val j = (floor((10985 - l) / 5316.0).toInt() * floor((50 * l) / 17719.0).toInt()) +
        (floor(l / 5670.0).toInt() * floor((43 * l) / 15238.0).toInt())
    l = l - (floor((30 - j) / 15.0).toInt() * floor((17719 * j) / 50.0).toInt()) -
        (floor(j / 16.0).toInt() * floor((15238 * j) / 43.0).toInt()) + 29
    val hMonth = floor((24 * l) / 709.0).toInt()
    val hDay = l - floor((709 * hMonth) / 24.0).toInt()
    val hYear = 30 * n + j - 30
    return Triple(hYear, hMonth.coerceIn(1, 12), hDay.coerceIn(1, 30))
}

private fun getHijriMonthNames(monthValue: Int, language: String): Pair<String, String> {
    val englishName = when (monthValue) {
        1 -> "Muharram"
        2 -> "Safar"
        3 -> "Rabi' al-Awwal"
        4 -> "Rabi' ath-Thani"
        5 -> "Jumada al-Ula"
        6 -> "Jumada al-Akhirah"
        7 -> "Rajab"
        8 -> "Sha'ban"
        9 -> "Ramadan"
        10 -> "Shawwal"
        11 -> "Dhu al-Qi'dah"
        12 -> "Dhu al-Hijjah"
        else -> "Muharram"
    }

    val frenchName = when (monthValue) {
        1 -> "Mouharram"
        2 -> "Safar"
        3 -> "Rabi' al-awwal"
        4 -> "Rabi' ath-thani"
        5 -> "Joumada al-oula"
        6 -> "Joumada ath-thania"
        7 -> "Rajab"
        8 -> "Chaâbane"
        9 -> "Ramadan"
        10 -> "Shawwal"
        11 -> "Dhou al-qi'da"
        12 -> "Dhou al-hijja"
        else -> "Mouharram"
    }

    val arabicName = when (monthValue) {
        1 -> "المحرّم"
        2 -> "صفر"
        3 -> "ربيع الأول"
        4 -> "ربيع الثاني"
        5 -> "جمادى الأولى"
        6 -> "جمادى الآخرة"
        7 -> "رجب"
        8 -> "شعبان"
        9 -> "رمضان"
        10 -> "شوال"
        11 -> "ذو القعدة"
        12 -> "ذو الحجة"
        else -> "المحرّم"
    }

    val displayPhonetic = if (language.equals("fr", ignoreCase = true)) frenchName else englishName
    return displayPhonetic to arabicName
}
