"use strict";

const {
  getAuthoritativePrice,
  isCompatibleTierAndKind,
  isValidAmountMatch,
  normalizeCurrency,
  normalizeCycle,
  normalizePaymentKind,
  normalizeTier,
} = require("./pricingConfig");

const DEFAULT_PROCESSING_TIMEOUT_MS = 5 * 60 * 1000;
const DEFAULT_MAX_WEBHOOK_RETRIES = 5;
const SYNTHETIC_REF_PREFIXES = Object.freeze([
  "PP-HOSTED-",
  "PP-SDK-",
  "PP-JS-",
  "PAYPAL-NCP-",
  "PAYPAL-SBX-",
  "MOCK-",
  "FAKE-",
  "TEST-",
]);

function isSyntheticPaymentReference(rawRef) {
  const ref = String(rawRef || "").trim().toUpperCase();
  if (!ref) return true;
  return SYNTHETIC_REF_PREFIXES.some((prefix) => ref.startsWith(prefix));
}

/**
 * Pure state machine for webhook event idempotency with stale PROCESSING lock recovery.
 */
function evaluateWebhookClaim(
  existingDoc,
  nowMs = Date.now(),
  timeoutMs = DEFAULT_PROCESSING_TIMEOUT_MS,
  maxRetries = DEFAULT_MAX_WEBHOOK_RETRIES
) {
  if (!existingDoc) {
    return {
      action: "CREATE",
      claimed: true,
      attempts: 1,
      recoveredStale: false,
    };
  }

  const status = String(existingDoc.status || "").toUpperCase();
  const attempts = Number(existingDoc.attempts || 1);

  if (status === "PROCESSED") {
    return {
      action: "SKIP_DUPLICATE",
      claimed: false,
      duplicate: true,
      attempts,
      recoveredStale: false,
    };
  }

  if (status === "PROCESSING") {
    const startedAtMs = Number(
      existingDoc.processingStartedAtMs ||
      existingDoc.receivedAtMs ||
      0
    );
    const isStale = startedAtMs > 0 && (nowMs - startedAtMs) >= timeoutMs;
    if (!isStale) {
      return {
        action: "SKIP_IN_FLIGHT",
        claimed: false,
        duplicate: true,
        attempts,
        recoveredStale: false,
      };
    }
    if (attempts >= maxRetries) {
      return {
        action: "SKIP_RETRY_EXHAUSTED",
        claimed: false,
        retryExhausted: true,
        attempts,
        recoveredStale: true,
      };
    }
    return {
      action: "RECOVER_STALE",
      claimed: true,
      attempts: attempts + 1,
      recoveredStale: true,
    };
  }

  if (status === "FAILED" && attempts < maxRetries) {
    return {
      action: "RETRY_FAILED",
      claimed: true,
      attempts: attempts + 1,
      recoveredStale: false,
    };
  }

  return {
    action: "SKIP_RETRY_EXHAUSTED",
    claimed: false,
    retryExhausted: true,
    attempts,
    recoveredStale: false,
  };
}

/**
 * Pure expiry calculator that guarantees repeated events for the same
 * payment ID never double-extend membership expiry.
 */
function computeIdempotentExtension(
  existingPaymentDoc,
  currentExpiryMs,
  billingCycle,
  nowMs = Date.now(),
  isRenewal = false
) {
  const existingStatus = String(existingPaymentDoc?.status || "").toUpperCase();
  if (existingStatus === "SUCCEEDED" || existingStatus === "COMPLETED") {
    return {
      alreadyApplied: true,
      expiryTimestamp: Number(existingPaymentDoc.expiryTimestamp || currentExpiryMs || nowMs),
    };
  }
  const durationDays = billingCycle === "ANNUAL" ? 365 : 30;
  const current = Number(currentExpiryMs || 0);
  const baseTime = (isRenewal && current > nowMs) ? current : nowMs;
  return {
    alreadyApplied: false,
    expiryTimestamp: baseTime + durationDays * 24 * 60 * 60 * 1000,
  };
}

/**
 * Validates a Stripe `payment_intent.succeeded` object strictly.
 * - Requires explicit metadata.userId (or metadata.uid) — NEVER falls back to email.
 * - Requires explicit paymentKind (SUBSCRIPTION_PERIOD | WAQF_DONATION | PDF_UNLOCK).
 * - Requires explicit tier & billingCycle — NEVER infers tier from amount.
 * - Validates currency (EUR or USD) and exact expected server price.
 * - Always sets autoRenew = false for one-time PaymentIntents.
 */
