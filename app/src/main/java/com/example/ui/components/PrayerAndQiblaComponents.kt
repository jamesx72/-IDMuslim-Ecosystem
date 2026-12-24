package com.example.ui.components

import android.hardware.SensorManager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.utils.PrayerLocationSource
import com.example.utils.PrayerScheduleResult
import com.example.utils.PrayerTimeEntry
import com.example.utils.PrayerTimesCalculator
import com.example.utils.PresetCity
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun NextPrayerHeroCard(
    schedule: PrayerScheduleResult,
    nowMillis: Long,
    locationLabel: String,
    locationSource: PrayerLocationSource,
    isLocating: Boolean,
    isFr: Boolean,
    onOpenCityPicker: () -> Unit,
    onRefreshLocation: () -> Unit
) {
    val nextEntry = schedule.entryFor(schedule.nextPrayerKey)
    val remainingMillis = (schedule.nextPrayerTimeMillis - nowMillis).coerceAtLeast(0L)
    val countdownText = PrayerTimesCalculator.formatCountdown(remainingMillis)
    val sourceLabel = when (locationSource) {
        PrayerLocationSource.GPS -> "GPS"
        PrayerLocationSource.LAST_KNOWN -> if (isFr) "Dernière position" else "Last known"
        PrayerLocationSource.MANUAL -> if (isFr) "Ville choisie" else "Selected city"
        PrayerLocationSource.DEFAULT -> if (isFr) "Défaut" else "Default"
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("next_prayer_hero_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primary,
                            MaterialTheme.colorScheme.secondary
                        )
                    )
                )
                .padding(20.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOpenCityPicker)
                            .testTag("prayer_city_chip")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "$locationLabel ($sourceLabel)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onRefreshLocation,
                        modifier = Modifier.testTag("hero_refresh_gps_button")
                    ) {
                        if (isLocating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = if (isFr) "Actualiser GPS" else "Refresh GPS",
                                tint = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }

                Column {
                    Text(
                        text = if (isFr) "PROCHAINE PRIÈRE" else "NEXT PRAYER",
                        style = MaterialTheme.typography.labelSmall,
                        letterSpacing = 1.2.sp,
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = nextEntry?.let { if (isFr) it.labelFr else it.labelEn } ?: "Fajr",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            if (schedule.nextPrayerIsTomorrow) {
                                Text(
                                    text = if (isFr) "Demain" else "Tomorrow",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                                )
                            }
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = nextEntry?.formattedTime ?: "--:--",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Text(
                                text = "-$countdownText",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.92f),
                                modifier = Modifier.testTag("next_prayer_countdown")
                            )
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isFr) schedule.hijriDateFr else schedule.hijriDateEn,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Text(
                            text = if (isFr) schedule.gregorianDateFr else schedule.gregorianDateEn,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
                        )
                    }
                    Surface(
                        color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = PrayerTimesCalculator.methodShortName(schedule.methodId),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PrayerScheduleCard(
    entries: List<PrayerTimeEntry>,
    currentPrayerKey: String?,
    nextPrayerKey: String,
    masterNotificationsEnabled: Boolean,
    alertStates: Map<String, Boolean>,
    isFr: Boolean,
    onTogglePrayerAlert: (String, Boolean) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("prayer_schedule_card"),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            entries.forEachIndexed { index, entry ->
                val isNext = entry.key == nextPrayerKey
                val isCurrent = entry.key == currentPrayerKey
                val alertEnabled = alertStates[entry.key] ?: entry.isFard

                val rowBackground = when {
                    isNext -> MaterialTheme.colorScheme.primaryContainer
                    isCurrent -> MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    else -> MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(rowBackground)
                        .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                        .testTag("prayer_row_${entry.key.lowercase(Locale.ROOT)}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = prayerIcon(entry.key),
                        contentDescription = null,
                        tint = if (isNext) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (isFr) entry.labelFr else entry.labelEn,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (isNext || isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                                color = if (isNext) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                            )
                            if (isNext) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.primary,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = if (isFr) "Suivante" else "Next",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            } else if (isCurrent && entry.isFard) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    color = MaterialTheme.colorScheme.secondary,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = if (isFr) "En cours" else "Current",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = entry.labelAr,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text(
                        text = entry.formattedTime,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (isNext) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (isNext) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                    )

                    if (entry.isFard) {
                        IconButton(
                            onClick = { onTogglePrayerAlert(entry.key, !alertEnabled) },
                            modifier = Modifier.testTag("prayer_alert_toggle_${entry.key.lowercase(Locale.ROOT)}")
                        ) {
                            Icon(
                                imageVector = if (masterNotificationsEnabled && alertEnabled) {
                                    Icons.Default.NotificationsActive
                                } else {
                                    Icons.Default.NotificationsOff
                                },
                                contentDescription = if (isFr) {
                                    "Activer ou désactiver l'alerte ${entry.labelFr}"
                                } else {
                                    "Toggle alert for ${entry.labelEn}"
                                },
                                tint = if (masterNotificationsEnabled && alertEnabled) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                                }
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(48.dp))
                    }
                }

                if (index < entries.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    )
                }
            }
        }
    }
}

