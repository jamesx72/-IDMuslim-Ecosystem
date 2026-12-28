"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const {
  isAppCheckVerified,
  evaluateRateLimitWindow,
  isValidSosCoordinates,
  sanitizeSosPayload,
  sanitizeEventId,
  sanitizeMemberId,
} = require("../securityGuards");
const {
  PAYPAL_SUBSCRIPTION_PLAN_META,
  resolvePayPalPlanIdForType,
  buildPayPalPlanIdMap,
} = require("../pricingConfig");

test("App Check enforcement rejects missing context.app unless explicitly disabled", () => {
  assert.equal(isAppCheckVerified({}, { ENFORCE_APP_CHECK: "true" }), false);
  assert.equal(isAppCheckVerified({ auth: { uid: "u1" } }, { ENFORCE_APP_CHECK: "true" }), false);
  assert.equal(isAppCheckVerified({ app: { appId: "1:123:android:abc" } }, { ENFORCE_APP_CHECK: "true" }), true);
  assert.equal(isAppCheckVerified({ app: { token: { sub: "abc" } } }, { ENFORCE_APP_CHECK: "true" }), true);
  assert.equal(isAppCheckVerified({}, {}), false);
  assert.equal(isAppCheckVerified({}, { ENFORCE_APP_CHECK: "false" }), true);
});

test("Rate limiter allows requests within window, blocks overflow with retryAfterSec, and resets after window", () => {
  const t0 = 1_700_000_000_000;
  const windowMs = 60_000;

  const first = evaluateRateLimitWindow(null, t0, windowMs, 2);
  assert.equal(first.allowed, true);
  assert.equal(first.count, 1);

  const second = evaluateRateLimitWindow(first, t0 + 10_000, windowMs, 2);
  assert.equal(second.allowed, true);
  assert.equal(second.count, 2);

  const blocked = evaluateRateLimitWindow(second, t0 + 20_000, windowMs, 2);
  assert.equal(blocked.allowed, false);
  assert.equal(blocked.retryAfterSec, 40);

  const reset = evaluateRateLimitWindow(second, t0 + 60_001, windowMs, 2);
  assert.equal(reset.allowed, true);
  assert.equal(reset.count, 1);
});

test("SOS payload validator handles real coords, rejects invalid ranges, and strips control chars", () => {
  assert.equal(isValidSosCoordinates(48.8566, 2.3522), true);
  assert.equal(isValidSosCoordinates(91, 2), false);
  assert.equal(isValidSosCoordinates(48, 200), false);
  assert.equal(isValidSosCoordinates(null, null), false);

  const withCoords = sanitizeSosPayload({
    latitude: 48.8566149,
    longitude: 2.3522219,
    accuracyMeters: 12.6,
    message: "Besoin d'aide\u0000 immédiat",
    includeMedicalInfo: true,
  });
  assert.equal(withCoords.hasCoords, true);
  assert.equal(withCoords.latitude, 48.856615);
  assert.equal(withCoords.longitude, 2.352222);
  assert.equal(withCoords.accuracyMeters, 13);
  assert.equal(withCoords.message, "Besoin d'aide immédiat");
  assert.equal(withCoords.includeMedicalInfo, true);

  const withoutCoords = sanitizeSosPayload({ latitude: 999, longitude: -999, message: "" });
  assert.equal(withoutCoords.hasCoords, false);
  assert.equal(withoutCoords.latitude, null);
  assert.equal(withoutCoords.locationLabel, "UNAVAILABLE");
});

test("Event and member ID sanitizers block path traversal and control characters", () => {
  assert.equal(sanitizeEventId("evt_2026-01.a"), "evt_2026-01.a");
  assert.equal(sanitizeEventId("../secret"), null);
  assert.equal(sanitizeEventId("evt/123"), null);
  assert.equal(sanitizeEventId(""), null);
  assert.equal(sanitizeMemberId("IDM-123\r\nInject", "uid_1"), "IDM-123Inject");
  assert.equal(sanitizeMemberId("", "uid_fallback"), "uid_fallback");
});

test("PayPal 4-plan resolver strictly reads explicit env vars for all 4 plans with zero fallback", () => {
  const keys = Object.keys(PAYPAL_SUBSCRIPTION_PLAN_META);
  assert.deepEqual(keys.sort(), [
    "EMERALD_ANNUAL",
    "EMERALD_MONTHLY",
    "WAQF_ANNUAL",
    "WAQF_MONTHLY",
  ]);

  // Empty env => null for all 4 (no silent fallback)
  for (const key of keys) {
    assert.equal(resolvePayPalPlanIdForType(key, {}), null);
  }

  const env = {
    PAYPAL_PLAN_EMERALD_MONTHLY: "P-EMR-M",
    PAYPAL_PLAN_EMERALD_ANNUAL: "P-EMR-A",
    PAYPAL_PLAN_WAQF_MONTHLY: "P-WAQ-M",
    PAYPAL_PLAN_WAQF_ANNUAL: "P-WAQ-A",
  };
  assert.equal(resolvePayPalPlanIdForType("EMERALD_MONTHLY", env), "P-EMR-M");
  assert.equal(resolvePayPalPlanIdForType("EMERALD_ANNUAL", env), "P-EMR-A");
  assert.equal(resolvePayPalPlanIdForType("WAQF_MONTHLY", env), "P-WAQ-M");
  assert.equal(resolvePayPalPlanIdForType("WAQF_ANNUAL", env), "P-WAQ-A");
  assert.equal(Object.keys(buildPayPalPlanIdMap(env)).length, 4);
});

test("functions/index.js enforces App Check, rate limiting, real SOS, and real Events backend", () => {
  const indexJs = fs.readFileSync(path.join(__dirname, "..", "index.js"), "utf8");
  assert.ok(indexJs.includes("enforceAppCheck: true"));
  assert.ok(indexJs.includes("enforceRateLimit("));
  assert.ok(indexJs.includes("exports.triggerSosAlert"));
  assert.ok(indexJs.includes("exports.resolveSosAlert"));
  assert.ok(indexJs.includes("exports.registerForEvent"));
  assert.ok(indexJs.includes("exports.cancelEventRegistration"));
  assert.equal(indexJs.includes("Only WAQF_ANNUAL subscription is enabled"), false);
});

test("production hardening guards are present across Cloud Functions and Firestore rules", () => {
  const indexJs = fs.readFileSync(path.join(__dirname, "..", "index.js"), "utf8");
  assert.ok(indexJs.includes('!rawGeminiModel.includes("..")'));
  assert.ok(indexJs.includes('certHost !== "paypal.com" && !certHost.endsWith(".paypal.com")'));
  assert.ok(indexJs.includes('templateType === "IDENTITY_VERIFIED" || templateType === "VERIFICATION_CODE"'));
  assert.ok(indexJs.includes("context.auth.token?.email_verified === true"));
  assert.ok(indexJs.includes("sendScheduledPrayerRemindersCron skipped user entry"));

  const rules = fs.readFileSync(path.join(__dirname, "..", "..", "firestore.rules"), "utf8");
  assert.ok(rules.includes("function validOptionalHttpsUrl(data, field, maxLen)"));
  assert.ok(rules.includes("^image/(jpeg|png|webp|heic|heif)$"));
  assert.equal(rules.includes("^image/.*"), false);
});