function validateStripePaymentIntent(paymentIntent) {
  if (!paymentIntent || typeof paymentIntent !== "object") {
    return { valid: false, reason: "INVALID_OBJECT" };
  }
  const meta = paymentIntent.metadata || {};
  const userId = String(meta.userId || meta.uid || "").trim();
  if (!userId) {
    return { valid: false, reason: "MISSING_OWNER_UID" };
  }

  const paymentKind = normalizePaymentKind(meta.paymentKind);
  if (!paymentKind) {
    return { valid: false, reason: "INVALID_OR_MISSING_PAYMENT_KIND" };
  }

  const tier = normalizeTier(meta.tier);
  if (!tier) {
    return { valid: false, reason: "INVALID_OR_MISSING_TIER" };
  }

  const billingCycle = normalizeCycle(meta.billingCycle);
  if (!billingCycle) {
    return { valid: false, reason: "INVALID_OR_MISSING_BILLING_CYCLE" };
  }

  if (!isCompatibleTierAndKind(tier, paymentKind)) {
    return { valid: false, reason: "TIER_PAYMENT_KIND_MISMATCH" };
  }

  const currency = normalizeCurrency(paymentIntent.currency);
  if (!currency) {
    return { valid: false, reason: "UNSUPPORTED_CURRENCY" };
  }

  const expected = getAuthoritativePrice(tier, billingCycle, currency);
  const actualCents = Number(paymentIntent.amount_received || paymentIntent.amount || 0);
  if (!expected || !Number.isFinite(actualCents) || actualCents <= 0) {
    return { valid: false, reason: "INVALID_AMOUNT" };
  }
  if (Math.round(actualCents) !== expected.amountCents) {
    return { valid: false, reason: "AMOUNT_MISMATCH", expected: expected.amountNum, actual: actualCents / 100 };
  }

  const paymentId = String(paymentIntent.id || "").trim();
  if (!paymentId) {
    return { valid: false, reason: "MISSING_PAYMENT_ID" };
  }

  return {
    valid: true,
    paymentId,
    userId,
    customerId: paymentIntent.customer ? String(paymentIntent.customer) : null,
    paymentKind,
    tier,
    billingCycle,
    currency,
    amount: expected.amountNum,
    isRenewal: String(meta.isRenewal || "").toLowerCase() === "true",
    autoRenew: false, // One-time PaymentIntent NEVER enables automatic renewal.
  };
}

/**
 * Validates a Stripe `checkout.session.completed` object strictly.
 */
function validateStripeCheckoutSession(session) {
  if (!session || typeof session !== "object") {
    return { valid: false, reason: "INVALID_OBJECT" };
  }
  if (String(session.payment_status || "").toLowerCase() !== "paid") {
    return { valid: false, reason: "SESSION_NOT_PAID" };
  }
  const meta = session.metadata || {};
  const userId = String(session.client_reference_id || meta.userId || meta.uid || "").trim();
  if (!userId) {
    return { valid: false, reason: "MISSING_OWNER_UID" };
  }
  const paymentKind = normalizePaymentKind(meta.paymentKind);
  if (!paymentKind) {
    return { valid: false, reason: "INVALID_OR_MISSING_PAYMENT_KIND" };
  }
  const tier = normalizeTier(meta.tier);
  if (!tier) {
    return { valid: false, reason: "INVALID_OR_MISSING_TIER" };
  }
  const billingCycle = normalizeCycle(meta.billingCycle);
  if (!billingCycle) {
    return { valid: false, reason: "INVALID_OR_MISSING_BILLING_CYCLE" };
  }
  if (!isCompatibleTierAndKind(tier, paymentKind)) {
    return { valid: false, reason: "TIER_PAYMENT_KIND_MISMATCH" };
  }
  const currency = normalizeCurrency(session.currency);
  if (!currency) {
    return { valid: false, reason: "UNSUPPORTED_CURRENCY" };
  }
  const expected = getAuthoritativePrice(tier, billingCycle, currency);
  const actualCents = Number(session.amount_total || 0);
  if (!expected || !Number.isFinite(actualCents) || Math.round(actualCents) !== expected.amountCents) {
    return { valid: false, reason: "AMOUNT_MISMATCH" };
  }
  const isSubscriptionMode = session.mode === "subscription";
  if (isSubscriptionMode && paymentKind !== "SUBSCRIPTION_PERIOD") {
    return { valid: false, reason: "SUBSCRIPTION_MODE_REQUIRES_SUBSCRIPTION_KIND" };
  }
  const paymentId = String(session.payment_intent || session.invoice || session.id || "").trim();
  if (!paymentId) {
    return { valid: false, reason: "MISSING_PAYMENT_ID" };
  }
  return {
    valid: true,
    paymentId,
    userId,
    customerId: session.customer ? String(session.customer) : null,
    subscriptionId: isSubscriptionMode && session.subscription ? String(session.subscription) : null,
    paymentKind,
    tier,
    billingCycle,
    currency,
    amount: expected.amountNum,
    autoRenew: isSubscriptionMode,
    isRenewal: false,
  };
}