private fun prayerIcon(key: String) = when (key) {
    "FAJR" -> Icons.Default.WbTwilight
    "SUNRISE" -> Icons.Default.WbSunny
    "DHUHR" -> Icons.Default.LightMode
    "ASR" -> Icons.Default.BrightnessMedium
    "MAGHRIB" -> Icons.Default.WbTwilight
    "ISHA" -> Icons.Default.NightsStay
    else -> Icons.Default.AccessTime
}

@Composable
fun QiblaCompassPanel(
    azimuth: Float,
    qiblaBearing: Float,
    distanceKm: Double,
    declinationDegrees: Float,
    sensorAccuracy: Int,
    isSensorAvailable: Boolean,
    locationLabel: String,
    locationSource: PrayerLocationSource,
    isFr: Boolean,
    onAlignedChanged: (Boolean) -> Unit
) {
    val animatedAzimuth by animateFloatAsState(
        targetValue = azimuth,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "qiblaAzimuth"
    )
    val rawDiff = ((qiblaBearing - animatedAzimuth + 540f) % 360f) - 180f
    val isAligned = abs(rawDiff) <= 4f
    LaunchedEffect(isAligned) {
        onAlignedChanged(isAligned)
    }

    val primaryColor = MaterialTheme.colorScheme.primary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val errorColor = MaterialTheme.colorScheme.error
    val onSurfaceColor = MaterialTheme.colorScheme.onSurface
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceVariantColor = MaterialTheme.colorScheme.surfaceVariant
    val surfaceColor = MaterialTheme.colorScheme.surface

    val isLowAccuracy = sensorAccuracy == SensorManager.SENSOR_STATUS_UNRELIABLE ||
        sensorAccuracy == SensorManager.SENSOR_STATUS_ACCURACY_LOW

    val accuracyLabel = when (sensorAccuracy) {
        SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> if (isFr) "Précision élevée" else "High accuracy"
        SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> if (isFr) "Précision moyenne" else "Medium accuracy"
        SensorManager.SENSOR_STATUS_ACCURACY_LOW -> if (isFr) "Précision faible" else "Low accuracy"
        else -> if (isFr) "Calibrage requis" else "Calibration needed"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("qibla_compass_panel"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Alignment Status Banner
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (isAligned) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isAligned) Icons.Default.CheckCircle else Icons.Default.Explore,
                    contentDescription = null,
                    tint = if (isAligned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isAligned) {
                            if (isFr) "Aligné avec la Qibla !" else "Aligned with the Qibla!"
                        } else {
                            val turnDir = if (rawDiff > 0) {
                                if (isFr) "à droite" else "right"
                            } else {
                                if (isFr) "à gauche" else "left"
                            }
                            if (isFr) {
                                "Tournez ${abs(rawDiff).toInt()}° $turnDir vers la Kaaba"
                            } else {
                                "Turn ${abs(rawDiff).toInt()}° $turnDir toward the Kaaba"
                            }
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isAligned) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Text(
                        text = if (isFr) {
                            "Qibla : ${qiblaBearing.toInt()}° (Nord vrai) • Cap : ${animatedAzimuth.toInt()}°"
                        } else {
                            "Qibla: ${qiblaBearing.toInt()}° (True North) • Heading: ${animatedAzimuth.toInt()}°"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isAligned) {
                            MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                        }
                    )
                }
            }
        }

        // Compass Dial
        Box(
            modifier = Modifier
                .size(292.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        colors = listOf(surfaceVariantColor.copy(alpha = 0.55f), surfaceColor)
                    )
                )
                .border(
                    width = if (isAligned) 4.dp else 2.dp,
                    color = if (isAligned) primaryColor else outlineColor,
                    shape = CircleShape
                )
                .testTag("qibla_compass_dial"),
            contentAlignment = Alignment.Center
        ) {
            val dialRotation = -animatedAzimuth

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .rotate(dialRotation)
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val radius = size.width / 2f - 20.dp.toPx()

                drawCircle(
                    color = outlineColor.copy(alpha = 0.4f),
                    radius = radius,
                    center = center,
                    style = Stroke(width = 1.5.dp.toPx())
                )

                for (degree in 0 until 360 step 10) {
                    val angleRad = Math.toRadians(degree.toDouble() - 90.0)
                    val isCardinal = degree % 90 == 0
                    val isMajor = degree % 30 == 0
                    val tickLength = when {
                        isCardinal -> 18.dp.toPx()
                        isMajor -> 11.dp.toPx()
                        else -> 5.dp.toPx()
                    }
                    val tickColor = when {
                        degree == 0 -> errorColor
                        isCardinal -> primaryColor
                        else -> onSurfaceColor.copy(alpha = 0.35f)
                    }
                    val strokeWidth = if (isCardinal) 3.dp.toPx() else 1.5.dp.toPx()

                    drawLine(
                        color = tickColor,
                        start = Offset(
                            (center.x + (radius - tickLength) * cos(angleRad)).toFloat(),
                            (center.y + (radius - tickLength) * sin(angleRad)).toFloat()
                        ),
                        end = Offset(
                            (center.x + radius * cos(angleRad)).toFloat(),
                            (center.y + radius * sin(angleRad)).toFloat()
                        ),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                }

                // Kaaba Marker Dot on Dial
                val kaabaRad = Math.toRadians(qiblaBearing.toDouble() - 90.0)
                val kaabaCenter = Offset(
                    (center.x + (radius - 28.dp.toPx()) * cos(kaabaRad)).toFloat(),
                    (center.y + (radius - 28.dp.toPx()) * sin(kaabaRad)).toFloat()
                )
                drawCircle(color = tertiaryColor, radius = 10.dp.toPx(), center = kaabaCenter)
                drawCircle(color = surfaceColor, radius = 4.dp.toPx(), center = kaabaCenter)
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp)
                    .rotate(dialRotation)
            ) {
                Text("N", modifier = Modifier.align(Alignment.TopCenter), fontWeight = FontWeight.Bold, color = errorColor, fontSize = 15.sp)
                Text("S", modifier = Modifier.align(Alignment.BottomCenter), fontWeight = FontWeight.Bold, color = onSurfaceColor, fontSize = 15.sp)
                Text("E", modifier = Modifier.align(Alignment.CenterEnd), fontWeight = FontWeight.Bold, color = onSurfaceColor, fontSize = 15.sp)
                Text(if (isFr) "O" else "W", modifier = Modifier.align(Alignment.CenterStart), fontWeight = FontWeight.Bold, color = onSurfaceColor, fontSize = 15.sp)
            }

            // Fixed Device Heading Indicator
            Icon(
                imageVector = Icons.Default.Navigation,
                contentDescription = null,
                modifier = Modifier
                    .size(30.dp)
                    .align(Alignment.TopCenter)
                    .offset(y = 2.dp),
                tint = if (isAligned) primaryColor else onSurfaceColor.copy(alpha = 0.65f)
            )

            // Rotating Qibla Pointer Needle
            val needleAngle = qiblaBearing - animatedAzimuth
            Canvas(
                modifier = Modifier
                    .size(180.dp)
                    .rotate(needleAngle)
            ) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val northPointer = Path().apply {
                    moveTo(center.x, center.y - 74.dp.toPx())
                    lineTo(center.x - 11.dp.toPx(), center.y)
                    lineTo(center.x + 11.dp.toPx(), center.y)
                    close()
                }
                drawPath(path = northPointer, color = primaryColor)

                val southPointer = Path().apply {
                    moveTo(center.x, center.y + 68.dp.toPx())
                    lineTo(center.x - 11.dp.toPx(), center.y)
                    lineTo(center.x + 11.dp.toPx(), center.y)
                    close()
                }
                drawPath(path = southPointer, color = outlineColor)
            }

            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (isAligned) primaryColor else MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Mosque,
                    contentDescription = "Kaaba",
                    tint = if (isAligned) MaterialTheme.colorScheme.onPrimary else tertiaryColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Metrics
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isFr) "Angle Qibla" else "Qibla Bearing",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = String.format(Locale.US, "%.1f°", qiblaBearing),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Card(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = if (isFr) "Distance Kaaba" else "Distance to Kaaba",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "%,d km".format(distanceKm.toInt()),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.tertiary
                    )
                }
            }
        }

        // Sensor & Location Telemetry Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Place, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "$locationLabel (${locationSource.name})",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (isFr) {
                            "Déclinaison magnétique : %+.1f°".format(declinationDegrees)
                        } else {
                            "Magnetic declination: %+.1f°".format(declinationDegrees)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = accuracyLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isLowAccuracy) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }
            }
        }

        if (!isSensorAvailable || isLowAccuracy) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (!isSensorAvailable) {
                            if (isFr) {
                                "Capteur magnétomètre absent sur cet appareil. L'angle exact (${qiblaBearing.toInt()}°) reste calculé par rapport au Nord vrai."
                            } else {
                                "Magnetometer unavailable on this device. The exact bearing (${qiblaBearing.toInt()}°) is still computed from True North."
                            }
                        } else {
                            if (isFr) {
                                "Interférence magnétique détectée. Déplacez le téléphone en forme de « 8 » pour recalibrer."
                            } else {
                                "Magnetic interference detected. Move your phone in a figure-8 pattern to recalibrate."
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}

@Composable
fun PrayerCityPickerDialog(
    isFr: Boolean,
    selectedCityLabel: String,
    onUseGps: () -> Unit,
    onSelectCity: (PresetCity) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isFr) "Choisir la ville" else "Choose City",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                FilledTonalButton(
                    onClick = {
                        onUseGps()
                        onDismiss()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("city_picker_use_gps")
                ) {
                    Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (isFr) "Utiliser ma position GPS" else "Use my GPS location")
                }
                Spacer(modifier = Modifier.height(10.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(PrayerTimesCalculator.PRESET_CITIES, key = { it.id }) { city ->
                        val isSelected = selectedCityLabel.startsWith(city.name, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    onSelectCity(city)
                                    onDismiss()
                                }
                                .padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text(
                                    text = city.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = city.country,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isSelected) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(if (isFr) "Fermer" else "Close")
            }
        }
    )
}

