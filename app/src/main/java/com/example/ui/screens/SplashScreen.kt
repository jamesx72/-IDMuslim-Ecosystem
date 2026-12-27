package com.example.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.ui.components.IslamicCardPatternBackground
import com.example.ui.theme.BrandEmeraldDeep
import com.example.ui.theme.BrandEmeraldGlow
import com.example.ui.theme.BrandEmeraldMidnight
import com.example.ui.theme.BrandGold
import com.example.ui.theme.BrandGoldBright
import com.example.ui.theme.BrandObsidian
import kotlinx.coroutines.delay

@Composable
fun SplashScreen(onSplashFinished: () -> Unit) {
    val alpha = remember { Animatable(0f) }
    val scale = remember { Animatable(0.75f) }

    LaunchedEffect(Unit) {
        alpha.animateTo(1f, animationSpec = tween(750, easing = FastOutSlowInEasing))
        scale.animateTo(1f, animationSpec = tween(750, easing = FastOutSlowInEasing))
        delay(1300)
        onSplashFinished()
    }

    val previewPainter = if (LocalInspectionMode.current) {
        painterResource(R.drawable.img_idmuslim_logo)
    } else {
        null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        BrandObsidian,
                        BrandEmeraldMidnight,
                        BrandEmeraldDeep.copy(alpha = 0.85f),
                        BrandObsidian
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        // Subtle geometric Rub el Hizb watermark in the background
        IslamicCardPatternBackground(
            themeIndex = 0,
            alphaMultiplier = 0.35f,
            modifier = Modifier
                .fillMaxSize()
                .alpha(alpha.value)
        )

        // Ambient radial emerald & gold halo behind emblem
        Box(
            modifier = Modifier
                .size(280.dp)
                .alpha(alpha.value * 0.45f)
                .background(
                    Brush.radialGradient(
                        colors = listOf(
                            BrandEmeraldGlow.copy(alpha = 0.25f),
                            BrandGold.copy(alpha = 0.10f),
                            BrandObsidian.copy(alpha = 0f)
                        )
                    )
                )
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 32.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = BrandEmeraldDeep,
                border = BorderStroke(2.5.dp, Brush.linearGradient(listOf(BrandGoldBright, BrandGold, BrandEmeraldGlow))),
                shadowElevation = 20.dp,
                modifier = Modifier
                    .size(148.dp)
                    .scale(scale.value)
                    .alpha(alpha.value)
            ) {
                AsyncImage(
                    model = R.drawable.img_idmuslim_logo,
                    contentDescription = "Logo officiel IDMuslim",
                    placeholder = previewPainter,
                    error = previewPainter,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                )
            }
            Spacer(modifier = Modifier.height(28.dp))
            Text(
                text = "IDMuslim",
                style = MaterialTheme.typography.displayMedium.copy(letterSpacing = 1.2.sp),
                fontWeight = FontWeight.Bold,
                color = BrandGoldBright,
                modifier = Modifier.alpha(alpha.value)
            )
            Spacer(modifier = Modifier.height(10.dp))
            HorizontalDivider(
                modifier = Modifier
                    .width(64.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .alpha(alpha.value * 0.85f),
                thickness = 1.5.dp,
                color = BrandGold
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Identité Numérique Globale",
                style = MaterialTheme.typography.bodyLarge.copy(letterSpacing = 0.6.sp),
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.82f),
                modifier = Modifier.alpha(alpha.value)
            )
        }
    }
}