/**
 * Validates a Stripe `invoice.payment_succeeded` object for recurring subscriptions.
 */
function validateStripeInvoicePayment(invoice) {
  if (!invoice || typeof invoice !== "object") {
    return { valid: false, reason: "INVALID_OBJECT" };
  }
  if (invoice.paid === false || String(invoice.status || "").toLowerCase() !== "paid") {
    return { valid: false, reason: "INVOICE_NOT_PAID" };
  }
  const subDetailsMeta = invoice.subscription_details?.metadata || {};
  const lineMeta = invoice.lines?.data?.[0]?.metadata || {};
  const meta = { ...lineMeta, ...subDetailsMeta, ...(invoice.metadata || {}) };

  const userId = String(meta.userId || meta.uid || "").trim();
  if (!userId) {
    return { valid: false, reason: "MISSING_OWNER_UID" };
  }
  const tier = normalizeTier(meta.tier);
  if (!tier || tier === "PDF_UNLOCK") {
    return { valid: false, reason: "INVALID_OR_MISSING_SUBSCRIPTION_TIER" };
  }
  const billingCycle = normalizeCycle(meta.billingCycle);
  if (!billingCycle) {
    return { valid: false, reason: "INVALID_OR_MISSING_BILLING_CYCLE" };
  }
  const currency = normalizeCurrency(invoice.currency);
  if (!currency) {
    return { valid: false, reason: "UNSUPPORTED_CURRENCY" };
  }
  const expected = getAuthoritativePrice(tier, billingCycle, currency);
  const actualCents = Number(invoice.amount_paid || 0);
  if (!expected || Math.round(actualCents) !== expected.amountCents) {
    return { valid: false, reason: "AMOUNT_MISMATCH" };
  }
  const invoiceId = String(invoice.id || "").trim();
  if (!invoiceId) {
    return { valid: false, reason: "MISSING_INVOICE_ID" };
  }
  const periodEndSec = Number(invoice.lines?.data?.[0]?.period?.end || 0);
  return {
    valid: true,
    paymentId: invoiceId,
    userId,
    customerId: invoice.customer ? String(invoice.customer) : null,
    subscriptionId: invoice.subscription ? String(invoice.subscription) : null,
    tier,
    billingCycle,
    currency,
    amount: expected.amountNum,
    periodEndMs: periodEndSec > 0 ? periodEndSec * 1000 : null,
  };
}

/**
 * Parses PayPal `custom_id` strictly as: `uid|tier|billingCycle[|paymentKind[|trackingId]]`.
 * Never uses email as an identifier.
 */
function parsePayPalCustomId(rawCustomId) {
  const raw = String(rawCustomId || "").trim();
  if (!raw) {
    return { userId: "", tierRaw: "", cycleRaw: "", paymentKindRaw: "", trackingId: "" };
  }
  const parts = raw.split("|").map((p) => p.trim());
  return {
    userId: parts[0] || "",
    tierRaw: parts[1] || "",
    cycleRaw: parts[2] || "",
    paymentKindRaw: parts[3] || "",
    trackingId: parts[4] || "",
  };
}

/**
 * Extracts authoritative regular billing cycle price & currency from a PayPal
 * `/v1/billing/plans/{planId}` API response.
 */
