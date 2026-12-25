"use strict";

/**
 * Single source of truth for IDMuslim server-side pricing, currencies,
 * payment kinds, and optional PayPal subscription plan ID mappings.
 *
 * Strictly mirrors Android `com.example.payment.PricingConfig`.
 * Never treat EUR values as USD values and never accept unconfigured currencies.
 */

const PRICING_BY_CURRENCY = Object.freeze({
  EUR: Object.freeze({
    EMERALD: Object.freeze({ MONTHLY: "2.99", ANNUAL: "29.90" }),
    WAQF_PATRON: Object.freeze({ MONTHLY: "9.99", ANNUAL: "99.00" }),
    PDF_UNLOCK: Object.freeze({ MONTHLY: "4.99", ANNUAL: "4.99" }),
  }),
  USD: Object.freeze({
    EMERALD: Object.freeze({ MONTHLY: "3.29", ANNUAL: "32.90" }),
    WAQF_PATRON: Object.freeze({ MONTHLY: "10.99", ANNUAL: "109.00" }),
    PDF_UNLOCK: Object.freeze({ MONTHLY: "5.49", ANNUAL: "5.49" }),
  }),
});

const ALLOWED_CURRENCIES = Object.freeze(new Set(Object.keys(PRICING_BY_CURRENCY)));
const VALID_TIERS = Object.freeze(new Set(Object.keys(PRICING_BY_CURRENCY.EUR)));
const VALID_CYCLES = Object.freeze(new Set(["MONTHLY", "ANNUAL"]));
const ALLOWED_PAYMENT_KINDS = Object.freeze(new Set([
  "SUBSCRIPTION_PERIOD",
  "WAQF_DONATION",
  "PDF_UNLOCK",
]));

const DEFAULT_CURRENCY = "EUR";
const MEMBERSHIP_TIERS = Object.freeze(new Set(["EMERALD", "WAQF_PATRON"]));

function normalizeCurrency(currencyRaw) {
  const normalized = String(currencyRaw || "").trim().toUpperCase();
  if (!ALLOWED_CURRENCIES.has(normalized)) {
    return null;
  }
  return normalized;
}

function normalizeTier(tierRaw) {
  const normalized = String(tierRaw || "").trim().toUpperCase();
  if (!VALID_TIERS.has(normalized)) {
    return null;
  }
  return normalized;
}

function normalizeCycle(cycleRaw) {
  const normalized = String(cycleRaw || "").trim().toUpperCase();
  if (!VALID_CYCLES.has(normalized)) {
    return null;
  }
  return normalized;
}

function normalizePaymentKind(kindRaw) {
  const normalized = String(kindRaw || "").trim().toUpperCase();
  if (!ALLOWED_PAYMENT_KINDS.has(normalized)) {
    return null;
  }
  return normalized;
}

/**
 * Returns authoritative server price string (e.g. "29.90") and numeric value,
 * or null if tier/cycle/currency is unsupported.
 */
function getAuthoritativePrice(tierRaw, cycleRaw, currencyRaw = DEFAULT_CURRENCY) {
  const tier = normalizeTier(tierRaw);
  const billingCycle = normalizeCycle(cycleRaw);
  const currency = normalizeCurrency(currencyRaw);
  if (!tier || !billingCycle || !currency) {
    return null;
  }
  const amountStr = PRICING_BY_CURRENCY[currency][tier][billingCycle];
  const amountNum = Number(amountStr);
  const amountCents = Math.round(amountNum * 100);
  return {
    tier,
    billingCycle,
    currency,
    amountStr,
    amountNum,
    amountCents,
  };
}

/**
 * Checks whether a paymentKind is allowed to pair with a given tier.
 * - PDF_UNLOCK paymentKind requires PDF_UNLOCK tier.
 * - WAQF_DONATION paymentKind requires WAQF_PATRON tier (or explicit solidarity donation tier).
 * - SUBSCRIPTION_PERIOD paymentKind requires EMERALD or WAQF_PATRON (never PDF_UNLOCK).
 */
