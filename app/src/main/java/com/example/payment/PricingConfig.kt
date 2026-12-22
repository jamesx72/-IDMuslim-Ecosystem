package com.example.payment

import java.util.Locale

/**
 * Centralized reference pricing synchronized with `functions/pricingConfig.js`.
 * Client display values are informational only — payment amounts and currencies
 * are ALWAYS enforced authoritatively server-side inside Cloud Functions.
 */
object PricingConfig {
    const val CURRENCY_EUR = "EUR"
    const val CURRENCY_USD = "USD"
    val SUPPORTED_CURRENCIES: Set<String> = setOf(CURRENCY_EUR, CURRENCY_USD)

    const val KIND_SUBSCRIPTION_PERIOD = "SUBSCRIPTION_PERIOD"
    const val KIND_WAQF_DONATION = "WAQF_DONATION"
    const val KIND_PDF_UNLOCK = "PDF_UNLOCK"

    private val eurPrices: Map<String, Map<String, Double>> = mapOf(
        "EMERALD" to mapOf("MONTHLY" to 2.99, "ANNUAL" to 29.90),
        "WAQF_PATRON" to mapOf("MONTHLY" to 9.99, "ANNUAL" to 99.00),
        "PDF_UNLOCK" to mapOf("MONTHLY" to 4.99, "ANNUAL" to 4.99)
    )

    private val usdPrices: Map<String, Map<String, Double>> = mapOf(
        "EMERALD" to mapOf("MONTHLY" to 3.29, "ANNUAL" to 32.90),
        "WAQF_PATRON" to mapOf("MONTHLY" to 10.99, "ANNUAL" to 109.00),
        "PDF_UNLOCK" to mapOf("MONTHLY" to 5.49, "ANNUAL" to 5.49)
    )

    fun normalizeCurrency(raw: String?): String? {
        val normalized = raw?.trim()?.uppercase(Locale.ROOT) ?: return null
        return normalized.takeIf { it in SUPPORTED_CURRENCIES }
    }

    fun getReferencePrice(tier: String, billingCycle: String, currency: String = CURRENCY_EUR): Double? {
        val normTier = tier.trim().uppercase(Locale.ROOT)
        val normCycle = billingCycle.trim().uppercase(Locale.ROOT)
        val normCurrency = normalizeCurrency(currency) ?: return null
        val table = if (normCurrency == CURRENCY_USD) usdPrices else eurPrices
        return table[normTier]?.get(normCycle)
    }

    fun formatAmount(amount: Double, currency: String = CURRENCY_EUR): String {
        val normCurrency = normalizeCurrency(currency) ?: CURRENCY_EUR
        val symbol = if (normCurrency == CURRENCY_USD) "$" else "€"
        return String.format(Locale.US, "%.2f %s", amount, symbol)
    }
}