function extractPayPalPlanPricing(planData) {
  if (!planData || typeof planData !== "object") return null;
  const cycles = Array.isArray(planData.billing_cycles) ? planData.billing_cycles : [];
  const regular = cycles.find((c) => String(c.tenure_type || "").toUpperCase() === "REGULAR") || cycles[0];
  const fixedPrice = regular?.pricing_scheme?.fixed_price;
  if (!fixedPrice) return null;
  const currency = normalizeCurrency(fixedPrice.currency_code);
  const amountNum = Number(fixedPrice.value);
  if (!currency || !Number.isFinite(amountNum) || amountNum <= 0) return null;
  return {
    planId: String(planData.id || "").trim() || null,
    name: String(planData.name || "").trim() || "Abonnement PayPal",
    description: String(planData.description || "").trim() || "",
    status: String(planData.status || "").toUpperCase() || "UNKNOWN",
    currency,
    amountStr: amountNum.toFixed(2),
    amountNum,
    intervalUnit: String(regular?.frequency?.interval_unit || "YEAR").toUpperCase(),
    intervalCount: Number(regular?.frequency?.interval_count || 1),
  };
}

/**
 * Pure validator/classifier for PayPal webhook events.
 * Key security guarantees:
 * - `BILLING.SUBSCRIPTION.ACTIVATED` NEVER activates a paid membership by itself.
 * - NEVER falls back to email alone for ownership.
 * - Validates `plan_id` against configured PayPal plan IDs whenever configured.
 * - Requires explicit verified payment status (`COMPLETED`) for paid activations.
 * - Uses authoritative `livePlanPricing` when provided for a configured PayPal subscription plan,
 *   otherwise strictly separates EUR and USD reference tables; rejects unconfigured currencies.
 * - Separates `WAQF_DONATION`, `PDF_UNLOCK`, and `SUBSCRIPTION_PERIOD`.
 */
