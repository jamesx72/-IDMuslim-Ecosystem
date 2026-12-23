"use strict";

/**
 * Preflight verifier for PayPal Live Waqf Annual (P-9AV87381RR863301RNMVOINA).
 *
 * Uses built-in Node.js >=18 `fetch` (zero extra dependencies).
 * - Never prints secrets (`PAYPAL_CLIENT_SECRET`, access tokens).
 * - Never simulates a payment or marks the Live integration ready without real Live checks.
 *
 * Usage:
 *   npm --prefix functions run verify:paypal-live
 *   # or: node functions/scripts/verify-paypal-live.js
 */

const fs = require("node:fs");
const path = require("node:path");
const { extractPayPalPlanPricing } = require("../paymentLogic");
const { resolvePayPalPlanIdForType } = require("../pricingConfig");

const REQUIRED_WEBHOOK_EVENTS = [
  "BILLING.SUBSCRIPTION.ACTIVATED",
  "BILLING.SUBSCRIPTION.CANCELLED",
  "BILLING.SUBSCRIPTION.SUSPENDED",
  "BILLING.SUBSCRIPTION.EXPIRED",
  "PAYMENT.SALE.COMPLETED",
  "PAYMENT.SALE.DENIED",
  "PAYMENT.SALE.REFUNDED",
];

function loadDotEnvIfPresent(filePath) {
  if (!fs.existsSync(filePath)) return false;
  const content = fs.readFileSync(filePath, "utf8");
  for (const rawLine of content.split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#")) continue;
    const eqIdx = line.indexOf("=");
    if (eqIdx <= 0) continue;
    const key = line.slice(0, eqIdx).trim();
    let val = line.slice(eqIdx + 1).trim();
    if ((val.startsWith('"') && val.endsWith('"')) || (val.startsWith("'") && val.endsWith("'"))) {
      val = val.slice(1, -1);
    }
    if (!process.env[key]) {
      process.env[key] = val;
    }
  }
  return true;
}

function isPlaceholder(val) {
  const s = String(val || "").trim();
  return !s || s.startsWith("YOUR_PAYPAL") || s.toLowerCase().includes("placeholder");
}

async function main() {
  const envPath = path.join(__dirname, "..", ".env");
  const loadedDotEnv = loadDotEnvIfPresent(envPath);
  console.log(`[INFO] functions/.env loaded: ${loadedDotEnv ? "YES" : "NO (reading process.env only)"}`);

  const envName = String(process.env.PAYPAL_ENVIRONMENT || "").trim().toLowerCase();
  const clientId = String(process.env.PAYPAL_CLIENT_ID || "").trim();
  const clientSecret = String(process.env.PAYPAL_CLIENT_SECRET || "").trim();
  const webhookId = String(process.env.PAYPAL_WEBHOOK_ID || "").trim();
  const planId = resolvePayPalPlanIdForType("WAQF_ANNUAL", process.env);

  const missing = [];
  if (envName !== "live" && envName !== "production") {
    missing.push(`PAYPAL_ENVIRONMENT must be "live" (currently: "${envName || "unset"}")`);
  }
  if (isPlaceholder(clientId)) missing.push("PAYPAL_CLIENT_ID");
  if (isPlaceholder(clientSecret)) missing.push("PAYPAL_CLIENT_SECRET");
  if (isPlaceholder(webhookId)) missing.push("PAYPAL_WEBHOOK_ID");
  if (isPlaceholder(planId)) missing.push("PAYPAL_PLAN_WAQF_ANNUAL");

  if (missing.length > 0) {
    console.error("[FAIL] Missing or non-Live PayPal configuration:");
    for (const item of missing) {
      console.error(`  - ${item}`);
    }
    console.error("[STATUS] PayPal Live is NOT verified / NOT operational.");
    process.exitCode = 1;
    return;
  }

  const baseUrl = "https://api-m.paypal.com";
  const auth = Buffer.from(`${clientId}:${clientSecret}`).toString("base64");

  console.log("[STEP 1/3] Requesting PayPal Live OAuth2 access token...");
  const tokenResp = await fetch(`${baseUrl}/v1/oauth2/token`, {
    method: "POST",
    headers: {
      Authorization: `Basic ${auth}`,
      "Content-Type": "application/x-www-form-urlencoded",
    },
    body: "grant_type=client_credentials",
  });
  if (!tokenResp.ok) {
    console.error(`[FAIL] OAuth2 token request failed (HTTP ${tokenResp.status}).`);
    process.exitCode = 1;
    return;
  }
  const { access_token: accessToken } = await tokenResp.json();
  console.log("[PASS] PayPal Live OAuth2 token acquired.");

  console.log(`[STEP 2/3] Inspecting PayPal Live Billing Plan ${planId}...`);
  const planResp = await fetch(`${baseUrl}/v1/billing/plans/${encodeURIComponent(planId)}`, {
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json",
    },
  });
  if (!planResp.ok) {
    console.error(`[FAIL] Plan lookup failed (HTTP ${planResp.status}).`);
    process.exitCode = 1;
    return;
  }
  const planData = await planResp.json();
  const parsedPlan = extractPayPalPlanPricing(planData);
  if (!parsedPlan || parsedPlan.status !== "ACTIVE") {
    console.error(`[FAIL] Plan ${planId} is missing pricing or not ACTIVE (status=${planData?.status || "UNKNOWN"}).`);
    process.exitCode = 1;
    return;
  }
  console.log(
    `[PASS] Plan ${parsedPlan.planId} is ACTIVE: ${parsedPlan.amountStr} ${parsedPlan.currency} / ${parsedPlan.intervalCount} ${parsedPlan.intervalUnit}.`
  );

  console.log(`[STEP 3/3] Verifying registered PayPal Live webhook (${webhookId})...`);
  const whResp = await fetch(`${baseUrl}/v1/notifications/webhooks`, {
    headers: {
      Authorization: `Bearer ${accessToken}`,
      "Content-Type": "application/json",
    },
  });
  if (!whResp.ok) {
    console.error(`[FAIL] Webhook listing failed (HTTP ${whResp.status}).`);
    process.exitCode = 1;
    return;
  }
  const whData = await whResp.json();
  const webhooks = Array.isArray(whData.webhooks) ? whData.webhooks : [];
  const target = webhooks.find((w) => w.id === webhookId);
  if (!target) {
    console.error(`[FAIL] Webhook ID ${webhookId} was not found on this PayPal Live app.`);
    process.exitCode = 1;
    return;
  }
  const subscribed = new Set((target.event_types || []).map((e) => String(e.name || "").toUpperCase()));
  const missingEvents = REQUIRED_WEBHOOK_EVENTS.filter((evt) => !subscribed.has("*") && !subscribed.has(evt));
  console.log(`[INFO] Webhook URL: ${target.url}`);
  if (missingEvents.length > 0) {
    console.error("[FAIL] Webhook is missing required event subscriptions:");
    for (const evt of missingEvents) {
      console.error(`  - ${evt}`);
    }
    process.exitCode = 1;
    return;
  }
  console.log("[PASS] Webhook ID matches PayPal Live app and subscribes to all required events.");
  console.log(
    "[NOTE] Preflight passed. To declare Live fully operational, complete 1 real Live subscription payment, confirm status in Firestore `users/{uid}/subscriptions/{subId}`, and confirm the signed webhook event is recorded as PROCESSED in `webhook_logs`."
  );
}

main().catch((err) => {
  console.error("[FAIL] Unexpected verification error:", err.message);
  process.exitCode = 1;
});