@Composable
fun PrayerCalculationSettingsDialog(
    selectedMethodId: Int,
    selectedMadhab: String,
    selectedHighLatRule: String,
    isFr: Boolean,
    onSelectMethod: (Int) -> Unit,
    onSelectMadhab: (String) -> Unit,
    onSelectHighLatRule: (String) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (isFr) "Paramètres astronomiques" else "Astronomical Settings",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (isFr) "École juridique (Asr)" else "Juristic Method (Asr)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedMadhab != PrayerTimesCalculator.MADHAB_HANAFI,
                        onClick = { onSelectMadhab(PrayerTimesCalculator.MADHAB_SHAFI) },
                        label = { Text(if (isFr) "Chafi'ite / Maliki" else "Shafi'i / Standard") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("madhab_shafi_chip")
                    )
                    FilterChip(
                        selected = selectedMadhab == PrayerTimesCalculator.MADHAB_HANAFI,
                        onClick = { onSelectMadhab(PrayerTimesCalculator.MADHAB_HANAFI) },
                        label = { Text("Hanafi") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("madhab_hanafi_chip")
                    )
                }

                HorizontalDivider()

                Text(
                    text = if (isFr) "Règle hautes latitudes" else "High-Latitude Rule",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                val highLatOptions = listOf(
                    PrayerTimesCalculator.HIGH_LAT_MIDDLE_OF_NIGHT to (if (isFr) "Milieu de la nuit" else "Middle of Night"),
                    PrayerTimesCalculator.HIGH_LAT_SEVENTH_OF_NIGHT to (if (isFr) "1/7e de la nuit" else "Seventh of Night"),
                    PrayerTimesCalculator.HIGH_LAT_TWILIGHT_ANGLE to (if (isFr) "Angle crépuscule" else "Twilight Angle")
                )
                highLatOptions.forEach { (rule, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectHighLatRule(rule) }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedHighLatRule == rule,
                            onClick = { onSelectHighLatRule(rule) }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(label, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                HorizontalDivider()

                Text(
                    text = if (isFr) "Méthode de calcul" else "Calculation Method",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold
                )
                PrayerTimesCalculator.CALCULATION_METHODS.forEach { option ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onSelectMethod(option.id) }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = selectedMethodId == option.id,
                            onClick = { onSelectMethod(option.id) }
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFr) option.labelFr else option.labelEn,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(if (isFr) "Valider" else "Done")
            }
        }
    )
}