function classifyPayPalWebhookEvent(
  event,
  planIdMap = {},
  livePlanPricing = null,
  resolvedSubscription = null
) {
  if (!event || typeof event !== "object") {
    return { valid: false, action: "REJECT", reason: "INVALID_EVENT" };
  }
  const eventType = String(event.event_type || "").trim().toUpperCase();
  const resource = event.resource || {};
  // Real PayPal Live Subscriptions v1 PAYMENT.SALE.* events send `resource.custom` instead of `resource.custom_id`
  // and frequently omit `resource.plan_id`, providing only `resource.billing_agreement_id`.
  const incomingCustomId = resource.custom_id ||
    resource.custom ||
    resource.purchase_units?.[0]?.custom_id ||
    resource.subscriber?.custom_id ||
    "";
  const resolvedCustomId = String(resolvedSubscription?.customId || "").trim();
  const incomingParsed = parsePayPalCustomId(incomingCustomId);
  const resolvedParsed = parsePayPalCustomId(resolvedCustomId);

  const incomingUid = incomingParsed.userId;
  const resolvedUid = String(resolvedSubscription?.uid || resolvedParsed.userId || "").trim();
  if (incomingUid && resolvedUid && incomingUid !== resolvedUid) {
    return { valid: false, action: "REJECT", eventType, reason: "BILLING_AGREEMENT_OWNER_MISMATCH" };
  }

  const parsed = incomingUid
    ? incomingParsed
    : (resolvedParsed.userId
      ? resolvedParsed
      : { userId: resolvedUid, tierRaw: "", cycleRaw: "", paymentKindRaw: "", trackingId: "" });

  if (!parsed.userId) {
    return { valid: false, action: "REJECT", eventType, reason: "MISSING_OWNER_UID" };
  }

  const incomingPlanId = String(resource.plan_id || "").trim();
  const resolvedPlanId = String(resolvedSubscription?.planId || "").trim();
  if (incomingPlanId && resolvedPlanId && incomingPlanId !== resolvedPlanId) {
    return { valid: false, action: "REJECT", eventType, reason: "PLAN_ID_MISMATCH" };
  }
  const planId = incomingPlanId || resolvedPlanId;
  const planIdEntries = Object.keys(planIdMap || {});
  if (planId && planIdEntries.length > 0 && !planIdMap[planId]) {
    return { valid: false, action: "REJECT", eventType, reason: "UNKNOWN_PAYPAL_PLAN_ID" };
  }
  const mappedPlan = planId && planIdMap[planId] ? planIdMap[planId] : null;
  const subType = mappedPlan?.type || (parsed.tierRaw === "WAQF_PATRON" && parsed.cycleRaw === "ANNUAL" ? "WAQF_ANNUAL" : null);

  if (eventType === "BILLING.SUBSCRIPTION.ACTIVATED") {
    // NEVER grant paid membership on subscription activation alone — wait for verified payment proof.
    return {
      valid: true,
      action: "MARK_ACTIVATED_AWAITING_PAYMENT",
      eventType,
      userId: parsed.userId,
      subscriptionId: String(resource.id || "").trim() || null,
      planId: planId || null,
      subscriptionType: subType,
      trackingId: parsed.trackingId || null,
      nextBillingTime: resource.billing_info?.next_billing_time || null,
    };
  }

  if (
    eventType === "BILLING.SUBSCRIPTION.CANCELLED" ||
    eventType === "BILLING.SUBSCRIPTION.EXPIRED" ||
    eventType === "BILLING.SUBSCRIPTION.SUSPENDED"
  ) {
    return {
      valid: true,
      action: eventType === "BILLING.SUBSCRIPTION.SUSPENDED" ? "SUSPEND_MEMBERSHIP" : "CANCEL_MEMBERSHIP",
      eventType,
      userId: parsed.userId,
      subscriptionId: String(resource.id || resource.billing_agreement_id || "").trim() || null,
      planId: planId || null,
      subscriptionType: subType,
    };
  }

  if (
    eventType === "PAYMENT.SALE.DENIED" ||
    eventType === "PAYMENT.CAPTURE.DENIED" ||
    eventType === "BILLING.SUBSCRIPTION.PAYMENT.FAILED"
  ) {
    return {
      valid: true,
      action: "MARK_PAYMENT_DENIED",
      eventType,
      userId: parsed.userId,
      transactionId: String(resource.id || resource.billing_agreement_id || "").trim() || null,
      subscriptionId: String(resource.billing_agreement_id || resource.id || "").trim() || null,
    };
  }

  if (eventType === "PAYMENT.CAPTURE.REFUNDED" || eventType === "PAYMENT.SALE.REFUNDED") {
    return {
      valid: true,
      action: "MARK_PAYMENT_REFUNDED",
      eventType,
      userId: parsed.userId,
      transactionId: String(resource.id || resource.sale_id || "").trim() || null,
      originalSaleId: String(resource.sale_id || "").trim() || null,
      subscriptionId: String(resource.billing_agreement_id || "").trim() || null,
    };
  }

  if (eventType === "PAYMENT.SALE.COMPLETED" || eventType === "PAYMENT.CAPTURE.COMPLETED") {
    const paymentStatus = String(resource.status || resource.state || "").trim().toUpperCase();
    if (paymentStatus !== "COMPLETED") {
      return { valid: false, action: "REJECT", eventType, reason: "PAYMENT_NOT_COMPLETED" };
    }

    const transactionId = String(resource.id || "").trim();
    if (!transactionId || isSyntheticPaymentReference(transactionId)) {
      return { valid: false, action: "REJECT", eventType, reason: "MISSING_OR_INVALID_TRANSACTION_ID" };
    }

    const tier = mappedPlan ? mappedPlan.tier : normalizeTier(parsed.tierRaw);
    const billingCycle = mappedPlan ? mappedPlan.billingCycle : normalizeCycle(parsed.cycleRaw);
    if (!tier || !billingCycle) {
      return { valid: false, action: "REJECT", eventType, reason: "INVALID_OR_MISSING_TIER_OR_CYCLE" };
    }

    // If both custom_id and plan_id specify tier/cycle, they must agree.
    if (mappedPlan) {
      if (parsed.tierRaw && normalizeTier(parsed.tierRaw) !== mappedPlan.tier) {
        return { valid: false, action: "REJECT", eventType, reason: "PLAN_ID_TIER_MISMATCH" };
      }
      if (parsed.cycleRaw && normalizeCycle(parsed.cycleRaw) !== mappedPlan.billingCycle) {
        return { valid: false, action: "REJECT", eventType, reason: "PLAN_ID_CYCLE_MISMATCH" };
      }
    }

    const isRecurringSale = eventType === "PAYMENT.SALE.COMPLETED";
    if (isRecurringSale && planIdEntries.length > 0 && !mappedPlan) {
      return { valid: false, action: "REJECT", eventType, reason: "MISSING_OR_UNKNOWN_PAYPAL_PLAN_ID" };
    }

    const defaultKind = tier === "PDF_UNLOCK" ? "PDF_UNLOCK" : "SUBSCRIPTION_PERIOD";
    const paymentKind = parsed.paymentKindRaw
      ? normalizePaymentKind(parsed.paymentKindRaw)
      : defaultKind;
    if (!paymentKind || !isCompatibleTierAndKind(tier, paymentKind)) {
      return { valid: false, action: "REJECT", eventType, reason: "TIER_PAYMENT_KIND_MISMATCH" };
    }

    if (isRecurringSale && paymentKind !== "SUBSCRIPTION_PERIOD") {
      return { valid: false, action: "REJECT", eventType, reason: "RECURRING_SALE_REQUIRES_SUBSCRIPTION_KIND" };
    }

    const currency = normalizeCurrency(resource.amount?.currency_code || resource.amount?.currency);
    if (!currency) {
      return { valid: false, action: "REJECT", eventType, reason: "UNSUPPORTED_CURRENCY" };
    }

    // If server fetched authoritative live PayPal plan pricing matching this plan_id, enforce exact match against it.
    const useLivePlanPrice = Boolean(
      livePlanPricing &&
      mappedPlan &&
      (!livePlanPricing.planId || livePlanPricing.planId === planId)
    );
    const amountVal = Number(resource.amount?.value || resource.amount?.total || 0);
    let expectedAmountNum = null;

    if (useLivePlanPrice) {
      if (currency !== livePlanPricing.currency || !isValidAmountMatch(amountVal, livePlanPricing.amountNum)) {
        return { valid: false, action: "REJECT", eventType, reason: "AMOUNT_MISMATCH" };
      }
      expectedAmountNum = livePlanPricing.amountNum;
    } else {
      const expected = getAuthoritativePrice(tier, billingCycle, currency);
      if (!expected || !isValidAmountMatch(amountVal, expected.amountNum)) {
        return { valid: false, action: "REJECT", eventType, reason: "AMOUNT_MISMATCH" };
      }
      expectedAmountNum = expected.amountNum;
    }

    return {
      valid: true,
      action: "APPLY_VERIFIED_PAYMENT",
      eventType,
      userId: parsed.userId,
      transactionId,
      subscriptionId: String(resource.billing_agreement_id || resource.supplementary_data?.related_ids?.order_id || "").trim() || null,
      planId: planId || null,
      subscriptionType: subType,
      trackingId: parsed.trackingId || null,
      tier,
      billingCycle,
      paymentKind,
      currency,
      amount: expectedAmountNum,
      autoRenew: isRecurringSale,
      isRenewal: isRecurringSale,
    };
  }

  return { valid: true, action: "IGNORE_UNHANDLED", eventType };
}

