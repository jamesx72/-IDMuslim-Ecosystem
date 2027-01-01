"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const {
  getAuthoritativePrice,
  isCompatibleTierAndKind,
  buildPayPalPlanIdMap,
} = require("../pricingConfig");
const {
  DEFAULT_PROCESSING_TIMEOUT_MS,
  evaluateWebhookClaim,
  computeIdempotentExtension,
  validateStripePaymentIntent,
  validateStripeCheckoutSession,
  validateStripeInvoicePayment,
  classifyPayPalWebhookEvent,
} = require("../paymentLogic");

// 1. Pricing & Currency Harmonization
test("Pricing config separates EUR and USD and rejects unconfigured currencies", () => {
  assert.equal(getAuthoritativePrice("EMERALD", "MONTHLY", "EUR").amountStr, "2.99");
  assert.equal(getAuthoritativePrice("EMERALD", "ANNUAL", "EUR").amountStr, "29.90");
  assert.equal(getAuthoritativePrice("WAQF_PATRON", "MONTHLY", "EUR").amountStr, "9.99");
  assert.equal(getAuthoritativePrice("WAQF_PATRON", "ANNUAL", "EUR").amountStr, "99.00");
  assert.equal(getAuthoritativePrice("PDF_UNLOCK", "ANNUAL", "EUR").amountStr, "4.99");

  assert.equal(getAuthoritativePrice("EMERALD", "MONTHLY", "USD").amountStr, "3.29");
  assert.equal(getAuthoritativePrice("EMERALD", "ANNUAL", "USD").amountStr, "32.90");
  assert.equal(getAuthoritativePrice("WAQF_PATRON", "ANNUAL", "USD").amountStr, "109.00");
  assert.equal(getAuthoritativePrice("PDF_UNLOCK", "MONTHLY", "USD").amountStr, "5.49");

  assert.equal(getAuthoritativePrice("EMERALD", "MONTHLY", "GBP"), null);
  assert.equal(getAuthoritativePrice("EMERALD", "MONTHLY", "CAD"), null);
  assert.equal(getAuthoritativePrice("EMERALD", "WEEKLY", "EUR"), null);
  assert.equal(getAuthoritativePrice("UNKNOWN", "ANNUAL", "EUR"), null);
});