function isCompatibleTierAndKind(tier, paymentKind) {
  if (!tier || !paymentKind) return false;
  if (paymentKind === "PDF_UNLOCK") {
    return tier === "PDF_UNLOCK";
  }
  if (paymentKind === "WAQF_DONATION") {
    return tier === "WAQF_PATRON";
  }
  if (paymentKind === "SUBSCRIPTION_PERIOD") {
    return MEMBERSHIP_TIERS.has(tier);
  }
  return false;
}

function isValidAmountMatch(actualAmountRaw, expectedAmountRaw) {
  const actual = Number(actualAmountRaw);
  const expected = Number(expectedAmountRaw);
  if (!Number.isFinite(actual) || !Number.isFinite(expected) || actual <= 0 || expected <= 0) {
    return false;
  }
  return Math.abs(actual - expected) < 0.01;
}

const WAQF_ANNUAL_PLAN_ID = "P-9AV87381RR863301RNMVOINA";

function isValidConfiguredEnvValue(raw) {
  const val = String(raw || "").trim();
  return Boolean(
    val &&
    !val.startsWith("YOUR_PAYPAL") &&
    !val.toLowerCase().includes("placeholder")
  );
}

const PAYPAL_SUBSCRIPTION_PLAN_META = Object.freeze({
  EMERALD_MONTHLY: Object.freeze({
    envKey: "PAYPAL_PLAN_EMERALD_MONTHLY",
    tier: "EMERALD",
    billingCycle: "MONTHLY",
    type: "EMERALD_MONTHLY",
  }),
  EMERALD_ANNUAL: Object.freeze({
    envKey: "PAYPAL_PLAN_EMERALD_ANNUAL",
    tier: "EMERALD",
    billingCycle: "ANNUAL",
    type: "EMERALD_ANNUAL",
  }),
  WAQF_MONTHLY: Object.freeze({
    envKey: "PAYPAL_PLAN_WAQF_MONTHLY",
    tier: "WAQF_PATRON",
    billingCycle: "MONTHLY",
    type: "WAQF_MONTHLY",
  }),
  WAQF_ANNUAL: Object.freeze({
    envKey: "PAYPAL_PLAN_WAQF_ANNUAL",
    tier: "WAQF_PATRON",
    billingCycle: "ANNUAL",
    type: "WAQF_ANNUAL",
  }),
});

function resolvePayPalPlanIdForType(subscriptionTypeRaw, env = process.env) {
  const normalizedType = String(subscriptionTypeRaw || "").trim().toUpperCase();
  const meta = PAYPAL_SUBSCRIPTION_PLAN_META[normalizedType];
  if (!meta) {
    return null;
  }
  const envVal = String(env[meta.envKey] || "").trim();
  return isValidConfiguredEnvValue(envVal) ? envVal : null;
}

function buildPayPalPlanIdMap(env = process.env) {
  const map = {};
  for (const meta of Object.values(PAYPAL_SUBSCRIPTION_PLAN_META)) {
    const val = String(env[meta.envKey] || "").trim();
    if (isValidConfiguredEnvValue(val)) {
      map[val] = {
        tier: meta.tier,
        billingCycle: meta.billingCycle,
        type: meta.type,
      };
    }
  }
  return map;
}

module.exports = {
  PRICING_BY_CURRENCY,
  ALLOWED_CURRENCIES,
  VALID_TIERS,
  VALID_CYCLES,
  ALLOWED_PAYMENT_KINDS,
  MEMBERSHIP_TIERS,
  DEFAULT_CURRENCY,
  WAQF_ANNUAL_PLAN_ID,
  PAYPAL_SUBSCRIPTION_PLAN_META,
  normalizeCurrency,
  normalizeTier,
  normalizeCycle,
  normalizePaymentKind,
  getAuthoritativePrice,
  isCompatibleTierAndKind,
  isValidAmountMatch,
  resolvePayPalPlanIdForType,
  buildPayPalPlanIdMap,
};