/**
 * Pure server-side verifier for PayPal `/v1/billing/subscriptions/{id}` responses.
 * Guarantees:
 * - Strict authenticated UID ownership (against custom_id AND stored Firestore record).
 * - Strict plan ID match (including expectedPlanId when verifying WAQF_ANNUAL).
 * - Strict custom_id tier/cycle/paymentKind consistency with the mapped plan.
 * - Optional trackingId replay check against custom_id / stored record.
 * - Status ACTIVE is NEVER proof of payment; requires a non-synthetic COMPLETED transaction
 *   whose currency & gross amount match live PayPal plan pricing, with no newer REFUNDED tx.
 * - Handles EXPIRED, CANCELLED (preserving paid period only when membershipExpiry > now),
 *   SUSPENDED, PAYMENT_FAILED, and REFUNDED deterministically.
 */
function evaluatePayPalSubscriptionVerification({
  subscription,
  transactions = [],
  transactionsUnavailable = false,
  planDetails,
  mappedPlan,
  authenticatedUid,
  storedRecord = null,
  expectedPlanId = "",
  expectedTrackingId = "",
  existingPaymentsById = {},
  currentMembershipExpiryMs = 0,
  nowMs = Date.now(),
}) {
  const uid = String(authenticatedUid || "").trim();
  if (!uid) {
    return { ok: false, errorCode: "unauthenticated", reason: "MISSING_AUTH_UID" };
  }
  if (!subscription || typeof subscription !== "object") {
    return { ok: false, errorCode: "invalid-argument", reason: "INVALID_SUBSCRIPTION" };
  }

  const subscriptionId = String(subscription.id || "").trim();
  if (!subscriptionId || isSyntheticPaymentReference(subscriptionId)) {
    return { ok: false, errorCode: "invalid-argument", reason: "INVALID_SUBSCRIPTION_ID" };
  }

  const parsedCustom = parsePayPalCustomId(subscription.custom_id);
  if (!parsedCustom.userId || parsedCustom.userId !== uid) {
    return { ok: false, errorCode: "permission-denied", reason: "OWNER_MISMATCH" };
  }

  const storedUid = String(storedRecord?.uid || "").trim();
  if (storedUid && storedUid !== uid) {
    return { ok: false, errorCode: "permission-denied", reason: "STORED_OWNER_MISMATCH" };
  }

  const planId = String(subscription.plan_id || "").trim();
  const storedPlanId = String(storedRecord?.planId || "").trim();
  if (!planId || !mappedPlan) {
    return { ok: false, errorCode: "failed-precondition", reason: "UNRECOGNIZED_PLAN_ID" };
  }
  if (storedPlanId && storedPlanId !== planId) {
    return { ok: false, errorCode: "failed-precondition", reason: "STORED_PLAN_MISMATCH" };
  }
  const cleanExpectedPlanId = String(expectedPlanId || "").trim();
  if (cleanExpectedPlanId && planId !== cleanExpectedPlanId) {
    return { ok: false, errorCode: "failed-precondition", reason: "EXPECTED_PLAN_MISMATCH" };
  }

  if (parsedCustom.tierRaw && normalizeTier(parsedCustom.tierRaw) !== mappedPlan.tier) {
    return { ok: false, errorCode: "failed-precondition", reason: "PLAN_TIER_MISMATCH" };
  }
  if (parsedCustom.cycleRaw && normalizeCycle(parsedCustom.cycleRaw) !== mappedPlan.billingCycle) {
    return { ok: false, errorCode: "failed-precondition", reason: "PLAN_CYCLE_MISMATCH" };
  }
  if (parsedCustom.paymentKindRaw && normalizePaymentKind(parsedCustom.paymentKindRaw) !== "SUBSCRIPTION_PERIOD") {
    return { ok: false, errorCode: "failed-precondition", reason: "PAYMENT_KIND_MISMATCH" };
  }

  const cleanExpectedTracking = String(expectedTrackingId || "").trim();
  const effectiveTrackingId = parsedCustom.trackingId || String(storedRecord?.trackingId || "").trim();
  if (cleanExpectedTracking && effectiveTrackingId && cleanExpectedTracking !== effectiveTrackingId) {
    return { ok: false, errorCode: "permission-denied", reason: "TRACKING_ID_MISMATCH" };
  }

  if (!planDetails || planDetails.status !== "ACTIVE" || !planDetails.currency || !Number.isFinite(planDetails.amountNum) || planDetails.amountNum <= 0) {
    return { ok: false, errorCode: "failed-precondition", reason: "LIVE_PLAN_UNAVAILABLE" };
  }
  if (planDetails.planId && planDetails.planId !== planId) {
    return { ok: false, errorCode: "failed-precondition", reason: "LIVE_PLAN_ID_MISMATCH" };
  }

  const ppStatus = String(subscription.status || "UNKNOWN").toUpperCase();
  const nextBillingIso = subscription.billing_info?.next_billing_time || null;
  const nextBillingMs = nextBillingIso ? Date.parse(nextBillingIso) : NaN;
  const expiryTimestamp = Number.isFinite(nextBillingMs) ? nextBillingMs : null;

  const txList = Array.isArray(transactions) ? transactions : [];
  const completedTxs = txList
    .filter((t) => String(t?.status || "").toUpperCase() === "COMPLETED" && !isSyntheticPaymentReference(t?.id))
    .sort((a, b) => Date.parse(b.time || 0) - Date.parse(a.time || 0));
  const refundedTxs = txList
    .filter((t) => {
      const st = String(t?.status || "").toUpperCase();
      return st === "REFUNDED" || st === "PARTIALLY_REFUNDED";
    })
    .sort((a, b) => Date.parse(b.time || 0) - Date.parse(a.time || 0));

  const latestCompleted = completedTxs[0] || null;
  const latestRefund = refundedTxs[0] || null;

  let paymentConfirmed = false;
  let candidateTx = null;
  let txAmount = null;
  let txCurrency = null;
  let priceMismatch = false;
  let refunded = false;
  let effectiveStatus = ppStatus === "ACTIVE" ? "ACTIVATED_AWAITING_PAYMENT" : ppStatus;

  if (latestCompleted) {
    const completedId = String(latestCompleted.id).trim();
    const completedTimeMs = Date.parse(latestCompleted.time || 0);
    const refundTimeMs = latestRefund ? Date.parse(latestRefund.time || 0) : NaN;
    const ledgerStatus = String(existingPaymentsById[completedId]?.status || "").toUpperCase();

    const hasNewerOrSameRefund = Boolean(
      ledgerStatus === "REFUNDED" ||
      (latestRefund && (
        String(latestRefund.id || "").trim() === completedId ||
        (Number.isFinite(refundTimeMs) && (!Number.isFinite(completedTimeMs) || refundTimeMs >= completedTimeMs))
      ))
    );

    if (hasNewerOrSameRefund) {
      refunded = true;
      paymentConfirmed = false;
      effectiveStatus = "REFUNDED";
      candidateTx = latestCompleted;
    } else {
      const parsedAmount = Number(latestCompleted.amount_with_breakdown?.gross_amount?.value || 0);
      const parsedCurrency = normalizeCurrency(latestCompleted.amount_with_breakdown?.gross_amount?.currency_code);
      if (
        parsedCurrency &&
        parsedAmount > 0 &&
        parsedCurrency === planDetails.currency &&
        isValidAmountMatch(parsedAmount, planDetails.amountNum)
      ) {
        paymentConfirmed = true;
        candidateTx = latestCompleted;
        txAmount = parsedAmount;
        txCurrency = parsedCurrency;
        if (ppStatus === "ACTIVE") {
          effectiveStatus = "ACTIVE";
        }
      } else {
        priceMismatch = true;
        effectiveStatus = "PAYMENT_MISMATCH";
      }
    }
  } else if (latestRefund) {
    refunded = true;
    effectiveStatus = "REFUNDED";
  }

  // Normalize lifecycle state when PayPal subscription is no longer ACTIVE
  let userAction = "KEEP_PENDING";
  if (ppStatus === "EXPIRED") {
    effectiveStatus = "EXPIRED";
    userAction = "EXPIRE";
  } else if (ppStatus === "CANCELLED") {
    const keepPaidPeriod = Number(currentMembershipExpiryMs || 0) > nowMs && paymentConfirmed && !refunded;
    effectiveStatus = keepPaidPeriod ? "CANCELED_AT_PERIOD_END" : "EXPIRED";
    userAction = keepPaidPeriod ? "CANCEL_AT_PERIOD_END" : "EXPIRE";
  } else if (ppStatus === "SUSPENDED") {
    effectiveStatus = "SUSPENDED";
    userAction = "SUSPEND";
  } else if (refunded) {
    effectiveStatus = "REFUNDED";
    userAction = "REFUND";
  } else if (paymentConfirmed && ppStatus === "ACTIVE") {
    effectiveStatus = "ACTIVE";
    userAction = "APPLY_PAYMENT";
  } else if (priceMismatch) {
    userAction = "REJECT_AMOUNT_OR_CURRENCY";
  }

  return {
    ok: true,
    subscriptionId,
    planId,
    subscriptionType: mappedPlan.type || "WAQF_ANNUAL",
    tier: mappedPlan.tier,
    billingCycle: mappedPlan.billingCycle,
    trackingId: effectiveTrackingId || null,
    paypalStatus: ppStatus,
    effectiveStatus,
    userAction,
    paymentConfirmed,
    refunded,
    priceMismatch,
    transactionsUnavailable: Boolean(transactionsUnavailable),
    transactionId: candidateTx ? String(candidateTx.id).trim() : null,
    txAmount,
    txCurrency,
    planAmount: planDetails.amountNum,
    planCurrency: planDetails.currency,
    expiryTimestamp,
    autoRenew: ppStatus === "ACTIVE" && paymentConfirmed && !refunded,
  };
}

module.exports = {
  DEFAULT_PROCESSING_TIMEOUT_MS,
  DEFAULT_MAX_WEBHOOK_RETRIES,
  SYNTHETIC_REF_PREFIXES,
  isSyntheticPaymentReference,
  evaluateWebhookClaim,
  computeIdempotentExtension,
  validateStripePaymentIntent,
  validateStripeCheckoutSession,
  validateStripeInvoicePayment,
  parsePayPalCustomId,
  extractPayPalPlanPricing,
  classifyPayPalWebhookEvent,
  evaluatePayPalSubscriptionVerification,
};