// 2. Stripe Negative & Positive Tests
test("Stripe rejects wrong amount", () => {
  const res = validateStripePaymentIntent({
    id: "pi_wrong_amt",
    amount: 299, // 2.99 EUR instead of 29.90 EUR
    currency: "eur",
    metadata: {
      userId: "uid_123",
      paymentKind: "SUBSCRIPTION_PERIOD",
      tier: "EMERALD",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(res.valid, false);
  assert.equal(res.reason, "AMOUNT_MISMATCH");
});

test("Stripe rejects EUR price submitted as USD and unconfigured currency", () => {
  const eurAsUsd = validateStripePaymentIntent({
    id: "pi_eur_as_usd",
    amount: 2990, // EUR price mistakenly charged in USD (expected 3290)
    currency: "usd",
    metadata: {
      userId: "uid_123",
      paymentKind: "SUBSCRIPTION_PERIOD",
      tier: "EMERALD",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(eurAsUsd.valid, false);
  assert.equal(eurAsUsd.reason, "AMOUNT_MISMATCH");

  const gbp = validateStripePaymentIntent({
    id: "pi_gbp",
    amount: 2990,
    currency: "gbp",
    metadata: {
      userId: "uid_123",
      paymentKind: "SUBSCRIPTION_PERIOD",
      tier: "EMERALD",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(gbp.valid, false);
  assert.equal(gbp.reason, "UNSUPPORTED_CURRENCY");
});

test("Stripe rejects missing owner UID even when email is present", () => {
  const res = validateStripePaymentIntent({
    id: "pi_email_only",
    amount: 2990,
    currency: "eur",
    receipt_email: "victim@example.com",
    metadata: {
      email: "victim@example.com",
      paymentKind: "SUBSCRIPTION_PERIOD",
      tier: "EMERALD",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(res.valid, false);
  assert.equal(res.reason, "MISSING_OWNER_UID");
});

test("Stripe rejects missing tier (no amount-based inference allowed)", () => {
  const res = validateStripePaymentIntent({
    id: "pi_no_tier",
    amount: 9900,
    currency: "eur",
    metadata: {
      userId: "uid_123",
      paymentKind: "SUBSCRIPTION_PERIOD",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(res.valid, false);
  assert.equal(res.reason, "INVALID_OR_MISSING_TIER");
});

test("Stripe one-time PaymentIntent NEVER enables auto-renewal", () => {
  const res = validateStripePaymentIntent({
    id: "pi_valid_once",
    amount: 2990,
    currency: "eur",
    metadata: {
      userId: "uid_123",
      paymentKind: "SUBSCRIPTION_PERIOD",
      tier: "EMERALD",
      billingCycle: "ANNUAL",
      isRenewal: "true",
    },
  });
  assert.equal(res.valid, true);
  assert.equal(res.autoRenew, false);
  assert.equal(res.paymentKind, "SUBSCRIPTION_PERIOD");
});

test("Stripe separates WAQF_DONATION, PDF_UNLOCK, and SUBSCRIPTION_PERIOD", () => {
  assert.equal(isCompatibleTierAndKind("PDF_UNLOCK", "SUBSCRIPTION_PERIOD"), false);
  assert.equal(isCompatibleTierAndKind("EMERALD", "PDF_UNLOCK"), false);
  assert.equal(isCompatibleTierAndKind("EMERALD", "WAQF_DONATION"), false);
  assert.equal(isCompatibleTierAndKind("WAQF_PATRON", "WAQF_DONATION"), true);
  assert.equal(isCompatibleTierAndKind("PDF_UNLOCK", "PDF_UNLOCK"), true);

  const badPdf = validateStripePaymentIntent({
    id: "pi_pdf_as_sub",
    amount: 499,
    currency: "eur",
    metadata: {
      userId: "uid_123",
      paymentKind: "SUBSCRIPTION_PERIOD",
      tier: "PDF_UNLOCK",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(badPdf.valid, false);
  assert.equal(badPdf.reason, "TIER_PAYMENT_KIND_MISMATCH");

  const validWaqf = validateStripePaymentIntent({
    id: "pi_waqf",
    amount: 9900,
    currency: "eur",
    metadata: {
      userId: "uid_123",
      paymentKind: "WAQF_DONATION",
      tier: "WAQF_PATRON",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(validWaqf.valid, true);
  assert.equal(validWaqf.paymentKind, "WAQF_DONATION");
  assert.equal(validWaqf.autoRenew, false);

  const badSubCheckout = validateStripeCheckoutSession({
    id: "cs_waqf_sub",
    payment_status: "paid",
    mode: "subscription",
    amount_total: 9900,
    currency: "eur",
    client_reference_id: "uid_123",
    metadata: {
      paymentKind: "WAQF_DONATION",
      tier: "WAQF_PATRON",
      billingCycle: "ANNUAL",
    },
  });
  assert.equal(badSubCheckout.valid, false);
  assert.equal(badSubCheckout.reason, "SUBSCRIPTION_MODE_REQUIRES_SUBSCRIPTION_KIND");
});

test("Stripe recurring invoice requires paid status, owner UID, and exact price", () => {
  const unpaid = validateStripeInvoicePayment({
    id: "in_unpaid",
    status: "open",
    paid: false,
    amount_paid: 299,
    currency: "eur",
    metadata: { userId: "uid_123", tier: "EMERALD", billingCycle: "MONTHLY" },
  });
  assert.equal(unpaid.valid, false);
  assert.equal(unpaid.reason, "INVOICE_NOT_PAID");

  const valid = validateStripeInvoicePayment({
    id: "in_paid",
    status: "paid",
    paid: true,
    amount_paid: 299,
    currency: "eur",
    customer: "cus_123",
    subscription: "sub_123",
    metadata: { userId: "uid_123", tier: "EMERALD", billingCycle: "MONTHLY" },
    lines: { data: [{ period: { end: 1800000000 } }] },
  });
  assert.equal(valid.valid, true);
  assert.equal(valid.amount, 2.99);
  assert.equal(valid.periodEndMs, 1800000000000);
});

// 3. PayPal Negative & Positive Tests
const testPlanMap = buildPayPalPlanIdMap({
  PAYPAL_PLAN_EMERALD_MONTHLY: "P-EMERALD-M",
  PAYPAL_PLAN_EMERALD_ANNUAL: "P-EMERALD-A",
  PAYPAL_PLAN_WAQF_ANNUAL: "P-WAQF-A",
});

test("PayPal BILLING.SUBSCRIPTION.ACTIVATED does NOT activate paid membership alone", () => {
  const res = classifyPayPalWebhookEvent({
    id: "WH-ACT-1",
    event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
    resource: {
      id: "I-SUB-123",
      plan_id: "P-EMERALD-A",
      custom_id: "uid_123|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD",
    },
  }, testPlanMap);
  assert.equal(res.valid, true);
  assert.equal(res.action, "MARK_ACTIVATED_AWAITING_PAYMENT");
  assert.notEqual(res.action, "APPLY_VERIFIED_PAYMENT");
});

test("PayPal rejects email-only ownership without UID", () => {
  const res = classifyPayPalWebhookEvent({
    id: "WH-EMAIL-ONLY",
    event_type: "PAYMENT.CAPTURE.COMPLETED",
    resource: {
      id: "CAP-1",
      status: "COMPLETED",
      payer: { email_address: "victim@example.com" },
      amount: { currency_code: "EUR", value: "29.90" },
    },
  }, testPlanMap);
  assert.equal(res.valid, false);
  assert.equal(res.reason, "MISSING_OWNER_UID");
});

test("PayPal rejects unknown plan_id, wrong amount, wrong currency, and pending payment", () => {
  const unknownPlan = classifyPayPalWebhookEvent({
    id: "WH-BAD-PLAN",
    event_type: "PAYMENT.SALE.COMPLETED",
    resource: {
      id: "SALE-1",
      state: "COMPLETED",
      plan_id: "P-ROGUE-PLAN",
      custom_id: "uid_123|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "EUR", value: "29.90" },
    },
  }, testPlanMap);
  assert.equal(unknownPlan.valid, false);
  assert.equal(unknownPlan.reason, "UNKNOWN_PAYPAL_PLAN_ID");

  const wrongAmount = classifyPayPalWebhookEvent({
    id: "WH-BAD-AMT",
    event_type: "PAYMENT.CAPTURE.COMPLETED",
    resource: {
      id: "CAP-2",
      status: "COMPLETED",
      custom_id: "uid_123|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "EUR", value: "1.00" },
    },
  }, testPlanMap);
  assert.equal(wrongAmount.valid, false);
  assert.equal(wrongAmount.reason, "AMOUNT_MISMATCH");

  const eurAsUsd = classifyPayPalWebhookEvent({
    id: "WH-EUR-AS-USD",
    event_type: "PAYMENT.CAPTURE.COMPLETED",
    resource: {
      id: "CAP-3",
      status: "COMPLETED",
      custom_id: "uid_123|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "USD", value: "29.90" },
    },
  }, testPlanMap);
  assert.equal(eurAsUsd.valid, false);
  assert.equal(eurAsUsd.reason, "AMOUNT_MISMATCH");

  const pendingCap = classifyPayPalWebhookEvent({
    id: "WH-PENDING",
    event_type: "PAYMENT.CAPTURE.COMPLETED",
    resource: {
      id: "CAP-4",
      status: "PENDING",
      custom_id: "uid_123|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "EUR", value: "29.90" },
    },
  }, testPlanMap);
  assert.equal(pendingCap.valid, false);
  assert.equal(pendingCap.reason, "PAYMENT_NOT_COMPLETED");
});

test("PayPal handles refund, cancellation, suspension, and denied events", () => {
  const refund = classifyPayPalWebhookEvent({
    id: "WH-REF-1",
    event_type: "PAYMENT.CAPTURE.REFUNDED",
    resource: { id: "REF-1", custom_id: "uid_123|EMERALD|ANNUAL" },
  }, testPlanMap);
  assert.equal(refund.valid, true);
  assert.equal(refund.action, "MARK_PAYMENT_REFUNDED");

  const cancel = classifyPayPalWebhookEvent({
    id: "WH-CAN-1",
    event_type: "BILLING.SUBSCRIPTION.CANCELLED",
    resource: { id: "I-SUB-1", custom_id: "uid_123|EMERALD|ANNUAL" },
  }, testPlanMap);
  assert.equal(cancel.valid, true);
  assert.equal(cancel.action, "CANCEL_MEMBERSHIP");

  const suspend = classifyPayPalWebhookEvent({
    id: "WH-SUS-1",
    event_type: "BILLING.SUBSCRIPTION.SUSPENDED",
    resource: { id: "I-SUB-1", custom_id: "uid_123|EMERALD|ANNUAL" },
  }, testPlanMap);
  assert.equal(suspend.valid, true);
  assert.equal(suspend.action, "SUSPEND_MEMBERSHIP");

  const denied = classifyPayPalWebhookEvent({
    id: "WH-DEN-1",
    event_type: "PAYMENT.SALE.DENIED",
    resource: { id: "SALE-DEN", custom_id: "uid_123|EMERALD|MONTHLY" },
  }, testPlanMap);
  assert.equal(denied.valid, true);
  assert.equal(denied.action, "MARK_PAYMENT_DENIED");
});

test("PayPal valid verified USD capture disables autoRenew while verified recurring sale enables it", () => {
  const oneTime = classifyPayPalWebhookEvent({
    id: "WH-CAP-USD",
    event_type: "PAYMENT.CAPTURE.COMPLETED",
    resource: {
      id: "CAP-USD-1",
      status: "COMPLETED",
      custom_id: "uid_123|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "USD", value: "32.90" },
    },
  }, testPlanMap);
  assert.equal(oneTime.valid, true);
  assert.equal(oneTime.action, "APPLY_VERIFIED_PAYMENT");
  assert.equal(oneTime.autoRenew, false);
  assert.equal(oneTime.currency, "USD");

  const recurring = classifyPayPalWebhookEvent({
    id: "WH-SALE-EUR",
    event_type: "PAYMENT.SALE.COMPLETED",
    resource: {
      id: "SALE-EUR-1",
      state: "COMPLETED",
      plan_id: "P-EMERALD-M",
      custom_id: "uid_123|EMERALD|MONTHLY|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "EUR", value: "2.99" },
    },
  }, testPlanMap);
  assert.equal(recurring.valid, true);
  assert.equal(recurring.action, "APPLY_VERIFIED_PAYMENT");
  assert.equal(recurring.autoRenew, true);
});

// 4. Idempotency & Stale Lock Recovery Tests
test("Webhook idempotency blocks duplicates and recovers stale PROCESSING locks", () => {
  const t0 = 1_700_000_000_000;
  assert.equal(evaluateWebhookClaim(null, t0).action, "CREATE");
  assert.equal(evaluateWebhookClaim({ status: "PROCESSED", attempts: 1 }, t0).claimed, false);
  assert.equal(evaluateWebhookClaim({ status: "PROCESSING", attempts: 1, processingStartedAtMs: t0 - 10_000 }, t0).action, "SKIP_IN_FLIGHT");

  const stale = evaluateWebhookClaim({
    status: "PROCESSING",
    attempts: 1,
    processingStartedAtMs: t0 - DEFAULT_PROCESSING_TIMEOUT_MS - 1_000,
  }, t0);
  assert.equal(stale.claimed, true);
  assert.equal(stale.action, "RECOVER_STALE");
  assert.equal(stale.attempts, 2);

  const exhausted = evaluateWebhookClaim({
    status: "PROCESSING",
    attempts: 5,
    processingStartedAtMs: t0 - DEFAULT_PROCESSING_TIMEOUT_MS - 1_000,
  }, t0);
  assert.equal(exhausted.claimed, false);
  assert.equal(exhausted.retryExhausted, true);
});

test("Repeated payment event never double-extends membership expiry", () => {
  const now = 1_700_000_000_000;
  const first = computeIdempotentExtension(null, now, "MONTHLY", now, false);
  assert.equal(first.alreadyApplied, false);
  const second = computeIdempotentExtension(
    { status: "COMPLETED", expiryTimestamp: first.expiryTimestamp },
    first.expiryTimestamp,
    "MONTHLY",
    now + 5_000,
    true
  );
  assert.equal(second.alreadyApplied, true);
  assert.equal(second.expiryTimestamp, first.expiryTimestamp);
});

// 5. Static Security Assertions on index.js (webhook signature gates) & firestore.rules
test("Webhook handlers enforce signature verification and zero email-based lookup", () => {
  const indexJs = fs.readFileSync(path.join(__dirname, "..", "index.js"), "utf8");
  assert.ok(indexJs.includes("stripeClient.webhooks.constructEvent"));
  assert.ok(indexJs.includes("verifyPayPalWebhookSignature(req)"));
  assert.equal(indexJs.includes('.where("email", "=="'), false);
  assert.equal(indexJs.includes("amount > 5000"), false);
  assert.equal(indexJs.includes("amount_total > 5000"), false);
});

test("Firestore rules block client tampering of financial fields on create and update", () => {
  const rules = fs.readFileSync(path.join(__dirname, "..", "..", "firestore.rules"), "utf8");
  assert.ok(rules.includes("match /payments/{paymentId}"));
  assert.ok(rules.includes("match /subscriptions/{subId}"));
  assert.ok(rules.includes("match /paypal_subscriptions/{subId}"));
  assert.ok(rules.includes("match /waqf_donations/{donationId}"));
  assert.ok(rules.includes("allow create, update, delete: if false;"));
  assert.ok(rules.includes("'membershipAutoRenew'"));
  assert.ok(rules.includes("'paypalSubscriptionStatus'"));
  assert.ok(rules.includes("affectedKeys().hasOnly(['status', 'updatedAt', 'canceledAt'])"));
  assert.ok(rules.includes("match /stripe_events/{eventId}"));
  assert.ok(rules.includes("match /webhook_logs/{logId}"));
});

// 6. PayPal Live Waqf Annual Subscription (P-9AV87381RR863301RNMVOINA)
test("Waqf Annual plan ID requires explicit PAYPAL_PLAN_WAQF_ANNUAL with zero silent fallback", () => {
  const { WAQF_ANNUAL_PLAN_ID, resolvePayPalPlanIdForType } = require("../pricingConfig");
  assert.equal(WAQF_ANNUAL_PLAN_ID, "P-9AV87381RR863301RNMVOINA");
  // Missing or placeholder env var must fail closed (return null / empty map).
  assert.equal(resolvePayPalPlanIdForType("WAQF_ANNUAL", {}), null);
  assert.equal(resolvePayPalPlanIdForType("WAQF_ANNUAL", { PAYPAL_PLAN_WAQF_ANNUAL: "YOUR_PAYPAL_PLAN_ID" }), null);
  assert.equal(Object.keys(buildPayPalPlanIdMap({})).length, 0);

  const explicitEnv = { PAYPAL_PLAN_WAQF_ANNUAL: "P-9AV87381RR863301RNMVOINA" };
  assert.equal(resolvePayPalPlanIdForType("WAQF_ANNUAL", explicitEnv), "P-9AV87381RR863301RNMVOINA");
  const explicitMap = buildPayPalPlanIdMap(explicitEnv);
  assert.equal(explicitMap["P-9AV87381RR863301RNMVOINA"].tier, "WAQF_PATRON");
  assert.equal(explicitMap["P-9AV87381RR863301RNMVOINA"].billingCycle, "ANNUAL");
  assert.equal(explicitMap["P-9AV87381RR863301RNMVOINA"].type, "WAQF_ANNUAL");
});

test("extractPayPalPlanPricing parses live PayPal billing cycle cleanly", () => {
  const { extractPayPalPlanPricing } = require("../paymentLogic");
  const parsed = extractPayPalPlanPricing({
    id: "P-9AV87381RR863301RNMVOINA",
    name: "Waqf Patron Annuel",
    status: "ACTIVE",
    billing_cycles: [
      {
        tenure_type: "REGULAR",
        frequency: { interval_unit: "YEAR", interval_count: 1 },
        pricing_scheme: { fixed_price: { value: "120.00", currency_code: "EUR" } },
      },
    ],
  });
  assert.equal(parsed.planId, "P-9AV87381RR863301RNMVOINA");
  assert.equal(parsed.currency, "EUR");
  assert.equal(parsed.amountNum, 120);
  assert.equal(parsed.intervalUnit, "YEAR");
  assert.equal(parsed.status, "ACTIVE");
});

test("Waqf Annual webhook lifecycle validates against live plan pricing and rejects tampering", () => {
  const { extractPayPalPlanPricing } = require("../paymentLogic");
  const planMap = buildPayPalPlanIdMap({ PAYPAL_PLAN_WAQF_ANNUAL: "P-9AV87381RR863301RNMVOINA" });
  const livePricing = extractPayPalPlanPricing({
    id: "P-9AV87381RR863301RNMVOINA",
    status: "ACTIVE",
    billing_cycles: [
      {
        tenure_type: "REGULAR",
        frequency: { interval_unit: "YEAR", interval_count: 1 },
        pricing_scheme: { fixed_price: { value: "120.00", currency_code: "EUR" } },
      },
    ],
  });

  const activated = classifyPayPalWebhookEvent({
    id: "WH-WAQF-ACT",
    event_type: "BILLING.SUBSCRIPTION.ACTIVATED",
    resource: {
      id: "I-WAQF-001",
      plan_id: "P-9AV87381RR863301RNMVOINA",
      custom_id: "uid_waqf|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-TRACK-1",
      billing_info: { next_billing_time: "2027-12-22T12:00:00Z" },
    },
  }, planMap, livePricing);
  assert.equal(activated.valid, true);
  assert.equal(activated.action, "MARK_ACTIVATED_AWAITING_PAYMENT");
  assert.equal(activated.subscriptionType, "WAQF_ANNUAL");
  assert.equal(activated.trackingId, "WAQF-TRACK-1");

  const validSale = classifyPayPalWebhookEvent({
    id: "WH-WAQF-SALE",
    event_type: "PAYMENT.SALE.COMPLETED",
    resource: {
      id: "SALE-WAQF-1",
      state: "COMPLETED",
      billing_agreement_id: "I-WAQF-001",
      plan_id: "P-9AV87381RR863301RNMVOINA",
      custom_id: "uid_waqf|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-TRACK-1",
      amount: { currency: "EUR", total: "120.00" },
    },
  }, planMap, livePricing);
  assert.equal(validSale.valid, true);
  assert.equal(validSale.action, "APPLY_VERIFIED_PAYMENT");
  assert.equal(validSale.amount, 120);
  assert.equal(validSale.autoRenew, true);

  const tamperedSale = classifyPayPalWebhookEvent({
    id: "WH-WAQF-TAMPER",
    event_type: "PAYMENT.SALE.COMPLETED",
    resource: {
      id: "SALE-WAQF-BAD",
      state: "COMPLETED",
      billing_agreement_id: "I-WAQF-001",
      plan_id: "P-9AV87381RR863301RNMVOINA",
      custom_id: "uid_waqf|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-TRACK-1",
      amount: { currency: "EUR", total: "99.00" },
    },
  }, planMap, livePricing);
  assert.equal(tamperedSale.valid, false);
  assert.equal(tamperedSale.reason, "AMOUNT_MISMATCH");

  const expired = classifyPayPalWebhookEvent({
    id: "WH-WAQF-EXP",
    event_type: "BILLING.SUBSCRIPTION.EXPIRED",
    resource: {
      id: "I-WAQF-001",
      plan_id: "P-9AV87381RR863301RNMVOINA",
      custom_id: "uid_waqf|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-TRACK-1",
    },
  }, planMap, livePricing);
  assert.equal(expired.valid, true);
  assert.equal(expired.action, "CANCEL_MEMBERSHIP");
});

test("Cloud Functions expose secure Waqf subscription and order verification endpoints without exposing secrets", () => {
  const indexJs = fs.readFileSync(path.join(__dirname, "..", "index.js"), "utf8");
  assert.ok(indexJs.includes("exports.getPayPalPlanDetails"));
  assert.ok(indexJs.includes("exports.createPayPalSubscription"));
  assert.ok(indexJs.includes("exports.verifyPayPalSubscription"));
  assert.ok(indexJs.includes("exports.verifyPayPalOrder"));
  assert.ok(indexJs.includes("isSyntheticPaymentReference"));
  assert.ok(indexJs.includes("/v1/billing/subscriptions"));
  assert.ok(indexJs.includes("/cancel"));
  assert.ok(indexJs.includes("resolveSubscriptionContextFromBillingAgreement"));
  assert.equal(indexJs.includes("WAQF_ANNUAL_PLAN_ID"), false);
});

test("Real PayPal Live v1 PAYMENT.SALE.COMPLETED parses resource.custom and resolves omitted plan_id", () => {
  const { extractPayPalPlanPricing } = require("../paymentLogic");
  const planMap = buildPayPalPlanIdMap({ PAYPAL_PLAN_WAQF_ANNUAL: "P-9AV87381RR863301RNMVOINA" });
  const livePricing = extractPayPalPlanPricing({
    id: "P-9AV87381RR863301RNMVOINA",
    status: "ACTIVE",
    billing_cycles: [
      {
        tenure_type: "REGULAR",
        frequency: { interval_unit: "YEAR", interval_count: 1 },
        pricing_scheme: { fixed_price: { value: "120.00", currency_code: "EUR" } },
      },
    ],
  });

  // Real PayPal Live v1 Sale event: uses `resource.custom` and omits `resource.plan_id`.
  const sale = classifyPayPalWebhookEvent(
    {
      id: "WH-LIVE-SALE-V1",
      event_type: "PAYMENT.SALE.COMPLETED",
      resource: {
        id: "80M-LIVE-SALE-1",
        state: "completed",
        billing_agreement_id: "I-LIVE-SUB-99",
        custom: "uid_live|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-LIVE-1",
        amount: { currency: "EUR", total: "120.00" },
      },
    },
    planMap,
    livePricing,
    {
      subscriptionId: "I-LIVE-SUB-99",
      uid: "uid_live",
      planId: "P-9AV87381RR863301RNMVOINA",
      customId: "uid_live|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-LIVE-1",
    }
  );
  assert.equal(sale.valid, true);
  assert.equal(sale.action, "APPLY_VERIFIED_PAYMENT");
  assert.equal(sale.userId, "uid_live");
  assert.equal(sale.planId, "P-9AV87381RR863301RNMVOINA");
  assert.equal(sale.amount, 120);
  assert.equal(sale.autoRenew, true);

  // Tampered owner UID on webhook must be rejected against billing_agreement owner.
  const ownerMismatch = classifyPayPalWebhookEvent(
    {
      id: "WH-LIVE-SPOOF",
      event_type: "PAYMENT.SALE.COMPLETED",
      resource: {
        id: "80M-SPOOF",
        state: "completed",
        billing_agreement_id: "I-LIVE-SUB-99",
        custom: "attacker_uid|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-LIVE-1",
        amount: { currency: "EUR", total: "120.00" },
      },
    },
    planMap,
    livePricing,
    {
      subscriptionId: "I-LIVE-SUB-99",
      uid: "uid_live",
      planId: "P-9AV87381RR863301RNMVOINA",
      customId: "uid_live|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-LIVE-1",
    }
  );
  assert.equal(ownerMismatch.valid, false);
  assert.equal(ownerMismatch.reason, "BILLING_AGREEMENT_OWNER_MISMATCH");

  // Refund event preserves original sale_id so both refund and original sale docs are marked REFUNDED.
  const refund = classifyPayPalWebhookEvent(
    {
      id: "WH-LIVE-REFUND",
      event_type: "PAYMENT.SALE.REFUNDED",
      resource: {
        id: "REF-LIVE-1",
        sale_id: "80M-LIVE-SALE-1",
        billing_agreement_id: "I-LIVE-SUB-99",
      },
    },
    planMap,
    livePricing,
    {
      subscriptionId: "I-LIVE-SUB-99",
      uid: "uid_live",
      planId: "P-9AV87381RR863301RNMVOINA",
      customId: "uid_live|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-LIVE-1",
    }
  );
  assert.equal(refund.valid, true);
  assert.equal(refund.action, "MARK_PAYMENT_REFUNDED");
  assert.equal(refund.transactionId, "REF-LIVE-1");
  assert.equal(refund.originalSaleId, "80M-LIVE-SALE-1");
});

test("V3 Negative Security: rejects synthetic payment references, missing status, and failed subscription payments", () => {
  const { isSyntheticPaymentReference } = require("../paymentLogic");
  for (const badRef of [
    "",
    "PP-HOSTED-WDB6DJYF7QW6E-1234567890",
    "PP-SDK-ABCDEF123456",
    "PP-JS-ABCDEF123456",
    "PAYPAL-NCP-123",
    "PAYPAL-SBX-123",
    "FAKE-999",
    "TEST-999",
  ]) {
    assert.equal(isSyntheticPaymentReference(badRef), true, `Expected synthetic rejection for ${badRef}`);
  }
  assert.equal(isSyntheticPaymentReference("5O190127TN364715T"), false);
  assert.equal(isSyntheticPaymentReference("I-BW452GLLEP1G"), false);

  const syntheticSale = classifyPayPalWebhookEvent({
    id: "WH-SYNTH",
    event_type: "PAYMENT.SALE.COMPLETED",
    resource: {
      id: "PP-HOSTED-WDB6DJYF7QW6E-1234567890",
      state: "COMPLETED",
      plan_id: "P-WAQF-A",
      custom_id: "uid_123|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "EUR", value: "99.00" },
    },
  }, testPlanMap);
  assert.equal(syntheticSale.valid, false);
  assert.equal(syntheticSale.reason, "MISSING_OR_INVALID_TRANSACTION_ID");

  const missingStatus = classifyPayPalWebhookEvent({
    id: "WH-NO-STATUS",
    event_type: "PAYMENT.CAPTURE.COMPLETED",
    resource: {
      id: "CAP-NO-STATUS",
      custom_id: "uid_123|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD",
      amount: { currency_code: "EUR", value: "29.90" },
    },
  }, testPlanMap);
  assert.equal(missingStatus.valid, false);
  assert.equal(missingStatus.reason, "PAYMENT_NOT_COMPLETED");

  const subFailed = classifyPayPalWebhookEvent({
    id: "WH-SUB-FAIL",
    event_type: "BILLING.SUBSCRIPTION.PAYMENT.FAILED",
    resource: {
      id: "I-FAIL-SUB-1",
      plan_id: "P-WAQF-A",
      custom_id: "uid_123|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD",
    },
  }, testPlanMap);
  assert.equal(subFailed.valid, true);
  assert.equal(subFailed.action, "MARK_PAYMENT_DENIED");
});

// 7. Server-side verifyPayPalSubscription evaluation tests (P-9AV87381RR863301RNMVOINA)
test("evaluatePayPalSubscriptionVerification enforces ownership, plan, tracking, amount, currency, refunds, and lifecycle", () => {
  const { evaluatePayPalSubscriptionVerification } = require("../paymentLogic");
  const { WAQF_ANNUAL_PLAN_ID } = require("../pricingConfig");
  const nowMs = Date.parse("2026-12-23T12:00:00Z");
  const futureExpiryMs = Date.parse("2027-12-23T12:00:00Z");
  const basePlanDetails = {
    planId: WAQF_ANNUAL_PLAN_ID,
    status: "ACTIVE",
    currency: "EUR",
    amountNum: 120,
  };
  const baseMappedPlan = {
    type: "WAQF_ANNUAL",
    tier: "WAQF_PATRON",
    billingCycle: "ANNUAL",
  };
  const baseSubscription = {
    id: "I-WAQF-LIVE-001",
    plan_id: WAQF_ANNUAL_PLAN_ID,
    status: "ACTIVE",
    custom_id: "uid_owner|WAQF_PATRON|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-TRK-1",
    billing_info: { next_billing_time: "2027-12-23T12:00:00Z" },
  };
  const validTx = {
    id: "80M-REAL-TX-100",
    status: "COMPLETED",
    time: "2026-12-23T11:55:00Z",
    amount_with_breakdown: { gross_amount: { currency_code: "EUR", value: "120.00" } },
  };

  // Valid ACTIVE + matching COMPLETED tx
  const ok = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    expectedPlanId: WAQF_ANNUAL_PLAN_ID,
    expectedTrackingId: "WAQF-TRK-1",
    nowMs,
  });
  assert.equal(ok.ok, true);
  assert.equal(ok.userAction, "APPLY_PAYMENT");
  assert.equal(ok.effectiveStatus, "ACTIVE");
  assert.equal(ok.paymentConfirmed, true);
  assert.equal(ok.autoRenew, true);
  assert.equal(ok.transactionId, "80M-REAL-TX-100");

  // ACTIVE without COMPLETED transaction must NEVER grant paid membership
  const activeNoPayment = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    expectedPlanId: WAQF_ANNUAL_PLAN_ID,
    nowMs,
  });
  assert.equal(activeNoPayment.ok, true);
  assert.equal(activeNoPayment.effectiveStatus, "ACTIVATED_AWAITING_PAYMENT");
  assert.equal(activeNoPayment.paymentConfirmed, false);
  assert.equal(activeNoPayment.autoRenew, false);
  assert.equal(activeNoPayment.userAction, "KEEP_PENDING");

  // Transactions API unavailable must fail closed
  const txUnavailable = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [],
    transactionsUnavailable: true,
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    expectedPlanId: WAQF_ANNUAL_PLAN_ID,
    nowMs,
  });
  assert.equal(txUnavailable.ok, true);
  assert.equal(txUnavailable.paymentConfirmed, false);
  assert.equal(txUnavailable.transactionsUnavailable, true);
  assert.equal(txUnavailable.userAction, "KEEP_PENDING");

  // Wrong owner UID (custom_id)
  const wrongOwner = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "attacker_uid",
    nowMs,
  });
  assert.equal(wrongOwner.ok, false);
  assert.equal(wrongOwner.errorCode, "permission-denied");
  assert.equal(wrongOwner.reason, "OWNER_MISMATCH");

  // Wrong owner UID (stored Firestore record)
  const wrongStoredOwner = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    storedRecord: { uid: "other_owner", planId: WAQF_ANNUAL_PLAN_ID },
    nowMs,
  });
  assert.equal(wrongStoredOwner.ok, false);
  assert.equal(wrongStoredOwner.errorCode, "permission-denied");
  assert.equal(wrongStoredOwner.reason, "STORED_OWNER_MISMATCH");

  // Wrong expectedPlanId
  const wrongPlan = evaluatePayPalSubscriptionVerification({
    subscription: { ...baseSubscription, plan_id: "P-OTHER-PLAN" },
    transactions: [validTx],
    planDetails: { ...basePlanDetails, planId: "P-OTHER-PLAN" },
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    expectedPlanId: WAQF_ANNUAL_PLAN_ID,
    nowMs,
  });
  assert.equal(wrongPlan.ok, false);
  assert.equal(wrongPlan.errorCode, "failed-precondition");
  assert.equal(wrongPlan.reason, "EXPECTED_PLAN_MISMATCH");

  // Mismatched trackingId replay
  const wrongTracking = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    expectedTrackingId: "WAQF-REPLAY-999",
    nowMs,
  });
  assert.equal(wrongTracking.ok, false);
  assert.equal(wrongTracking.errorCode, "permission-denied");
  assert.equal(wrongTracking.reason, "TRACKING_ID_MISMATCH");

  // Custom tier mismatch
  const tierMismatch = evaluatePayPalSubscriptionVerification({
    subscription: { ...baseSubscription, custom_id: "uid_owner|EMERALD|ANNUAL|SUBSCRIPTION_PERIOD|WAQF-TRK-1" },
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    nowMs,
  });
  assert.equal(tierMismatch.ok, false);
  assert.equal(tierMismatch.reason, "PLAN_TIER_MISMATCH");

  // Wrong amount
  const badAmount = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [{ ...validTx, amount_with_breakdown: { gross_amount: { currency_code: "EUR", value: "10.00" } } }],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    nowMs,
  });
  assert.equal(badAmount.ok, true);
  assert.equal(badAmount.paymentConfirmed, false);
  assert.equal(badAmount.priceMismatch, true);
  assert.equal(badAmount.effectiveStatus, "PAYMENT_MISMATCH");
  assert.equal(badAmount.userAction, "REJECT_AMOUNT_OR_CURRENCY");

  // Wrong currency
  const badCurrency = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [{ ...validTx, amount_with_breakdown: { gross_amount: { currency_code: "USD", value: "120.00" } } }],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    nowMs,
  });
  assert.equal(badCurrency.ok, true);
  assert.equal(badCurrency.paymentConfirmed, false);
  assert.equal(badCurrency.priceMismatch, true);
  assert.equal(badCurrency.effectiveStatus, "PAYMENT_MISMATCH");

  // Refunded via PayPal /transactions API
  const refundedApi = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [
      validTx,
      { id: "REF-100", status: "REFUNDED", time: "2026-12-23T11:59:00Z" },
    ],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    nowMs,
  });
  assert.equal(refundedApi.ok, true);
  assert.equal(refundedApi.refunded, true);
  assert.equal(refundedApi.paymentConfirmed, false);
  assert.equal(refundedApi.effectiveStatus, "REFUNDED");
  assert.equal(refundedApi.userAction, "REFUND");

  // Refunded via Firestore ledger
  const refundedLedger = evaluatePayPalSubscriptionVerification({
    subscription: baseSubscription,
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    existingPaymentsById: { "80M-REAL-TX-100": { status: "REFUNDED" } },
    nowMs,
  });
  assert.equal(refundedLedger.ok, true);
  assert.equal(refundedLedger.refunded, true);
  assert.equal(refundedLedger.paymentConfirmed, false);
  assert.equal(refundedLedger.userAction, "REFUND");

  // CANCELLED with future paid expiry preserves period end
  const canceledKeep = evaluatePayPalSubscriptionVerification({
    subscription: { ...baseSubscription, status: "CANCELLED" },
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    currentMembershipExpiryMs: futureExpiryMs,
    nowMs,
  });
  assert.equal(canceledKeep.effectiveStatus, "CANCELED_AT_PERIOD_END");
  assert.equal(canceledKeep.userAction, "CANCEL_AT_PERIOD_END");
  assert.equal(canceledKeep.autoRenew, false);

  // CANCELLED without future expiry expires immediately
  const canceledExpire = evaluatePayPalSubscriptionVerification({
    subscription: { ...baseSubscription, status: "CANCELLED" },
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    currentMembershipExpiryMs: 0,
    nowMs,
  });
  assert.equal(canceledExpire.effectiveStatus, "EXPIRED");
  assert.equal(canceledExpire.userAction, "EXPIRE");
  assert.equal(canceledExpire.autoRenew, false);

  // EXPIRED & SUSPENDED
  const expired = evaluatePayPalSubscriptionVerification({
    subscription: { ...baseSubscription, status: "EXPIRED" },
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    nowMs,
  });
  assert.equal(expired.userAction, "EXPIRE");
  assert.equal(expired.autoRenew, false);

  const suspended = evaluatePayPalSubscriptionVerification({
    subscription: { ...baseSubscription, status: "SUSPENDED" },
    transactions: [validTx],
    planDetails: basePlanDetails,
    mappedPlan: baseMappedPlan,
    authenticatedUid: "uid_owner",
    nowMs,
  });
  assert.equal(suspended.userAction, "SUSPEND");
  assert.equal(suspended.autoRenew, false);
});

test("functions/index.js uses membershipExpiry (not membershipExpiryTimestamp) and wires evaluatePayPalSubscriptionVerification", () => {
  const indexJs = fs.readFileSync(path.join(__dirname, "..", "index.js"), "utf8");
  assert.equal(indexJs.includes("membershipExpiryTimestamp"), false);
  assert.ok(indexJs.includes("evaluatePayPalSubscriptionVerification"));
});

test("V4 Audit: strict release signing, no BAA prefix heuristic, out-of-order webhook guards, and deletion cascade", () => {
  const gradlePath = path.join(__dirname, "..", "..", "app", "build.gradle.kts");
  const gradle = fs.readFileSync(gradlePath, "utf8");
  assert.equal(gradle.includes("my-upload-key.jks"), false);
  assert.equal(gradle.includes('keyAlias = "upload"'), false);
  assert.ok(gradle.includes('System.getenv("KEY_ALIAS")'));
  assert.ok(gradle.includes('isCompleteSigningData'));
  assert.ok(gradle.includes('clearIncompleteBundleSigning'));
  assert.ok(gradle.includes("isMinifyEnabled = true"));
  assert.ok(gradle.includes("abortOnError = true"));

  const gwPath = path.join(__dirname, "..", "..", "app", "src", "main", "java", "com", "example", "payment", "PayPalPaymentGateway.kt");
  const gw = fs.readFileSync(gwPath, "utf8");
  assert.equal(gw.includes('startsWith("BAA")'), false);

  const dlgPath = path.join(__dirname, "..", "..", "app", "src", "main", "java", "com", "example", "ui", "components", "MembershipSubscriptionDialog.kt");
  const dlg = fs.readFileSync(dlgPath, "utf8");
  assert.equal(dlg.includes('startsWith("BAA")'), false);

  const indexJs = fs.readFileSync(path.join(__dirname, "..", "index.js"), "utf8");
  assert.ok(indexJs.includes("ALREADY_REFUNDED"));
  assert.ok(indexJs.includes("SKIPPED_OUT_OF_ORDER_ACTIVATED"));
  assert.ok(indexJs.includes("SKIPPED_OUT_OF_ORDER_DENIED"));
  assert.ok(indexJs.includes('"subscriptions"'));
  assert.ok(indexJs.includes('db.collection("paypal_subscriptions").where("uid", "==", uid)'));
  assert.ok(indexJs.includes('(status === "active" || status === "trialing")'));

  const rules = fs.readFileSync(path.join(__dirname, "..", "..", "firestore.rules"), "utf8");
  assert.ok(rules.includes("!request.resource.data.source.matches('^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*')"));
  assert.ok(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("CLOUD_FUNCTION_SUBSCRIPTION_SYNC"));
  assert.ok(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("CLOUD_FUNCTION_SOS"));
  assert.ok(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("ADMIN_AUDIT"));
  assert.ok(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("STRIPE_WEBHOOK_SYNC"));
  assert.ok(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("PAYPAL_WEBHOOK_SALE"));
  assert.ok(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("SYSTEM_CRON"));
  assert.ok(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("SERVER_JOB"));
  assert.equal(/^(CLOUD_FUNCTION|ADMIN|STRIPE_WEBHOOK|PAYPAL_WEBHOOK|SYSTEM|SERVER)_.*/.test("PAYPAL_CHECKOUT_GATEWAY"), false);
});


