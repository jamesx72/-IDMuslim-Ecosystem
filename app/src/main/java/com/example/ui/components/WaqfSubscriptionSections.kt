package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VolunteerActivism
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.payment.FirestoreSubscriptionRecord
import com.example.payment.PricingConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun WaqfCurrentStatusCard(
    tier: String,
    status: String,
    billingCycle: String,
    expiryTimestamp: Long,
    autoRenew: Boolean,
    isFrench: Boolean,
    onCancelClick: () -> Unit
) {
    val isPaidActive = (tier.equals("WAQF_PATRON", ignoreCase = true) ||
        tier.equals("EMERALD", ignoreCase = true)) &&
        status.equals("ACTIVE", ignoreCase = true)
    val isWaqf = tier.equals("WAQF_PATRON", ignoreCase = true)

    val renewalText = remember(expiryTimestamp, isFrench) {
        if (expiryTimestamp > 0L) {
            val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
            SimpleDateFormat(if (isFrench) "dd MMMM yyyy" else "MMMM dd, yyyy", locale)
                .format(Date(expiryTimestamp))
        } else {
            null
        }
    }

    val tierLabel = when {
        isWaqf && isFrench -> "Bienfaiteur Waqf"
        isWaqf -> "Waqf Patron"
        tier.equals("EMERALD", ignoreCase = true) && isFrench -> "Émeraude Privilège"
        tier.equals("EMERALD", ignoreCase = true) -> "Emerald Privilege"
        else -> if (isFrench) "Standard (Gratuit)" else "Standard (Free)"
    }

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (isPaidActive) 1.5.dp else 1.dp,
            color = if (isPaidActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("waqf_current_status_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                            )
                        )
                    )
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.16f),
                            modifier = Modifier.size(44.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isWaqf) Icons.Default.VolunteerActivism else Icons.Default.WorkspacePremium,
                                    contentDescription = tierLabel,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                        Column {
                            Text(
                                text = if (isFrench) "ADHÉSION ACTUELLE" else "CURRENT MEMBERSHIP",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f),
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = tierLabel,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isPaidActive) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surface.copy(alpha = 0.2f)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Icon(
                                imageVector = if (isPaidActive) Icons.Default.Verified else Icons.Default.Schedule,
                                contentDescription = null,
                                tint = if (isPaidActive) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = subscriptionStatusLabel(status, isFrench),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isPaidActive) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isPaidActive) {
                                val cycleText = if (billingCycle.equals("ANNUAL", ignoreCase = true)) {
                                    if (isFrench) "Cycle annuel" else "Annual cycle"
                                } else {
                                    if (isFrench) "Cycle mensuel" else "Monthly cycle"
                                }
                                if (renewalText != null) {
                                    "$cycleText • ${if (isFrench) "Échéance" else "Renews"} $renewalText"
                                } else {
                                    cycleText
                                }
                            } else {
                                if (isFrench) {
                                    "Soutenez l'infrastructure Waqf et activez vos avantages vérifiés."
                                } else {
                                    "Support Waqf infrastructure and unlock server-verified benefits."
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (isPaidActive) {
                            Text(
                                text = when {
                                    autoRenew && isFrench -> "Renouvellement automatique géré côté serveur."
                                    autoRenew -> "Automatic renewal managed server-side."
                                    isFrench -> "Renouvellement arrêté à la fin de la période."
                                    else -> "Auto-renewal stopped at period end."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                            )
                        }
                    }
                }

                if (isPaidActive && autoRenew) {
                    OutlinedButton(
                        onClick = onCancelClick,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("waqf_screen_cancel_active_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Cancel,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFrench) "Annuler le renouvellement" else "Cancel auto-renewal",
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BillingCycleToggle(
    selectedCycle: String,
    savingsPercent: Int,
    isFrench: Boolean,
    onSelectCycle: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            listOf("MONTHLY", "ANNUAL").forEach { cycle ->
                val selected = selectedCycle == cycle
                val containerColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "billing_toggle_bg_$cycle"
                )
                val contentColor by animateColorAsState(
                    targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "billing_toggle_fg_$cycle"
                )
                val label = when {
                    cycle == "MONTHLY" && isFrench -> "Mensuel"
                    cycle == "MONTHLY" -> "Monthly"
                    isFrench -> "Annuel"
                    else -> "Annual"
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = containerColor,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Tab) { onSelectCycle(cycle) }
                        .testTag("billing_cycle_${cycle.lowercase(Locale.ROOT)}_tab")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = contentColor
                        )
                        if (cycle == "ANNUAL" && savingsPercent > 0) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f)
                                } else {
                                    MaterialTheme.colorScheme.tertiaryContainer
                                }
                            ) {
                                Text(
                                    text = "-$savingsPercent%",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SubscriptionTierCard(
    tierId: String,
    title: String,
    subtitle: String,
    badge: String?,
    priceText: String,
    cycleSuffix: String,
    perks: List<String>,
    selected: Boolean,
    isCurrent: Boolean,
    isFrench: Boolean,
    onSelect: () -> Unit
) {
    val borderColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "tier_border_$tierId"
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surface,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "tier_bg_$tierId"
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgColor,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
        tonalElevation = if (selected) 3.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(role = Role.RadioButton) { onSelect() }
            .testTag("tier_card_${tierId.lowercase(Locale.ROOT)}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = if (selected) {
                            if (isFrench) "Formule sélectionnée" else "Selected tier"
                        } else {
                            if (isFrench) "Sélectionner cette formule" else "Select this tier"
                        },
                        tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (isCurrent) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.tertiaryContainer
                                ) {
                                    Text(
                                        text = if (isFrench) "ACTIF" else "ACTIVE",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            } else if (badge != null) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = badge,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = priceText,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Black,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = cycleSuffix,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                perks.forEach { perk ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Verified,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = perk,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PayPalOrderCheckoutCard(
    tierLabel: String,
    billingCycleLabel: String,
    formattedPrice: String,
    pendingOrderId: String?,
    isPreparing: Boolean,
    isVerifying: Boolean,
    statusMessage: String?,
    isError: Boolean,
    isFrench: Boolean,
    onStartCheckout: () -> Unit,
    onVerifyOrder: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        tonalElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("paypal_order_checkout_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "$tierLabel • $billingCycleLabel",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isFrench) {
                            "Paiement PayPal sécurisé • Montant vérifié serveur : $formattedPrice"
                        } else {
                            "Secure PayPal checkout • Server-enforced amount: $formattedPrice"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (statusMessage != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Button(
                onClick = onStartCheckout,
                enabled = !isPreparing && !isVerifying,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("paypal_order_pay_button")
            ) {
                if (isPreparing || isVerifying) {
                    CircularProgressIndicator(
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            isVerifying && isFrench -> "Vérification serveur..."
                            isVerifying -> "Verifying..."
                            isFrench -> "Préparation PayPal..."
                            else -> "Preparing PayPal..."
                        },
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.OpenInBrowser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isFrench) "Payer $formattedPrice avec PayPal" else "Pay $formattedPrice with PayPal",
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (!pendingOrderId.isNullOrBlank()) {
                OutlinedButton(
                    onClick = onVerifyOrder,
                    enabled = !isVerifying,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("paypal_order_verify_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isFrench) "Vérifier ma commande PayPal" else "Verify PayPal order",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Text(
                text = if (isFrench) {
                    "La commande est créée et vérifiée côté serveur via Cloud Functions. Aucune activation locale."
                } else {
                    "Orders are created and verified server-side via Cloud Functions. Never activated locally."
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun FirestoreSubscriptionHistorySection(
    records: List<FirestoreSubscriptionRecord>,
    isLoading: Boolean,
    errorMessage: String?,
    isFrench: Boolean,
    onRefresh: () -> Unit,
    hasMore: Boolean = false,
    onLoadMore: () -> Unit = {}
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("firestore_subscription_history_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (isFrench) "Historique vérifié (Firestore)" else "Verified history (Firestore)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    enabled = !isLoading,
                    modifier = Modifier.testTag("refresh_subscription_history_button")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = if (isFrench) "Actualiser l'historique" else "Refresh history",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            when {
                errorMessage != null -> {
                    Text(
                        text = if (isFrench) {
                            "Impossible de charger l'historique serveur pour le moment."
                        } else {
                            "Unable to load server history right now."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                isLoading && records.isEmpty() -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                        Text(
                            text = if (isFrench) "Chargement des reçus..." else "Loading receipts...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                records.isEmpty() -> {
                    Text(
                        text = if (isFrench) {
                            "Aucun abonnement PayPal enregistré sur votre compte Firestore pour le moment."
                        } else {
                            "No PayPal subscriptions recorded on your Firestore account yet."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                else -> {
                    records.forEachIndexed { index, record ->
                        if (index > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                        SubscriptionHistoryRow(record = record, isFrench = isFrench)
                    }
                    if (hasMore) {
                        OutlinedButton(
                            onClick = onLoadMore,
                            enabled = !isLoading,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("load_more_subscriptions_button")
                        ) {
                            Text(
                                text = if (isFrench) "Charger plus d'abonnements" else "Load more subscriptions"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubscriptionHistoryRow(
    record: FirestoreSubscriptionRecord,
    isFrench: Boolean
) {
    val dateText = remember(record.lastVerifiedAt, record.updatedAt, isFrench) {
        val ts = record.lastVerifiedAt ?: record.updatedAt ?: 0L
        if (ts > 0L) {
            val locale = if (isFrench) Locale.FRENCH else Locale.ENGLISH
            SimpleDateFormat(if (isFrench) "dd MMM yyyy, HH:mm" else "MMM dd, yyyy, HH:mm", locale)
                .format(Date(ts))
        } else {
            null
        }
    }
    val displayAmount = remember(record.lastPaymentAmount, record.lastPaymentCurrency, record.amount, record.currency) {
        val amt = record.lastPaymentAmount ?: record.amount
        val cur = record.lastPaymentCurrency ?: record.currency
        if (amt != null && cur != null) PricingConfig.formatAmount(amt, cur) else null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = subscriptionStatusLabel(record.status, isFrench),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = if (record.paymentConfirmed && record.status.equals("ACTIVE", ignoreCase = true)) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                }
            )
            if (displayAmount != null) {
                Text(
                    text = displayAmount,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        Text(
            text = buildString {
                append(record.subscriptionId)
                record.planId?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        record.lastTransactionId?.takeIf { it.isNotBlank() }?.let { txId ->
            Text(
                text = "${if (isFrench) "Transaction" else "Transaction"}: $txId",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (dateText != null) {
            Text(
                text = "${if (isFrench) "Vérifié" else "Verified"}: $dateText",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
            )
        }
    }
}

fun subscriptionStatusLabel(rawStatus: String, isFrench: Boolean): String =
    when (rawStatus.uppercase(Locale.ROOT)) {
        "ACTIVE" -> if (isFrench) "Actif" else "Active"
        "APPROVAL_PENDING" -> if (isFrench) "En attente" else "Pending"
        "ACTIVATED_AWAITING_PAYMENT" -> if (isFrench) "Paiement attendu" else "Awaiting payment"
        "CANCELED_AT_PERIOD_END" -> if (isFrench) "Fin programmée" else "Ending soon"
        "CANCELLED", "CANCELED" -> if (isFrench) "Annulé" else "Canceled"
        "SUSPENDED" -> if (isFrench) "Suspendu" else "Suspended"
        "EXPIRED" -> if (isFrench) "Expiré" else "Expired"
        "REFUNDED" -> if (isFrench) "Remboursé" else "Refunded"
        "PAST_DUE" -> if (isFrench) "En retard" else "Past due"
        "PAYMENT_FAILED", "DENIED" -> if (isFrench) "Échec" else "Failed"
        "PAYMENT_MISMATCH" -> if (isFrench) "Écart montant" else "Mismatch"
        else -> if (isFrench) "Standard" else "Standard"
    }
