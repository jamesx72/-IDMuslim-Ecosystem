const functions = require("firebase-functions");
const admin = require("firebase-admin");
const axios = require("axios");
const crypto = require("crypto");

if (!admin.apps.length) {
  admin.initializeApp();
}
const { getFirestore } = require("firebase-admin/firestore");
const firestoreDatabaseId = (process.env.FIRESTORE_DATABASE_ID || "").trim();
const db = firestoreDatabaseId ? getFirestore(firestoreDatabaseId) : admin.firestore();

// Server-only secrets (Firebase Secret Manager / functions/.env — never hardcoded defaults)
const stripeSecretKey = process.env.STRIPE_SECRET_KEY || (functions.config().stripe ? functions.config().stripe.secret_key : "");
const stripeWebhookSecret = process.env.STRIPE_WEBHOOK_SECRET || (functions.config().stripe ? functions.config().stripe.webhook_secret : "");
const stripeClient = stripeSecretKey && !stripeSecretKey.includes("placeholder")
  ? require("stripe")(stripeSecretKey)
  : null;

const paypalClientId = process.env.PAYPAL_CLIENT_ID || (functions.config().paypal ? functions.config().paypal.client_id : "");
const paypalClientSecret = process.env.PAYPAL_CLIENT_SECRET || (functions.config().paypal ? functions.config().paypal.client_secret : "");
const paypalWebhookId = process.env.PAYPAL_WEBHOOK_ID || (functions.config().paypal ? functions.config().paypal.webhook_id : "");
const paypalEnvironment = (process.env.PAYPAL_ENVIRONMENT || (functions.config().paypal ? functions.config().paypal.environment : "sandbox")).toLowerCase();
const paypalBaseUrl = paypalEnvironment === "live" || paypalEnvironment === "production"
  ? "https://api-m.paypal.com"
  : "https://api-m.sandbox.paypal.com";

const geminiApiKey = process.env.GEMINI_API_KEY || (functions.config().gemini ? functions.config().gemini.api_key : "");
const rawGeminiModel = String(process.env.GEMINI_MODEL || "gemini-3.5-flash").trim();
const geminiModel = /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(rawGeminiModel) && !rawGeminiModel.includes("..")
  ? rawGeminiModel
  : "gemini-3.5-flash";
const sendgridApiKey = process.env.SENDGRID_API_KEY || (functions.config().sendgrid ? functions.config().sendgrid.api_key : "");
const sendgridFromEmail = process.env.SENDGRID_FROM_EMAIL || "noreply@idmuslim.com";
const sendgridSecurityEmail = process.env.SENDGRID_SECURITY_EMAIL || "security@idmuslim.com";
const qrSigningSecret = process.env.QR_SIGNING_SECRET || (functions.config().qr ? functions.config().qr.signing_secret : "");

const {
  getAuthoritativePrice,
  isCompatibleTierAndKind,
  isValidAmountMatch,
  normalizeCurrency,
  normalizePaymentKind,
  PAYPAL_SUBSCRIPTION_PLAN_META,
  resolvePayPalPlanIdForType,
  buildPayPalPlanIdMap,
} = require("./pricingConfig");
const {
  findDuePrayerNotification,
  classifyIdentitySecurityChanges,
} = require("./prayerSchedule");
const {
  isAppCheckVerified,
  evaluateRateLimitWindow,
  sanitizeSosPayload,
  sanitizeEventId,
  sanitizeMemberId,
} = require("./securityGuards");
const {
  DEFAULT_PROCESSING_TIMEOUT_MS,
  DEFAULT_MAX_WEBHOOK_RETRIES,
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
} = require("./paymentLogic");

const MAX_WEBHOOK_RETRIES = DEFAULT_MAX_WEBHOOK_RETRIES;
const PROCESSING_TIMEOUT_MS = DEFAULT_PROCESSING_TIMEOUT_MS;
const ALLOWED_ROLES = new Set(["USER", "VERIFIED_MEMBER", "MODERATOR", "ADMIN", "SUPER_ADMIN"]);
const QR_TOKEN_TTL_MS = 5 * 60 * 1000;

/**
 * Defense-in-depth App Check verification (in addition to `runWith({ enforceAppCheck: true })`).
 */
function assertAppCheck(context) {
  if (!isAppCheckVerified(context, process.env)) {
    throw new functions.https.HttpsError(
      "failed-precondition",
      "Firebase App Check token required."
    );
  }
}

/**
 * Transactional Firestore-backed fixed-window rate limiter.
 * Stores counters strictly in server-only `rate_limits/{key}`.
 */
async function enforceRateLimit(subjectKey, actionName, maxRequests, windowMs) {
  const safeSubject = String(subjectKey || "anon").replace(/[^A-Za-z0-9._:-]/g, "_").slice(0, 80);
  const safeAction = String(actionName || "default").replace(/[^A-Za-z0-9._-]/g, "_").slice(0, 60);
  const docId = `${safeAction}__${safeSubject}`;
  const ref = db.collection("rate_limits").doc(docId);
  const nowMs = Date.now();

  const decision = await db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const existing = snap.exists ? (snap.data() || {}) : null;
    const result = evaluateRateLimitWindow(existing, nowMs, windowMs, maxRequests);
    if (result.allowed) {
      tx.set(ref, {
        action: safeAction,
        count: result.count,
        windowStartMs: result.windowStartMs,
        resetAtMs: result.resetAtMs,
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      }, { merge: true });
    }
    return result;
  });

  if (!decision.allowed) {
    throw new functions.https.HttpsError(
      "resource-exhausted",
      `Trop de requêtes. Veuillez réessayer dans ${decision.retryAfterSec} secondes.`,
      { retryAfterSec: decision.retryAfterSec }
    );
  }
  return decision;
}

/**
 * Defensive hashed-IP burst rate limit for public HTTP webhook endpoints.
 */
async function enforceHttpRateLimit(req, res, actionName, maxRequests = 120, windowMs = 60000) {
  const rawIp = String(req.headers["x-forwarded-for"] || req.ip || "unknown").split(",")[0].trim();
  const ipHash = crypto.createHash("sha256").update(rawIp).digest("hex").slice(0, 24);
  try {
    await enforceRateLimit(`ip_${ipHash}`, actionName, maxRequests, windowMs);
    return true;
  } catch (err) {
    if (err instanceof functions.https.HttpsError && err.code === "resource-exhausted") {
      res.set("Retry-After", String(err.details?.retryAfterSec || 60));
      res.status(429).json({ error: "Too many requests" });
      return false;
    }
    console.warn(`Rate limiter error on ${actionName}:`, err.message);
    return true;
  }
}

/**
 * Wrapper enforcing Firebase App Check + optional Auth + per-UID rate limit on callable functions.
 */
function sensitiveCallable({ action, maxRequests = 30, windowMs = 300000, requireAuth = true }, handler) {
  return functions.runWith({ enforceAppCheck: true }).https.onCall(async (data, context) => {
    assertAppCheck(context);
    if (requireAuth && !context.auth) {
      throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
    }
    const subject = context.auth ? `uid_${context.auth.uid}` : `app_${context.app?.appId || "anon"}`;
    await enforceRateLimit(subject, action, maxRequests, windowMs);
    return handler(data, context);
  });
}

function resolveAuthoritativePrice(tierRaw, cycleRaw, currencyRaw = "EUR") {
  const price = getAuthoritativePrice(tierRaw, cycleRaw, currencyRaw);
  if (!price) {
    throw new functions.https.HttpsError(
      "invalid-argument",
      "Unsupported tier, billing cycle, or currency."
    );
  }
  return {
    tier: price.tier,
    billingCycle: price.billingCycle,
    currency: price.currency,
    amountStr: price.amountStr,
    amountEur: price.currency === "EUR" ? price.amountStr : null,
    amountNum: price.amountNum,
    amountCents: price.amountCents,
  };
}

/**
 * Helper: Atomically claim a webhook event ID with explicit lifecycle states:
 * PROCESSING -> PROCESSED | FAILED.
 * Supports stale PROCESSING recovery after PROCESSING_TIMEOUT_MS and bounded retries.
 */
async function claimWebhookEvent(collectionName, eventId, metadata) {
  if (!eventId || typeof eventId !== "string") {
    return { claimed: false, ref: null, invalidEventId: true };
  }
  const safeId = eventId.replace(/[^A-Za-z0-9._:-]/g, "_").slice(0, 128);
  const ref = db.collection(collectionName).doc(safeId);
  const nowMs = Date.now();

  return db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const existingDoc = snap.exists ? (snap.data() || {}) : null;
    const decision = evaluateWebhookClaim(existingDoc, nowMs, PROCESSING_TIMEOUT_MS, MAX_WEBHOOK_RETRIES);

    if (!decision.claimed) {
      return {
        claimed: false,
        ref,
        duplicate: Boolean(decision.duplicate),
        retryExhausted: Boolean(decision.retryExhausted),
      };
    }

    if (decision.action === "CREATE") {
      tx.set(ref, {
        eventId: safeId,
        status: "PROCESSING",
        attempts: decision.attempts,
        processingStartedAtMs: nowMs,
        receivedAtMs: nowMs,
        receivedAt: admin.firestore.FieldValue.serverTimestamp(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        ...metadata,
      });
    } else {
      tx.update(ref, {
        status: "PROCESSING",
        attempts: decision.attempts,
        processingStartedAtMs: nowMs,
        recoveredStale: Boolean(decision.recoveredStale),
        lastRetryAt: admin.firestore.FieldValue.serverTimestamp(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
    }
    return { claimed: true, ref, recoveredStale: Boolean(decision.recoveredStale) };
  });
}

async function markWebhookProcessed(ref, extra = {}) {
  if (!ref) return;
  await ref.set({
    status: "PROCESSED",
    processedAt: admin.firestore.FieldValue.serverTimestamp(),
    updatedAt: admin.firestore.FieldValue.serverTimestamp(),
    lastError: admin.firestore.FieldValue.delete(),
    ...extra,
  }, { merge: true });
}

async function markWebhookFailed(ref, err) {
  if (!ref) return;
  const errMsg = String(err?.message || err || "Unknown error").slice(0, 500);
  await ref.set({
    status: "FAILED",
    lastError: errMsg,
    failedAt: admin.firestore.FieldValue.serverTimestamp(),
    updatedAt: admin.firestore.FieldValue.serverTimestamp(),
  }, { merge: true });
}

/**
 * Helper: Resolve user document strictly by Firebase UID.
 * Never uses email as proof of ownership.
 */
async function resolveUserDocByUid(userId) {
  const cleanUid = String(userId || "").trim();
  if (!cleanUid) return null;
  const directRef = db.collection("users").doc(cleanUid);
  const snap = await directRef.get();
  if (snap.exists) return { ref: directRef, uid: cleanUid, data: snap.data() };
  return null;
}

/**
 * Helper: Resolve user document for Stripe lifecycle events (cancel/refund/past_due).
 * Uses explicit Firebase UID first, or server-assigned Stripe customer/subscription ID.
 * Never uses email.
 */
async function resolveUserDocForStripeLifecycle(userId, customerId, subscriptionId) {
  const byUid = await resolveUserDocByUid(userId);
  if (byUid) return byUid;

  if (subscriptionId) {
    const qSub = await db.collection("users").where("stripeSubscriptionId", "==", String(subscriptionId)).limit(1).get();
    if (!qSub.empty) {
      const doc = qSub.docs[0];
      return { ref: doc.ref, uid: doc.id, data: doc.data() };
    }
  }

  if (customerId) {
    const qCust = await db.collection("users").where("stripeCustomerId", "==", String(customerId)).limit(1).get();
    if (!qCust.empty) {
      const doc = qCust.docs[0];
      return { ref: doc.ref, uid: doc.id, data: doc.data() };
    }
  }

  return null;
}

/**
 * Atomically records a verified payment in the financial ledger and updates ONLY
 * the entitlement corresponding to `paymentKind` (SUBSCRIPTION_PERIOD | WAQF_DONATION | PDF_UNLOCK).
 * Prevents double activation / double expiry extension / double Waqf tallying.
 */
async function applyVerifiedPaymentTransaction({
  userId,
  paymentId,
  provider,
  paymentKind,
  tier,
  billingCycle,
  currency,
  amount,
  autoRenew,
  isRenewal,
  paymentMethod,
  customerId = null,
  subscriptionId = null,
  planId = null,
  periodEndMs = null,
}) {
  const userRef = db.collection("users").doc(userId);
  const paymentRef = userRef.collection("payments").doc(paymentId);
  const now = Date.now();

  return db.runTransaction(async (tx) => {
    const [userSnap, paymentSnap] = await Promise.all([tx.get(userRef), tx.get(paymentRef)]);
    if (!userSnap.exists) {
      return { applied: false, reason: "USER_NOT_FOUND" };
    }

    const existingPayment = paymentSnap.exists ? (paymentSnap.data() || {}) : null;
    if (existingPayment) {
      const prevStatus = String(existingPayment.status || "").toUpperCase();
      if (prevStatus === "SUCCEEDED" || prevStatus === "COMPLETED") {
        return {
          applied: false,
          duplicatePayment: true,
          expiryTimestamp: existingPayment.expiryTimestamp || null,
        };
      }
      if (prevStatus === "REFUNDED") {
        return {
          applied: false,
          alreadyRefunded: true,
          reason: "ALREADY_REFUNDED",
          expiryTimestamp: null,
        };
      }
    }

    const userData = userSnap.data() || {};
    const ledgerStatus = provider === "PAYPAL" ? "COMPLETED" : "SUCCEEDED";

    if (paymentKind === "WAQF_DONATION") {
      const donationRef = userRef.collection("waqf_donations").doc(paymentId);
      const prevTotal = Number(userData.waqfContributionTotal || 0);
      tx.set(donationRef, {
        donationId: paymentId,
        provider,
        tier,
        billingCycle,
        amount,
        currency,
        status: ledgerStatus,
        timestamp: now,
      }, { merge: true });
      tx.set(paymentRef, {
        paymentId,
        provider,
        paymentKind: "WAQF_DONATION",
        status: ledgerStatus,
        tier,
        billingCycle,
        amount,
        currency,
        timestamp: now,
      }, { merge: true });
      tx.set(userRef, {
        waqfContributionTotal: Number((prevTotal + Number(amount)).toFixed(2)),
        lastPaymentMethod: paymentMethod,
        lastPaymentStatus: ledgerStatus,
        lastPaymentAmount: amount,
        lastPaymentCurrency: currency,
        lastTransactionRef: paymentId,
        ...(customerId ? { stripeCustomerId: customerId } : {}),
        updatedAt: now,
      }, { merge: true });
      return { applied: true, paymentKind, expiryTimestamp: null };
    }

    if (paymentKind === "PDF_UNLOCK") {
      tx.set(paymentRef, {
        paymentId,
        provider,
        paymentKind: "PDF_UNLOCK",
        status: ledgerStatus,
        tier: "PDF_UNLOCK",
        billingCycle,
        amount,
        currency,
        timestamp: now,
      }, { merge: true });
      tx.set(userRef, {
        hasPaidForPdf: true,
        lastPaymentMethod: paymentMethod,
        lastPaymentStatus: ledgerStatus,
        lastPaymentAmount: amount,
        lastPaymentCurrency: currency,
        lastTransactionRef: paymentId,
        ...(customerId ? { stripeCustomerId: customerId } : {}),
        updatedAt: now,
      }, { merge: true });
      return { applied: true, paymentKind, expiryTimestamp: null };
    }

    // SUBSCRIPTION_PERIOD: strictly separate from WAQF_DONATION and PDF_UNLOCK.
    const computed = computeIdempotentExtension(
      existingPayment,
      userData.membershipExpiry || 0,
      billingCycle,
      now,
      Boolean(isRenewal)
    );
    const expiryTimestamp = (periodEndMs && periodEndMs > now) ? periodEndMs : computed.expiryTimestamp;

    tx.set(paymentRef, {
      paymentId,
      provider,
      paymentKind: "SUBSCRIPTION_PERIOD",
      status: ledgerStatus,
      tier,
      billingCycle,
      amount,
      currency,
      isRenewal: Boolean(isRenewal),
      autoRenew: Boolean(autoRenew),
      ...(subscriptionId ? { subscriptionId } : {}),
      ...(planId ? { planId } : {}),
      expiryTimestamp,
      timestamp: now,
    }, { merge: true });

    const userUpdate = {
      membershipTier: tier,
      membershipStatus: "ACTIVE",
      membershipCycle: billingCycle,
      membershipExpiry: expiryTimestamp,
      membershipAutoRenew: Boolean(autoRenew),
      lastPaymentMethod: paymentMethod,
      lastPaymentStatus: ledgerStatus,
      lastPaymentAmount: amount,
      lastPaymentCurrency: currency,
      lastTransactionRef: paymentId,
      updatedAt: now,
    };
    if (customerId) userUpdate.stripeCustomerId = customerId;
    if (provider === "STRIPE" && subscriptionId) userUpdate.stripeSubscriptionId = subscriptionId;
    if (provider === "PAYPAL" && subscriptionId) userUpdate.paypalSubscriptionId = subscriptionId;

    tx.set(userRef, userUpdate, { merge: true });
    return { applied: true, paymentKind, expiryTimestamp };
  });
}

/**
 * 1. HTTP Cloud Function: Stripe Webhook Listener
 * Endpoint: https://<region>-<project-id>.cloudfunctions.net/stripeWebhook
 */
exports.stripeWebhook = functions.https.onRequest(async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  if (!(await enforceHttpRateLimit(req, res, "stripe_webhook", 120, 60000))) {
    return;
  }

  if (!stripeClient || !stripeWebhookSecret) {
    console.error("Stripe webhook rejected: STRIPE_SECRET_KEY or STRIPE_WEBHOOK_SECRET is not configured.");
    return res.status(503).json({ error: "Webhook verification is not configured" });
  }

  const sig = req.headers["stripe-signature"];
  if (!sig || !req.rawBody) {
    return res.status(400).json({ error: "Missing Stripe signature header or raw body" });
  }

  let event;
  try {
    event = stripeClient.webhooks.constructEvent(req.rawBody, sig, stripeWebhookSecret);
  } catch (err) {
    console.error("Stripe Webhook signature verification failed:", err.message);
    return res.status(400).json({ error: "Invalid webhook signature" });
  }

  const eventType = event.type;
  console.log(`Received verified Stripe Webhook Event: ${eventType}`);

  let webhookClaimRef = null;
  try {
    const claim = await claimWebhookEvent("stripe_events", event.id, { type: eventType });
    if (claim.invalidEventId) {
      return res.status(400).json({ error: "Missing Stripe event ID" });
    }
    webhookClaimRef = claim.ref;
    if (!claim.claimed) {
      return res.status(200).json({
        received: true,
        duplicate: Boolean(claim.duplicate),
        retryExhausted: Boolean(claim.retryExhausted),
      });
    }

    let outcome = "PROCESSED";
    switch (eventType) {
      case "payment_intent.succeeded": {
        const check = validateStripePaymentIntent(event.data.object);
        if (!check.valid) {
          console.error(`Stripe PaymentIntent rejected (${check.reason}).`);
          outcome = `REJECTED_${check.reason}`;
          break;
        }
        const resTx = await applyVerifiedPaymentTransaction({
          userId: check.userId,
          paymentId: check.paymentId,
          provider: "STRIPE",
          paymentKind: check.paymentKind,
          tier: check.tier,
          billingCycle: check.billingCycle,
          currency: check.currency,
          amount: check.amount,
          autoRenew: false, // One-time PaymentIntent NEVER enables auto-renewal.
          isRenewal: check.isRenewal,
          paymentMethod: "STRIPE_CARD",
          customerId: check.customerId,
        });
        await db.collection("payment_intents").doc(check.paymentId).set({
          status: resTx.applied || resTx.duplicatePayment ? "SUCCEEDED" : "USER_NOT_FOUND",
          updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        }, { merge: true });
        outcome = resTx.duplicatePayment ? "DUPLICATE_PAYMENT" : (resTx.applied ? "APPLIED" : resTx.reason);
        break;
      }

      case "checkout.session.completed": {
        const check = validateStripeCheckoutSession(event.data.object);
        if (!check.valid) {
          console.error(`Stripe Checkout session rejected (${check.reason}).`);
          outcome = `REJECTED_${check.reason}`;
          break;
        }
        const resTx = await applyVerifiedPaymentTransaction({
          userId: check.userId,
          paymentId: check.paymentId,
          provider: "STRIPE",
          paymentKind: check.paymentKind,
          tier: check.tier,
          billingCycle: check.billingCycle,
          currency: check.currency,
          amount: check.amount,
          autoRenew: check.autoRenew,
          isRenewal: check.isRenewal,
          paymentMethod: "STRIPE_CHECKOUT",
          customerId: check.customerId,
          subscriptionId: check.subscriptionId,
        });
        outcome = resTx.duplicatePayment ? "DUPLICATE_PAYMENT" : (resTx.applied ? "APPLIED" : resTx.reason);
        break;
      }

      case "customer.subscription.updated":
      case "customer.subscription.created": {
        const subscription = event.data.object;
        const status = String(subscription.status || "").toLowerCase();
        const expiryTimestamp = Number(subscription.current_period_end || 0) * 1000;
        const cancelAtPeriodEnd = Boolean(subscription.cancel_at_period_end);
        const userRecord = await resolveUserDocForStripeLifecycle(
          subscription.metadata?.userId || subscription.metadata?.uid,
          subscription.customer,
          subscription.id
        );
        if (!userRecord) {
          outcome = "USER_NOT_FOUND";
          break;
        }
        // Lifecycle event syncs status/auto-renew flag ONLY — paid tier activation requires invoice.payment_succeeded.
        const isPastDue = status === "past_due" || status === "unpaid";
        const isTerminated = status === "canceled" || status === "incomplete_expired";
        const updateData = {
          membershipAutoRenew: !cancelAtPeriodEnd && !isTerminated && status === "active",
          stripeSubscriptionId: subscription.id,
          lastPaymentStatus: status.toUpperCase(),
          updatedAt: Date.now(),
        };
        if (subscription.customer) updateData.stripeCustomerId = String(subscription.customer);
        // Only sync expiry for active/trialing subscriptions — never let incomplete/unpaid events extend membershipExpiry.
        if (expiryTimestamp > 0 && (status === "active" || status === "trialing")) {
          updateData.membershipExpiry = expiryTimestamp;
        }
        if (isPastDue) {
          updateData.membershipStatus = "PAST_DUE";
        } else if (isTerminated) {
          updateData.membershipTier = "STANDARD";
          updateData.membershipStatus = "EXPIRED";
          updateData.membershipAutoRenew = false;
        }
        await userRecord.ref.set(updateData, { merge: true });
        outcome = "SUBSCRIPTION_SYNCED";
        break;
      }

      case "customer.subscription.deleted": {
        const subscription = event.data.object;
        const userRecord = await resolveUserDocForStripeLifecycle(
          subscription.metadata?.userId || subscription.metadata?.uid,
          subscription.customer,
          subscription.id
        );
        if (userRecord) {
          await userRecord.ref.set({
            membershipTier: "STANDARD",
            membershipStatus: "EXPIRED",
            membershipAutoRenew: false,
            lastPaymentStatus: "CANCELED",
            updatedAt: Date.now(),
          }, { merge: true });
          outcome = "SUBSCRIPTION_CANCELED";
        } else {
          outcome = "USER_NOT_FOUND";
        }
        break;
      }

      case "invoice.payment_succeeded": {
        const check = validateStripeInvoicePayment(event.data.object);
        if (!check.valid) {
          console.error(`Stripe invoice.payment_succeeded rejected (${check.reason}).`);
          outcome = `REJECTED_${check.reason}`;
          break;
        }
        const resTx = await applyVerifiedPaymentTransaction({
          userId: check.userId,
          paymentId: check.paymentId,
          provider: "STRIPE",
          paymentKind: "SUBSCRIPTION_PERIOD",
          tier: check.tier,
          billingCycle: check.billingCycle,
          currency: check.currency,
          amount: check.amount,
          autoRenew: true,
          isRenewal: true,
          paymentMethod: "STRIPE_SUBSCRIPTION",
          customerId: check.customerId,
          subscriptionId: check.subscriptionId,
          periodEndMs: check.periodEndMs,
        });
        outcome = resTx.duplicatePayment ? "DUPLICATE_PAYMENT" : (resTx.applied ? "APPLIED" : resTx.reason);
        break;
      }

      case "invoice.payment_failed": {
        const invoice = event.data.object;
        const userRecord = await resolveUserDocForStripeLifecycle(
          invoice.metadata?.userId || invoice.subscription_details?.metadata?.userId,
          invoice.customer,
          invoice.subscription
        );
        if (userRecord) {
          await userRecord.ref.set({
            membershipStatus: "PAST_DUE",
            lastPaymentStatus: "FAILED",
            updatedAt: Date.now(),
          }, { merge: true });
          outcome = "PAYMENT_FAILED_RECORDED";
        } else {
          outcome = "USER_NOT_FOUND";
        }
        break;
      }

      case "charge.refunded": {
        const charge = event.data.object;
        if (charge.refunded !== true) {
          outcome = "PARTIAL_REFUND_IGNORED";
          break;
        }
        const userRecord = await resolveUserDocForStripeLifecycle(
          charge.metadata?.userId || charge.metadata?.uid,
          charge.customer,
          null
        );
        if (userRecord) {
          const paymentRefId = String(charge.payment_intent || charge.id || "").trim();
          const now = Date.now();
          const refundBatch = db.batch();
          refundBatch.set(userRecord.ref, {
            membershipTier: "STANDARD",
            membershipStatus: "REFUNDED",
            membershipAutoRenew: false,
            lastPaymentStatus: "REFUNDED",
            updatedAt: now,
          }, { merge: true });
          if (paymentRefId) {
            refundBatch.set(userRecord.ref.collection("payments").doc(paymentRefId), {
              status: "REFUNDED",
              refundedAt: now,
              updatedAt: now,
            }, { merge: true });
          }
          await refundBatch.commit();
          outcome = "REFUND_RECORDED";
        } else {
          outcome = "USER_NOT_FOUND";
        }
        break;
      }

      default:
        console.log(`Unhandled Stripe event: ${eventType}`);
        outcome = "IGNORED_UNHANDLED";
    }

    await markWebhookProcessed(webhookClaimRef, { outcome });
    return res.status(200).json({ received: true, status: "PROCESSED", outcome });
  } catch (error) {
    console.error("Error handling Stripe webhook:", error);
    await markWebhookFailed(webhookClaimRef, error).catch(() => {});
    return res.status(500).json({ error: "Internal webhook processing error" });
  }
});

/**
 * 1b. HTTPS Callable: Create Stripe PaymentIntent with server-authoritative pricing & paymentKind
 */
exports.createStripePaymentIntent = sensitiveCallable(
  { action: "stripe_payment_intent", maxRequests: 10, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  if (!stripeClient) {
    throw new functions.https.HttpsError(
      "failed-precondition",
      "Stripe secret key is not configured on the server."
    );
  }

  const currency = normalizeCurrency(data?.currency || "EUR");
  if (!currency) {
    throw new functions.https.HttpsError("invalid-argument", "Unsupported currency (EUR or USD only).");
  }
  const paymentKind = normalizePaymentKind(data?.paymentKind);
  if (!paymentKind) {
    throw new functions.https.HttpsError("invalid-argument", "Invalid or missing paymentKind.");
  }
  const price = resolveAuthoritativePrice(data?.tier, data?.billingCycle, currency);
  if (!isCompatibleTierAndKind(price.tier, paymentKind)) {
    throw new functions.https.HttpsError("invalid-argument", "Tier is incompatible with paymentKind.");
  }

  const isRenewal = paymentKind === "SUBSCRIPTION_PERIOD" && Boolean(data?.isRenewal);

  try {
    const intent = await stripeClient.paymentIntents.create({
      amount: price.amountCents,
      currency: price.currency.toLowerCase(),
      automatic_payment_methods: { enabled: true },
      metadata: {
        userId: context.auth.uid,
        tier: price.tier,
        billingCycle: price.billingCycle,
        isRenewal: isRenewal ? "true" : "false",
        paymentKind,
      },
    });

    await db.collection("payment_intents").doc(intent.id).set({
      intentId: intent.id,
      userId: context.auth.uid,
      provider: "STRIPE",
      tier: price.tier,
      billingCycle: price.billingCycle,
      amount: price.amountNum,
      currency: price.currency,
      status: "PENDING",
      paymentKind,
      autoRenew: false,
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    return {
      paymentIntentId: intent.id,
      clientSecret: intent.client_secret,
      amount: price.amountNum,
      amountEur: price.currency === "EUR" ? price.amountNum : null,
      currency: price.currency,
      tier: price.tier,
      billingCycle: price.billingCycle,
      paymentKind,
      autoRenew: false,
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("createStripePaymentIntent failed:", err.message);
    throw new functions.https.HttpsError("internal", "Unable to create Stripe PaymentIntent.");
  }
});

async function getPayPalAccessToken() {
  if (!paypalClientId || !paypalClientSecret) {
    throw new functions.https.HttpsError("failed-precondition", "PayPal server credentials are not configured.");
  }
  const auth = Buffer.from(`${paypalClientId}:${paypalClientSecret}`).toString("base64");
  const resp = await axios.post(
    `${paypalBaseUrl}/v1/oauth2/token`,
    "grant_type=client_credentials",
    {
      headers: {
        Authorization: `Basic ${auth}`,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      timeout: 10000,
    }
  );
  return resp.data.access_token;
}

async function verifyPayPalWebhookSignature(req) {
  if (!paypalWebhookId || !paypalClientId || !paypalClientSecret) {
    console.error("PayPal webhook rejected: missing PAYPAL_WEBHOOK_ID or OAuth credentials.");
    return false;
  }
  const requiredHeaders = [
    "paypal-transmission-id",
    "paypal-transmission-time",
    "paypal-cert-url",
    "paypal-auth-algo",
    "paypal-transmission-sig",
  ];
  for (const h of requiredHeaders) {
    if (!req.headers[h]) return false;
  }

  let certUrl;
  try {
    certUrl = new URL(String(req.headers["paypal-cert-url"] || ""));
  } catch (_err) {
    return false;
  }
  const certHost = certUrl.hostname.toLowerCase();
  if (certUrl.protocol !== "https:" || (certHost !== "paypal.com" && !certHost.endsWith(".paypal.com"))) {
    console.warn("PayPal webhook rejected: untrusted paypal-cert-url host.");
    return false;
  }

  const token = await getPayPalAccessToken();
  const verifyResp = await axios.post(
    `${paypalBaseUrl}/v1/notifications/verify-webhook-signature`,
    {
      transmission_id: req.headers["paypal-transmission-id"],
      transmission_time: req.headers["paypal-transmission-time"],
      cert_url: req.headers["paypal-cert-url"],
      auth_algo: req.headers["paypal-auth-algo"],
      transmission_sig: req.headers["paypal-transmission-sig"],
      webhook_id: paypalWebhookId,
      webhook_event: req.body,
    },
    {
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      timeout: 10000,
    }
  );
  return verifyResp.data?.verification_status === "SUCCESS";
}

/**
 * 2a. HTTPS Callable: Create PayPal Order v2 (server-authoritative EUR/USD pricing & paymentKind)
 */
exports.createPayPalOrder = sensitiveCallable(
  { action: "paypal_create_order", maxRequests: 15, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const currency = normalizeCurrency(data?.currency || "EUR");
  if (!currency) {
    throw new functions.https.HttpsError("invalid-argument", "Unsupported currency (EUR or USD only).");
  }
  const defaultKind = String(data?.tier || "").trim().toUpperCase() === "PDF_UNLOCK" ? "PDF_UNLOCK" : "SUBSCRIPTION_PERIOD";
  const paymentKind = normalizePaymentKind(data?.paymentKind || defaultKind);
  if (!paymentKind) {
    throw new functions.https.HttpsError("invalid-argument", "Invalid paymentKind.");
  }
  const price = resolveAuthoritativePrice(data?.tier, data?.billingCycle, currency);
  if (!isCompatibleTierAndKind(price.tier, paymentKind)) {
    throw new functions.https.HttpsError("invalid-argument", "Tier is incompatible with paymentKind.");
  }

  try {
    const token = await getPayPalAccessToken();
    const orderResp = await axios.post(
      `${paypalBaseUrl}/v2/checkout/orders`,
      {
        intent: "CAPTURE",
        purchase_units: [
          {
            custom_id: `${context.auth.uid}|${price.tier}|${price.billingCycle}|${paymentKind}`,
            description: `IDMuslim ${price.tier} (${price.billingCycle})`,
            amount: {
              currency_code: price.currency,
              value: price.amountStr,
            },
          },
        ],
        application_context: {
          brand_name: "IDMuslim",
          user_action: "PAY_NOW",
          return_url: "https://idmuslim.app/paypal/return",
          cancel_url: "https://idmuslim.app/paypal/cancel",
        },
      },
      {
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        timeout: 10000,
      }
    );

    const approveLink = (orderResp.data.links || []).find((l) => l.rel === "approve");
    return {
      orderId: orderResp.data.id,
      approvalUrl: approveLink ? approveLink.href : null,
      status: orderResp.data.status,
      currency: price.currency,
      amount: price.amountNum,
      paymentKind,
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("createPayPalOrder failed:", err.message);
    throw new functions.https.HttpsError("internal", "Unable to create PayPal order.");
  }
});

/**
 * 2b. HTTPS Callable: Capture Approved PayPal Order & Atomically Sync Entitlement
 */
exports.capturePayPalOrder = sensitiveCallable(
  { action: "paypal_capture_order", maxRequests: 15, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const orderId = String(data?.orderId || "").trim();
  if (!orderId || isSyntheticPaymentReference(orderId) || !/^[A-Za-z0-9_-]{6,64}$/.test(orderId)) {
    throw new functions.https.HttpsError("invalid-argument", "Invalid or missing PayPal orderId.");
  }

  try {
    const token = await getPayPalAccessToken();
    const captureResp = await axios.post(
      `${paypalBaseUrl}/v2/checkout/orders/${encodeURIComponent(orderId)}/capture`,
      {},
      {
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        timeout: 10000,
      }
    );

    const captureData = captureResp.data;
    const status = String(captureData.status || "").toUpperCase();
    if (status !== "COMPLETED") {
      throw new functions.https.HttpsError("failed-precondition", `PayPal order status is ${status}`);
    }

    const purchaseUnit = captureData.purchase_units?.[0] || {};
    const capture = purchaseUnit.payments?.captures?.[0] || {};
    if (String(capture.status || "").toUpperCase() !== "COMPLETED") {
      throw new functions.https.HttpsError("failed-precondition", "PayPal capture is not completed.");
    }

    const customId = String(purchaseUnit.custom_id || capture.custom_id || "");
    const [orderUid, orderTierRaw, orderCycleRaw, orderKindRaw] = customId.split("|").map((s) => (s || "").trim());

    if (!orderUid || orderUid !== context.auth.uid) {
      throw new functions.https.HttpsError("permission-denied", "PayPal order does not belong to authenticated user.");
    }

    const capturedCurrency = normalizeCurrency(capture.amount?.currency_code);
    if (!capturedCurrency) {
      throw new functions.https.HttpsError("failed-precondition", "Unsupported captured currency.");
    }

    const price = resolveAuthoritativePrice(orderTierRaw, orderCycleRaw, capturedCurrency);
    const defaultKind = price.tier === "PDF_UNLOCK" ? "PDF_UNLOCK" : "SUBSCRIPTION_PERIOD";
    const paymentKind = normalizePaymentKind(orderKindRaw || defaultKind);
    if (!paymentKind || !isCompatibleTierAndKind(price.tier, paymentKind)) {
      throw new functions.https.HttpsError("failed-precondition", "Invalid order paymentKind.");
    }

    const capturedAmount = capture.amount?.value;
    if (!isValidAmountMatch(capturedAmount, price.amountStr)) {
      throw new functions.https.HttpsError("failed-precondition", "Captured amount mismatch.");
    }

    const isRenewal = paymentKind === "SUBSCRIPTION_PERIOD" && Boolean(data?.isRenewal);
    const captureTxId = String(capture.id || orderId).trim();
    const resTx = await applyVerifiedPaymentTransaction({
      userId: context.auth.uid,
      paymentId: captureTxId,
      provider: "PAYPAL",
      paymentKind,
      tier: price.tier,
      billingCycle: price.billingCycle,
      currency: price.currency,
      amount: price.amountNum,
      autoRenew: false, // One-time order capture (intent: "CAPTURE") must NOT enable automatic renewal.
      isRenewal,
      paymentMethod: "PAYPAL",
      subscriptionId: orderId,
    });

    if (resTx.duplicatePayment) {
      return {
        status: "ALREADY_CAPTURED",
        orderId,
        captureId: captureTxId,
        tier: price.tier,
        billingCycle: price.billingCycle,
        paymentKind,
        currency: price.currency,
        expiryTimestamp: resTx.expiryTimestamp,
        autoRenew: false,
      };
    }

    return {
      status,
      orderId,
      captureId: captureTxId,
      tier: price.tier,
      billingCycle: price.billingCycle,
      paymentKind,
      currency: price.currency,
      expiryTimestamp: resTx.expiryTimestamp,
      autoRenew: false,
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("capturePayPalOrder failed:", err.message);
    throw new functions.https.HttpsError("internal", "Unable to capture PayPal order.");
  }
});

/**
 * 2b-bis. HTTPS Callable: Verify a real PayPal Order v2 directly with PayPal API.
 * Used by PayPal Hosted Checkout & return screens. Never accepts synthetic/invented IDs
 * and never activates paid membership unless PayPal confirms status COMPLETED.
 */
exports.verifyPayPalOrder = sensitiveCallable(
  { action: "paypal_verify_order", maxRequests: 15, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const orderId = String(data?.orderId || "").trim();
  if (!orderId || isSyntheticPaymentReference(orderId) || !/^[A-Za-z0-9_-]{6,64}$/.test(orderId)) {
    return {
      confirmed: false,
      status: "INVALID_REFERENCE",
      message: "Paiement non confirmé : référence PayPal invalide.",
    };
  }

  try {
    const token = await getPayPalAccessToken();
    const orderResp = await axios.get(
      `${paypalBaseUrl}/v2/checkout/orders/${encodeURIComponent(orderId)}`,
      {
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        timeout: 12000,
      }
    );

    const orderData = orderResp.data || {};
    const status = String(orderData.status || "UNKNOWN").toUpperCase();
    if (status !== "COMPLETED") {
      return {
        confirmed: false,
        orderId,
        status,
        message: "Paiement non confirmé",
      };
    }

    const purchaseUnit = orderData.purchase_units?.[0] || {};
    const capture = purchaseUnit.payments?.captures?.[0] || {};
    const captureStatus = String(capture.status || "").toUpperCase();
    if (captureStatus !== "COMPLETED") {
      return {
        confirmed: false,
        orderId,
        status: captureStatus || status,
        message: "Paiement non confirmé",
      };
    }

    const customId = String(purchaseUnit.custom_id || capture.custom_id || "");
    const parsedCustom = parsePayPalCustomId(customId);
    if (!parsedCustom.userId || parsedCustom.userId !== context.auth.uid) {
      throw new functions.https.HttpsError("permission-denied", "PayPal order does not belong to authenticated user.");
    }

    const capturedCurrency = normalizeCurrency(capture.amount?.currency_code);
    if (!capturedCurrency) {
      throw new functions.https.HttpsError("failed-precondition", "Unsupported captured currency.");
    }

    const price = resolveAuthoritativePrice(parsedCustom.tierRaw, parsedCustom.cycleRaw, capturedCurrency);
    const defaultKind = price.tier === "PDF_UNLOCK" ? "PDF_UNLOCK" : "SUBSCRIPTION_PERIOD";
    const paymentKind = normalizePaymentKind(parsedCustom.paymentKindRaw || defaultKind);
    if (!paymentKind || !isCompatibleTierAndKind(price.tier, paymentKind)) {
      throw new functions.https.HttpsError("failed-precondition", "Invalid order paymentKind.");
    }

    if (!isValidAmountMatch(capture.amount?.value, price.amountStr)) {
      throw new functions.https.HttpsError("failed-precondition", "Captured amount mismatch.");
    }

    const captureTxId = String(capture.id || orderId).trim();
    const resTx = await applyVerifiedPaymentTransaction({
      userId: context.auth.uid,
      paymentId: captureTxId,
      provider: "PAYPAL",
      paymentKind,
      tier: price.tier,
      billingCycle: price.billingCycle,
      currency: price.currency,
      amount: price.amountNum,
      autoRenew: false,
      isRenewal: false,
      paymentMethod: "PAYPAL",
      subscriptionId: orderId,
    });

    if (!resTx.applied && !resTx.duplicatePayment) {
      return {
        confirmed: false,
        orderId,
        status: resTx.reason || "NOT_APPLIED",
        message: "Paiement non confirmé",
      };
    }

    return {
      confirmed: true,
      status: "COMPLETED",
      duplicate: Boolean(resTx.duplicatePayment),
      orderId,
      captureId: captureTxId,
      tier: price.tier,
      billingCycle: price.billingCycle,
      paymentKind,
      currency: price.currency,
      amount: price.amountNum,
      expiryTimestamp: resTx.expiryTimestamp || null,
      autoRenew: false,
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("verifyPayPalOrder failed:", err.response?.data?.message || err.message);
    if (err.response?.status === 404) {
      return {
        confirmed: false,
        orderId,
        status: "NOT_FOUND",
        message: "Paiement non confirmé",
      };
    }
    throw new functions.https.HttpsError("internal", "Unable to verify PayPal order.");
  }
});

const PAYPAL_PLAN_CACHE = new Map();
const PAYPAL_PLAN_CACHE_TTL_MS = 5 * 60 * 1000;
const PAYPAL_SUBSCRIPTION_RETURN_URL = "https://idmuslim.app/paypal/subscription/return";
const PAYPAL_SUBSCRIPTION_CANCEL_URL = "https://idmuslim.app/paypal/subscription/cancel";

async function fetchLivePayPalPlanPricing(planId) {
  const cleanPlanId = String(planId || "").trim();
  if (!cleanPlanId || !/^[A-Za-z0-9_-]{6,64}$/.test(cleanPlanId)) {
    return null;
  }
  const cached = PAYPAL_PLAN_CACHE.get(cleanPlanId);
  if (cached && (Date.now() - cached.fetchedAtMs) < PAYPAL_PLAN_CACHE_TTL_MS) {
    return cached.data;
  }
  const token = await getPayPalAccessToken();
  const resp = await axios.get(
    `${paypalBaseUrl}/v1/billing/plans/${encodeURIComponent(cleanPlanId)}`,
    {
      headers: {
        Authorization: `Bearer ${token}`,
        "Content-Type": "application/json",
      },
      timeout: 10000,
    }
  );
  const parsed = extractPayPalPlanPricing(resp.data);
  if (parsed) {
    PAYPAL_PLAN_CACHE.set(cleanPlanId, { fetchedAtMs: Date.now(), data: parsed });
  }
  return parsed;
}

async function upsertSubscriptionRecord(uid, subscriptionId, fields, userUpdatePayload = null) {
  if (!uid || !subscriptionId) return;
  const cleanSubId = String(subscriptionId).trim();
  const now = Date.now();
  const payload = {
    uid,
    subscriptionId: cleanSubId,
    updatedAt: now,
    ...fields,
  };
  const batch = db.batch();
  const userRef = db.collection("users").doc(uid);
  batch.set(userRef.collection("subscriptions").doc(cleanSubId), payload, { merge: true });
  batch.set(db.collection("paypal_subscriptions").doc(cleanSubId), payload, { merge: true });
  if (userUpdatePayload && Object.keys(userUpdatePayload).length > 0) {
    batch.set(userRef, userUpdatePayload, { merge: true });
  }
  await batch.commit();
}

/**
 * Resolves authoritative PayPal subscription ownership (`uid`, `planId`, `customId`)
 * from `paypal_subscriptions/{billingAgreementId}` and, if incomplete, directly from
 * PayPal's `/v1/billing/subscriptions/{id}` API. Required because real PayPal Live
 * Subscriptions v1 `PAYMENT.SALE.*` webhooks frequently omit `resource.plan_id`.
 */
async function resolveSubscriptionContextFromBillingAgreement(billingAgreementId) {
  const cleanId = String(billingAgreementId || "").trim();
  if (!cleanId || !/^[A-Za-z0-9_-]{6,64}$/.test(cleanId)) {
    return null;
  }
  let storedUid = "";
  let storedPlanId = "";
  let storedCustomId = "";
  try {
    const snap = await db.collection("paypal_subscriptions").doc(cleanId).get();
    if (snap.exists) {
      const data = snap.data() || {};
      storedUid = String(data.uid || "").trim();
      storedPlanId = String(data.planId || "").trim();
      storedCustomId = String(data.customId || "").trim();
    }
  } catch (err) {
    console.warn("Unable to read paypal_subscriptions doc:", err.message);
  }

  if (storedUid && storedPlanId && storedCustomId) {
    return { subscriptionId: cleanId, uid: storedUid, planId: storedPlanId, customId: storedCustomId, source: "FIRESTORE" };
  }

  try {
    const token = await getPayPalAccessToken();
    const subResp = await axios.get(
      `${paypalBaseUrl}/v1/billing/subscriptions/${encodeURIComponent(cleanId)}`,
      {
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        timeout: 12000,
      }
    );
    const subData = subResp.data || {};
    const apiCustomId = String(subData.custom_id || "").trim();
    const apiPlanId = String(subData.plan_id || "").trim();
    const apiUid = parsePayPalCustomId(apiCustomId).userId || storedUid;
    return {
      subscriptionId: cleanId,
      uid: apiUid,
      planId: apiPlanId || storedPlanId,
      customId: apiCustomId || storedCustomId,
      source: "PAYPAL_API",
    };
  } catch (err) {
    console.warn("Unable to resolve subscription from PayPal API:", err.message);
    if (storedUid || storedPlanId || storedCustomId) {
      return { subscriptionId: cleanId, uid: storedUid, planId: storedPlanId, customId: storedCustomId, source: "FIRESTORE_PARTIAL" };
    }
    return null;
  }
}

/**
 * 2c. HTTPS Callable: Fetch real PayPal Billing Plan details (price, currency, cycle, status)
 */
exports.getPayPalPlanDetails = sensitiveCallable(
  { action: "paypal_plan_details", maxRequests: 30, windowMs: 5 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const subscriptionType = String(data?.subscriptionType || "WAQF_ANNUAL").trim().toUpperCase();
  const planId = resolvePayPalPlanIdForType(subscriptionType, process.env);
  if (!planId) {
    throw new functions.https.HttpsError("invalid-argument", "Unsupported subscription type.");
  }
  try {
    const planDetails = await fetchLivePayPalPlanPricing(planId);
    if (!planDetails) {
      throw new functions.https.HttpsError("not-found", "Unable to read billing cycle from PayPal plan.");
    }
    return {
      ...planDetails,
      planId,
      type: subscriptionType,
      environment: paypalEnvironment,
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("getPayPalPlanDetails failed:", err.message);
    throw new functions.https.HttpsError("failed-precondition", "PayPal plan details unavailable. Check server PayPal credentials.");
  }
});

/**
 * 2d. HTTPS Callable: Create a PayPal Live Billing Subscription for any of the 4 configured plans
 *     (EMERALD_MONTHLY, EMERALD_ANNUAL, WAQF_MONTHLY, WAQF_ANNUAL)
 */
exports.createPayPalSubscription = sensitiveCallable(
  { action: "paypal_create_sub", maxRequests: 10, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const uid = context.auth.uid;
  const subscriptionType = String(data?.subscriptionType || "WAQF_ANNUAL").trim().toUpperCase();
  const planMeta = PAYPAL_SUBSCRIPTION_PLAN_META[subscriptionType];
  if (!planMeta) {
    throw new functions.https.HttpsError(
      "invalid-argument",
      "Unsupported subscription type. Allowed: EMERALD_MONTHLY, EMERALD_ANNUAL, WAQF_MONTHLY, WAQF_ANNUAL."
    );
  }
  const planId = resolvePayPalPlanIdForType(subscriptionType, process.env);
  if (!planId) {
    throw new functions.https.HttpsError(
      "failed-precondition",
      `PayPal plan ID (${planMeta.envKey}) is not configured on the server.`
    );
  }

  const trackingPrefix = planMeta.tier === "EMERALD" ? "EMR" : "WAQF";
  const trackingId = `${trackingPrefix}-${crypto.randomUUID()}`;
  const customId = `${uid}|${planMeta.tier}|${planMeta.billingCycle}|SUBSCRIPTION_PERIOD|${trackingId}`.slice(0, 127);

  try {
    const token = await getPayPalAccessToken();
    const planDetails = await fetchLivePayPalPlanPricing(planId);
    if (!planDetails || planDetails.status !== "ACTIVE") {
      throw new functions.https.HttpsError(
        "failed-precondition",
        "PayPal Live plan pricing is unavailable or plan is not ACTIVE."
      );
    }

    const subResp = await axios.post(
      `${paypalBaseUrl}/v1/billing/subscriptions`,
      {
        plan_id: planId,
        custom_id: customId,
        application_context: {
          brand_name: "IDMuslim",
          locale: "fr-FR",
          shipping_preference: "NO_SHIPPING",
          user_action: "SUBSCRIBE_NOW",
          return_url: `${PAYPAL_SUBSCRIPTION_RETURN_URL}?type=${encodeURIComponent(subscriptionType)}&tracking=${encodeURIComponent(trackingId)}`,
          cancel_url: `${PAYPAL_SUBSCRIPTION_CANCEL_URL}?type=${encodeURIComponent(subscriptionType)}&tracking=${encodeURIComponent(trackingId)}`,
        },
      },
      {
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
          "PayPal-Request-Id": trackingId,
        },
        timeout: 12000,
      }
    );

    const subData = subResp.data || {};
    const subscriptionId = String(subData.id || "").trim();
    const approvalLink = (subData.links || []).find((l) => l.rel === "approve");
    if (!subscriptionId || !approvalLink?.href) {
      throw new functions.https.HttpsError("internal", "PayPal did not return a valid subscription approval link.");
    }

    const now = Date.now();
    await upsertSubscriptionRecord(
      uid,
      subscriptionId,
      {
        planId,
        type: subscriptionType,
        tier: planMeta.tier,
        billingCycle: planMeta.billingCycle,
        trackingId,
        currency: planDetails?.currency || null,
        amount: planDetails?.amountNum || null,
        status: String(subData.status || "APPROVAL_PENDING").toUpperCase(),
        customId,
        environment: paypalEnvironment,
        createdAt: now,
      },
      {
        paypalSubscriptionId: subscriptionId,
        paypalPlanId: planId,
        paypalSubscriptionStatus: "APPROVAL_PENDING",
        updatedAt: now,
      }
    );

    return {
      subscriptionId,
      approvalUrl: approvalLink.href,
      status: String(subData.status || "APPROVAL_PENDING").toUpperCase(),
      planId,
      type: subscriptionType,
      trackingId,
      currency: planDetails?.currency || null,
      amount: planDetails?.amountNum || null,
      environment: paypalEnvironment,
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("createPayPalSubscription failed:", err.response?.data?.message || err.message);
    throw new functions.https.HttpsError("internal", "Unable to create PayPal subscription.");
  }
});

/**
 * 2e. HTTPS Callable: Verify PayPal subscription status & completed payment directly with PayPal API.
 * Never trusts client status; requires a verified COMPLETED payment transaction before granting paid tier.
 */
exports.verifyPayPalSubscription = sensitiveCallable(
  { action: "paypal_verify_sub", maxRequests: 10, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const uid = context.auth.uid;
  const requestedSubId = String(data?.subscriptionId || "").trim();
  const canPrefetchSub = Boolean(requestedSubId) && !isSyntheticPaymentReference(requestedSubId) && /^[A-Za-z0-9_-]{6,64}$/.test(requestedSubId);
  const [userSnap, prefetchedSubSnap] = await Promise.all([
    db.collection("users").doc(uid).get(),
    canPrefetchSub ? db.collection("paypal_subscriptions").doc(requestedSubId).get() : Promise.resolve(null),
  ]);
  const userData = userSnap.exists ? (userSnap.data() || {}) : {};
  let subscriptionId = requestedSubId;
  if (!subscriptionId) {
    subscriptionId = String(userData.paypalSubscriptionId || "").trim();
  }
  if (!subscriptionId || isSyntheticPaymentReference(subscriptionId) || !/^[A-Za-z0-9_-]{6,64}$/.test(subscriptionId)) {
    throw new functions.https.HttpsError("invalid-argument", "Missing or invalid PayPal subscriptionId.");
  }

  const requestedType = String(data?.expectedType || "").trim().toUpperCase();
  const requestedPlanId = String(data?.expectedPlanId || "").trim();
  const requestedTrackingId = String(data?.trackingId || "").trim().slice(0, 128);

  const planIdMap = buildPayPalPlanIdMap(process.env);
  let expectedPlanId = requestedPlanId;
  if (requestedType === "WAQF_ANNUAL") {
    const resolvedWaqfPlanId = resolvePayPalPlanIdForType("WAQF_ANNUAL", process.env);
    if (!resolvedWaqfPlanId) {
      throw new functions.https.HttpsError("failed-precondition", "PAYPAL_PLAN_WAQF_ANNUAL is not configured on the server.");
    }
    if (requestedPlanId && requestedPlanId !== resolvedWaqfPlanId) {
      throw new functions.https.HttpsError("failed-precondition", "Requested plan does not match the configured Waqf Annual plan.");
    }
    expectedPlanId = resolvedWaqfPlanId;
  }

  try {
    const storedSubSnap = prefetchedSubSnap || await db.collection("paypal_subscriptions").doc(subscriptionId).get();
    const storedRecord = storedSubSnap.exists ? (storedSubSnap.data() || {}) : null;
    if (storedRecord?.uid && String(storedRecord.uid).trim() !== uid) {
      throw new functions.https.HttpsError("permission-denied", "Subscription does not belong to authenticated user.");
    }

    const token = await getPayPalAccessToken();
    const subResp = await axios.get(
      `${paypalBaseUrl}/v1/billing/subscriptions/${encodeURIComponent(subscriptionId)}`,
      {
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json",
        },
        timeout: 12000,
      }
    );

    const subData = subResp.data || {};
    const planId = String(subData.plan_id || "").trim();
    const mappedPlan = planIdMap[planId] || null;
    if (!mappedPlan) {
      throw new functions.https.HttpsError("failed-precondition", "Unrecognized PayPal billing plan.");
    }

    const nowMs = Date.now();
    const rawStartIso = subData.start_time || subData.create_time || "";
    const parsedStartMs = rawStartIso ? Date.parse(rawStartIso) : NaN;
    const maxLookbackMs = nowMs - (3 * 365 * 86400000 - 86400000);
    const safeStartMs = Number.isFinite(parsedStartMs)
      ? Math.max(Math.min(parsedStartMs, nowMs - 60_000), maxLookbackMs)
      : (nowMs - 366 * 86400000);
    const startIso = new Date(safeStartMs).toISOString();
    const endIso = new Date(nowMs + 86400000).toISOString();

    let transactions = [];
    let transactionsUnavailable = false;
    try {
      const txResp = await axios.get(
        `${paypalBaseUrl}/v1/billing/subscriptions/${encodeURIComponent(subscriptionId)}/transactions`,
        {
          params: { start_time: startIso, end_time: endIso },
          headers: {
            Authorization: `Bearer ${token}`,
            "Content-Type": "application/json",
          },
          timeout: 12000,
        }
      );
      transactions = Array.isArray(txResp.data?.transactions) ? txResp.data.transactions : [];
    } catch (txErr) {
      transactionsUnavailable = true;
      console.warn("Unable to fetch PayPal subscription transactions:", txErr.message);
    }

    const planDetails = await fetchLivePayPalPlanPricing(planId);
    const existingPaymentsById = {};
    const completedCandidateIds = transactions
      .filter((t) => String(t?.status || "").toUpperCase() === "COMPLETED" && !isSyntheticPaymentReference(t?.id))
      .map((t) => String(t.id).trim())
      .slice(0, 5);
    if (completedCandidateIds.length > 0) {
      const candidateRefs = completedCandidateIds.map((txId) =>
        db.collection("users").doc(uid).collection("payments").doc(txId)
      );
      const paymentSnaps = await db.getAll(...candidateRefs);
      paymentSnaps.forEach((snap) => {
        if (snap.exists) {
          existingPaymentsById[snap.id] = snap.data() || {};
        }
      });
    }

    const evaluation = evaluatePayPalSubscriptionVerification({
      subscription: subData,
      transactions,
      transactionsUnavailable,
      planDetails,
      mappedPlan,
      authenticatedUid: uid,
      storedRecord,
      expectedPlanId,
      expectedTrackingId: requestedTrackingId,
      existingPaymentsById,
      currentMembershipExpiryMs: Number(userData.membershipExpiry || 0),
      nowMs,
    });

    if (!evaluation.ok) {
      throw new functions.https.HttpsError(evaluation.errorCode || "failed-precondition", evaluation.reason);
    }

    let paymentConfirmed = evaluation.paymentConfirmed;
    let effectiveStatus = evaluation.effectiveStatus;
    let expiryTimestamp = evaluation.expiryTimestamp;
    let autoRenew = evaluation.autoRenew;

    if (evaluation.userAction === "APPLY_PAYMENT" && evaluation.transactionId) {
      const priorPaymentsSnap = await db.collection("users").doc(uid).collection("payments")
        .where("subscriptionId", "==", subscriptionId)
        .where("status", "==", "COMPLETED")
        .select()
        .limit(2)
        .get();
      const hasDifferentPriorCompletedPayment = priorPaymentsSnap.docs.some((d) => d.id !== evaluation.transactionId);

      const resTx = await applyVerifiedPaymentTransaction({
        userId: uid,
        paymentId: evaluation.transactionId,
        provider: "PAYPAL",
        paymentKind: "SUBSCRIPTION_PERIOD",
        tier: evaluation.tier,
        billingCycle: evaluation.billingCycle,
        currency: evaluation.txCurrency,
        amount: evaluation.txAmount,
        autoRenew: evaluation.paypalStatus === "ACTIVE",
        isRenewal: hasDifferentPriorCompletedPayment,
        paymentMethod: "PAYPAL",
        subscriptionId,
        planId: evaluation.planId,
        periodEndMs: expiryTimestamp,
      });
      paymentConfirmed = Boolean(resTx.applied || resTx.duplicatePayment);
      if (paymentConfirmed) {
        effectiveStatus = "ACTIVE";
        autoRenew = evaluation.paypalStatus === "ACTIVE";
        if (resTx.expiryTimestamp) expiryTimestamp = resTx.expiryTimestamp;
      } else {
        effectiveStatus = "ACTIVATED_AWAITING_PAYMENT";
        autoRenew = false;
      }
    }

    const lastVerifiedAt = Date.now();
    let userUpdatePayload = null;
    if (evaluation.userAction === "EXPIRE") {
      userUpdatePayload = {
        membershipTier: "STANDARD",
        membershipStatus: "EXPIRED",
        membershipAutoRenew: false,
        paypalSubscriptionId: subscriptionId,
        paypalPlanId: evaluation.planId,
        paypalSubscriptionStatus: evaluation.paypalStatus,
        updatedAt: lastVerifiedAt,
      };
    } else if (evaluation.userAction === "CANCEL_AT_PERIOD_END") {
      userUpdatePayload = {
        membershipStatus: "CANCELED_AT_PERIOD_END",
        membershipAutoRenew: false,
        paypalSubscriptionId: subscriptionId,
        paypalPlanId: evaluation.planId,
        paypalSubscriptionStatus: evaluation.paypalStatus,
        updatedAt: lastVerifiedAt,
      };
    } else if (evaluation.userAction === "SUSPEND") {
      userUpdatePayload = {
        membershipStatus: "SUSPENDED",
        membershipAutoRenew: false,
        paypalSubscriptionId: subscriptionId,
        paypalPlanId: evaluation.planId,
        paypalSubscriptionStatus: evaluation.paypalStatus,
        updatedAt: lastVerifiedAt,
      };
    } else if (evaluation.userAction === "REFUND") {
      userUpdatePayload = {
        membershipTier: "STANDARD",
        membershipStatus: "REFUNDED",
        membershipAutoRenew: false,
        paypalSubscriptionId: subscriptionId,
        paypalPlanId: evaluation.planId,
        paypalSubscriptionStatus: "REFUNDED",
        updatedAt: lastVerifiedAt,
      };
    } else if (!paymentConfirmed) {
      userUpdatePayload = {
        paypalSubscriptionId: subscriptionId,
        paypalPlanId: evaluation.planId,
        paypalSubscriptionStatus: effectiveStatus,
        updatedAt: lastVerifiedAt,
      };
    }

    await upsertSubscriptionRecord(
      uid,
      subscriptionId,
      {
        planId: evaluation.planId,
        type: evaluation.subscriptionType,
        tier: evaluation.tier,
        billingCycle: evaluation.billingCycle,
        trackingId: evaluation.trackingId,
        customId: String(subData.custom_id || "").trim() || storedRecord?.customId || null,
        status: effectiveStatus,
        paypalStatus: evaluation.paypalStatus,
        paymentConfirmed,
        refunded: evaluation.refunded,
        priceMismatch: evaluation.priceMismatch,
        transactionsUnavailable: evaluation.transactionsUnavailable,
        autoRenew,
        currency: evaluation.planCurrency,
        amount: evaluation.planAmount,
        lastPaymentAmount: evaluation.txAmount,
        lastPaymentCurrency: evaluation.txCurrency,
        nextRenewalTimestamp: expiryTimestamp,
        lastTransactionId: evaluation.transactionId,
        lastVerifiedAt,
      },
      userUpdatePayload
    );

    let verificationMessage = null;
    if (evaluation.priceMismatch) {
      verificationMessage = "PAYMENT_MISMATCH: transaction amount or currency does not match the live PayPal plan.";
    } else if (evaluation.refunded) {
      verificationMessage = "REFUNDED: the subscription payment has been refunded.";
    } else if (evaluation.transactionsUnavailable) {
      verificationMessage = "TRANSACTIONS_UNAVAILABLE: unable to confirm payment transactions with PayPal right now.";
    } else if (effectiveStatus === "ACTIVATED_AWAITING_PAYMENT") {
      verificationMessage = "ACTIVATED_AWAITING_PAYMENT: PayPal approval received, awaiting completed payment confirmation.";
    }

    return {
      subscriptionId,
      planId: evaluation.planId,
      type: evaluation.subscriptionType,
      status: effectiveStatus,
      paypalStatus: evaluation.paypalStatus,
      paymentConfirmed,
      refunded: evaluation.refunded,
      priceMismatch: evaluation.priceMismatch,
      transactionsUnavailable: evaluation.transactionsUnavailable,
      trackingId: evaluation.trackingId,
      currency: evaluation.planCurrency,
      amount: evaluation.planAmount,
      lastTransactionId: evaluation.transactionId,
      lastPaymentAmount: evaluation.txAmount,
      lastPaymentCurrency: evaluation.txCurrency,
      lastVerifiedAt,
      nextRenewalTimestamp: expiryTimestamp,
      autoRenew,
      verificationMessage,
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("verifyPayPalSubscription failed:", err.response?.data?.message || err.message);
    throw new functions.https.HttpsError("internal", "Unable to verify PayPal subscription.");
  }
});

/**
 * 2f. HTTP Cloud Function: PayPal Webhook Listener
 * Endpoint: https://<region>-<project-id>.cloudfunctions.net/paypalWebhook
 */
exports.paypalWebhook = functions.https.onRequest(async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
  }
  if (!(await enforceHttpRateLimit(req, res, "paypal_webhook", 120, 60000))) {
    return;
  }

  let webhookClaimRef = null;
  try {
    const isValidSig = await verifyPayPalWebhookSignature(req);
    if (!isValidSig) {
      console.error("PayPal Webhook signature verification failed.");
      return res.status(401).json({ error: "Invalid PayPal webhook signature" });
    }

    const event = req.body || {};
    const eventType = event.event_type;
    console.log(`Received verified PayPal Webhook Event: ${eventType}`);

    const claim = await claimWebhookEvent("webhook_logs", event.id, {
      provider: "PAYPAL",
      eventType: String(eventType || ""),
    });
    if (claim.invalidEventId) {
      return res.status(400).json({ error: "Missing PayPal event ID" });
    }
    webhookClaimRef = claim.ref;
    if (!claim.claimed) {
      return res.status(200).json({
        received: true,
        duplicate: Boolean(claim.duplicate),
        retryExhausted: Boolean(claim.retryExhausted),
      });
    }

    const planIdMap = buildPayPalPlanIdMap(process.env);
    const billingAgreementId = String(event.resource?.billing_agreement_id || "").trim();
    const incomingPlanId = String(event.resource?.plan_id || "").trim();
    const hasIncomingCustom = Boolean(event.resource?.custom_id || event.resource?.custom);

    let resolvedSubscription = null;
    if (billingAgreementId && (!incomingPlanId || !hasIncomingCustom)) {
      resolvedSubscription = await resolveSubscriptionContextFromBillingAgreement(billingAgreementId);
    }

    const effectivePlanId = incomingPlanId || String(resolvedSubscription?.planId || "").trim();
    let livePlanPricing = null;
    if (
      String(eventType || "").toUpperCase() === "PAYMENT.SALE.COMPLETED" &&
      effectivePlanId &&
      planIdMap[effectivePlanId]
    ) {
      livePlanPricing = await fetchLivePayPalPlanPricing(effectivePlanId);
      if (!livePlanPricing || livePlanPricing.status !== "ACTIVE") {
        throw new Error(`Live PayPal plan pricing unavailable for ${effectivePlanId}`);
      }
    }

    const classified = classifyPayPalWebhookEvent(event, planIdMap, livePlanPricing, resolvedSubscription);
    let outcome = classified.action;

    if (!classified.valid) {
      console.error(`PayPal webhook ${event.id} rejected (${classified.reason}).`);
      outcome = `REJECTED_${classified.reason}`;
    } else {
      const userRecord = await resolveUserDocByUid(classified.userId);
      if (!userRecord && classified.action !== "IGNORE_UNHANDLED") {
        outcome = "USER_NOT_FOUND";
      } else {
        switch (classified.action) {
          case "MARK_ACTIVATED_AWAITING_PAYMENT": {
            // Do NOT activate paid membership on subscription activation alone — require verified payment proof.
            // Out-of-order guard: if a confirmed payment or terminal state was already recorded, do not downgrade it.
            const nextMs = classified.nextBillingTime ? Date.parse(classified.nextBillingTime) : null;
            let alreadyConfirmedOrTerminal = false;
            if (classified.subscriptionId) {
              const existingSubSnap = await db.collection("paypal_subscriptions").doc(classified.subscriptionId).get();
              if (existingSubSnap.exists) {
                const existingSub = existingSubSnap.data() || {};
                const existingStatus = String(existingSub.status || "").toUpperCase();
                alreadyConfirmedOrTerminal = Boolean(existingSub.paymentConfirmed) ||
                  ["ACTIVE", "REFUNDED", "CANCELLED", "CANCELED_AT_PERIOD_END", "EXPIRED", "SUSPENDED"].includes(existingStatus);
              }
            }
            if (alreadyConfirmedOrTerminal) {
              outcome = "SKIPPED_OUT_OF_ORDER_ACTIVATED";
              break;
            }
            const userActivationPayload = {
              paypalSubscriptionId: classified.subscriptionId || null,
              paypalSubscriptionStatus: "ACTIVATED_AWAITING_PAYMENT",
              ...(classified.planId ? { paypalPlanId: classified.planId } : {}),
              updatedAt: Date.now(),
            };
            if (classified.subscriptionId) {
              await upsertSubscriptionRecord(
                classified.userId,
                classified.subscriptionId,
                {
                  planId: classified.planId || null,
                  type: classified.subscriptionType || "WAQF_ANNUAL",
                  trackingId: classified.trackingId || null,
                  status: "ACTIVATED_AWAITING_PAYMENT",
                  paypalStatus: "ACTIVE",
                  ...(nextMs && Number.isFinite(nextMs) ? { nextRenewalTimestamp: nextMs } : {}),
                },
                userActivationPayload
              );
            } else {
              await userRecord.ref.set(userActivationPayload, { merge: true });
            }
            break;
          }

          case "APPLY_VERIFIED_PAYMENT": {
            const resTx = await applyVerifiedPaymentTransaction({
              userId: classified.userId,
              paymentId: classified.transactionId,
              provider: "PAYPAL",
              paymentKind: classified.paymentKind,
              tier: classified.tier,
              billingCycle: classified.billingCycle,
              currency: classified.currency,
              amount: classified.amount,
              autoRenew: classified.autoRenew,
              isRenewal: classified.isRenewal,
              paymentMethod: "PAYPAL",
              subscriptionId: classified.subscriptionId,
              planId: classified.planId,
            });
            if (classified.subscriptionId && (resTx.applied || resTx.duplicatePayment)) {
              await upsertSubscriptionRecord(classified.userId, classified.subscriptionId, {
                planId: classified.planId || null,
                type: classified.subscriptionType || (classified.tier === "WAQF_PATRON" && classified.billingCycle === "ANNUAL" ? "WAQF_ANNUAL" : null),
                tier: classified.tier,
                billingCycle: classified.billingCycle,
                trackingId: classified.trackingId || null,
                currency: classified.currency,
                amount: classified.amount,
                status: "ACTIVE",
                paymentConfirmed: true,
                lastTransactionId: classified.transactionId,
                nextRenewalTimestamp: resTx.expiryTimestamp || null,
              });
            }
            outcome = resTx.duplicatePayment ? "DUPLICATE_PAYMENT" : (resTx.applied ? "APPLIED" : resTx.reason);
            break;
          }

          case "CANCEL_MEMBERSHIP":
          case "SUSPEND_MEMBERSHIP": {
            const now = Date.now();
            const isCancellation = classified.eventType === "BILLING.SUBSCRIPTION.CANCELLED";
            const currentExpiry = Number(userRecord.data?.membershipExpiry || 0);
            const keepPaidPeriod = isCancellation && currentExpiry > now;
            const newStatus = classified.action === "SUSPEND_MEMBERSHIP"
              ? "SUSPENDED"
              : (keepPaidPeriod ? "CANCELED_AT_PERIOD_END" : "EXPIRED");
            const updatePayload = {
              membershipStatus: newStatus,
              membershipAutoRenew: false,
              paypalSubscriptionStatus: classified.eventType,
              updatedAt: now,
            };
            if (!keepPaidPeriod) {
              updatePayload.membershipTier = "STANDARD";
            }
            const batch = db.batch();
            batch.set(userRecord.ref, updatePayload, { merge: true });
            if (classified.subscriptionId) {
              const cleanSubId = String(classified.subscriptionId).trim();
              const subPayload = {
                uid: classified.userId,
                subscriptionId: cleanSubId,
                updatedAt: now,
                status: newStatus,
                paypalStatus: classified.eventType,
                autoRenew: false,
              };
              batch.set(db.collection("users").doc(classified.userId).collection("subscriptions").doc(cleanSubId), subPayload, { merge: true });
              batch.set(db.collection("paypal_subscriptions").doc(cleanSubId), subPayload, { merge: true });
            }
            await batch.commit();
            break;
          }

          case "MARK_PAYMENT_DENIED": {
            // Atomic transaction prevents a concurrent COMPLETED/SUCCEEDED/REFUNDED payment from being overwritten by DENIED.
            const now = Date.now();
            const payRef = classified.transactionId
              ? userRecord.ref.collection("payments").doc(classified.transactionId)
              : null;
            const deniedOutcome = await db.runTransaction(async (tx) => {
              if (payRef) {
                const paySnap = await tx.get(payRef);
                const prevPayStatus = paySnap.exists ? String(paySnap.data()?.status || "").toUpperCase() : "";
                if (["COMPLETED", "SUCCEEDED", "REFUNDED"].includes(prevPayStatus)) {
                  return "SKIPPED_OUT_OF_ORDER_DENIED";
                }
                tx.set(payRef, {
                  paymentId: classified.transactionId,
                  provider: "PAYPAL",
                  status: "DENIED",
                  timestamp: now,
                }, { merge: true });
              }
              tx.set(userRecord.ref, {
                membershipStatus: "PAYMENT_FAILED",
                lastPaymentStatus: "DENIED",
                membershipAutoRenew: false,
                updatedAt: now,
              }, { merge: true });
              if (classified.subscriptionId) {
                const cleanSubId = String(classified.subscriptionId).trim();
                const subPayload = {
                  uid: classified.userId,
                  subscriptionId: cleanSubId,
                  updatedAt: now,
                  status: "PAYMENT_FAILED",
                  lastTransactionId: classified.transactionId || null,
                };
                tx.set(db.collection("users").doc(classified.userId).collection("subscriptions").doc(cleanSubId), subPayload, { merge: true });
                tx.set(db.collection("paypal_subscriptions").doc(cleanSubId), subPayload, { merge: true });
              }
              return null;
            });
            if (deniedOutcome) outcome = deniedOutcome;
            break;
          }

          case "MARK_PAYMENT_REFUNDED": {
            const now = Date.now();
            const batch = db.batch();
            batch.set(userRecord.ref, {
              membershipTier: "STANDARD",
              membershipStatus: "REFUNDED",
              membershipAutoRenew: false,
              lastPaymentStatus: "REFUNDED",
              updatedAt: now,
            }, { merge: true });
            if (classified.transactionId) {
              batch.set(userRecord.ref.collection("payments").doc(classified.transactionId), {
                paymentId: classified.transactionId,
                provider: "PAYPAL",
                status: "REFUNDED",
                ...(classified.originalSaleId ? { originalSaleId: classified.originalSaleId } : {}),
                refundedAt: now,
                updatedAt: now,
              }, { merge: true });
            }
            if (classified.originalSaleId && classified.originalSaleId !== classified.transactionId) {
              batch.set(userRecord.ref.collection("payments").doc(classified.originalSaleId), {
                paymentId: classified.originalSaleId,
                provider: "PAYPAL",
                status: "REFUNDED",
                refundTransactionId: classified.transactionId || null,
                refundedAt: now,
                updatedAt: now,
              }, { merge: true });
            }
            if (classified.subscriptionId) {
              const cleanSubId = String(classified.subscriptionId).trim();
              const subPayload = {
                uid: classified.userId,
                subscriptionId: cleanSubId,
                updatedAt: now,
                status: "REFUNDED",
                autoRenew: false,
              };
              batch.set(db.collection("users").doc(classified.userId).collection("subscriptions").doc(cleanSubId), subPayload, { merge: true });
              batch.set(db.collection("paypal_subscriptions").doc(cleanSubId), subPayload, { merge: true });
            }
            await batch.commit();
            break;
          }

          case "IGNORE_UNHANDLED":
          default:
            console.log(`Unhandled PayPal event: ${eventType}`);
            break;
        }
      }
    }

    await markWebhookProcessed(webhookClaimRef, { outcome });
    return res.status(200).json({ received: true, status: "PROCESSED", outcome });
  } catch (error) {
    console.error("Error handling PayPal webhook:", error);
    await markWebhookFailed(webhookClaimRef, error).catch(() => {});
    return res.status(500).json({ error: "Internal webhook processing error" });
  }
});

/**
 * Helper: Send a targeted FCM message to a single user device token with dedicated Android channel
 * and automatically clear stale/unregistered tokens from Firestore.
 */
async function sendUserFcmNotification({ userId, fcmToken, title, body, type, channelId, targetRoute, extraData = {}, priority = "high" }) {
  const token = String(fcmToken || "").trim();
  if (token.length < 20) {
    return { sent: false, reason: "MISSING_TOKEN" };
  }
  const dataPayload = {
    type: String(type || "GENERAL"),
    channelId: String(channelId || "idmuslim_general_notifications"),
    targetRoute: String(targetRoute || "profile"),
    title: String(title || "IDMuslim"),
    body: String(body || ""),
  };
  for (const [k, v] of Object.entries(extraData)) {
    dataPayload[k] = String(v ?? "");
  }

  try {
    const messageId = await admin.messaging().send({
      token,
      notification: { title: String(title || "IDMuslim"), body: String(body || "") },
      data: dataPayload,
      android: {
        priority: priority === "high" ? "high" : "normal",
        notification: {
          channelId: String(channelId || "idmuslim_general_notifications"),
          sound: "default",
        },
      },
    });
    return { sent: true, messageId };
  } catch (err) {
    const code = String(err?.code || "");
    if (
      userId &&
      (code === "messaging/registration-token-not-registered" ||
        code === "messaging/invalid-registration-token")
    ) {
      await db.collection("users").doc(userId).update({
        fcmToken: admin.firestore.FieldValue.delete(),
        updatedAt: Date.now(),
      }).catch(() => {});
    }
    return { sent: false, reason: code || err.message || "FCM_SEND_ERROR" };
  }
}

async function getUserNotificationPreferences(userId) {
  try {
    const snap = await db.collection("users").doc(userId).collection("settings").doc("notifications").get();
    if (!snap.exists) {
      return { fcmEnabled: true, prayerPushEnabled: true, securityAlertsPushEnabled: true };
    }
    const data = snap.data() || {};
    return {
      fcmEnabled: data.fcmEnabled !== false,
      prayerPushEnabled: data.prayerPushEnabled !== false,
      securityAlertsPushEnabled: data.securityAlertsPushEnabled !== false,
    };
  } catch {
    return { fcmEnabled: true, prayerPushEnabled: true, securityAlertsPushEnabled: true };
  }
}

/**
 * 3. Firestore Trigger: Real-time Member Document Monitor (Membership + Digital Identity Security Alerts)
 */
exports.onMembershipDocumentUpdated = functions.firestore
  .document("users/{userId}")
  .onUpdate(async (change, context) => {
    const beforeData = change.before.data() || {};
    const afterData = change.after.data() || {};
    const userId = context.params.userId;
    const safeEventId = String(context.eventId || `${Date.now()}`).replace(/[^A-Za-z0-9_-]/g, "_").slice(0, 100);

    const statusChanged = beforeData.membershipStatus !== afterData.membershipStatus;
    const tierChanged = beforeData.membershipTier !== afterData.membershipTier;
    const expiryChanged = beforeData.membershipExpiry !== afterData.membershipExpiry;
    const securityAlerts = classifyIdentitySecurityChanges(beforeData, afterData);

    let prefs = null;
    const ensurePrefs = async () => {
      if (!prefs) prefs = await getUserNotificationPreferences(userId);
      return prefs;
    };

    const now = Date.now();
    const logBatch = db.batch();
    let hasLogWrites = false;

    if (statusChanged || tierChanged || expiryChanged) {
      const isUpgrade = afterData.membershipStatus === "ACTIVE" && afterData.membershipTier !== "STANDARD";
      const logAction = isUpgrade
        ? "MEMBERSHIP_ACTIVATED_CLOUD"
        : (afterData.membershipStatus === "EXPIRED" ? "MEMBERSHIP_EXPIRED_CLOUD" : "MEMBERSHIP_UPDATED_CLOUD");
      const logDetail = `Statut d'adhésion: ${afterData.membershipTier || "STANDARD"} (${afterData.membershipStatus || "INACTIF"}) synchronisé en temps réel.`;

      logBatch.set(
        change.after.ref.collection("activity_logs").doc(`membership_sync_${safeEventId}`),
        {
          action: logAction,
          details: logDetail,
          timestamp: now,
          source: "CLOUD_FUNCTION_WEBHOOK_SYNC",
        },
        { merge: true }
      );
      hasLogWrites = true;
    }

    if (securityAlerts.length > 0) {
      securityAlerts.forEach((alert, idx) => {
        logBatch.set(
          change.after.ref.collection("activity_logs").doc(`security_alert_${safeEventId}_${idx}`),
          {
            action: alert.logAction,
            details: alert.body,
            timestamp: now,
            source: "CLOUD_FUNCTION_WEBHOOK_SYNC",
          },
          { merge: true }
        );
      });
      hasLogWrites = true;
    }

    if (hasLogWrites) {
      await logBatch.commit();
    }

    if (statusChanged || tierChanged || expiryChanged) {
      const isUpgrade = afterData.membershipStatus === "ACTIVE" && afterData.membershipTier !== "STANDARD";
      if (afterData.fcmToken) {
        const userPrefs = await ensurePrefs();
        if (userPrefs.fcmEnabled) {
          const messageTitle = isUpgrade ? "Adhésion Numérique Confirmée" : "Mise à jour de votre Adhésion";
          const messageBody = isUpgrade
            ? `Votre formule ${afterData.membershipTier} est active. Votre Digital ID a été actualisé.`
            : `Votre statut d'adhésion est désormais: ${afterData.membershipStatus}.`;

          await sendUserFcmNotification({
            userId,
            fcmToken: afterData.fcmToken,
            title: messageTitle,
            body: messageBody,
            type: "MEMBERSHIP_UPDATE",
            channelId: "idmuslim_general_notifications",
            targetRoute: "profile",
            priority: "normal",
            extraData: {
              membershipTier: afterData.membershipTier || "STANDARD",
              membershipStatus: afterData.membershipStatus || "STANDARD",
              membershipExpiry: afterData.membershipExpiry || 0,
            },
          });
        }
      }
    }

    // Dispatch dedicated high-priority security alerts for identity transitions
    if (securityAlerts.length > 0) {

      if (afterData.fcmToken) {
        const userPrefs = await ensurePrefs();
        for (const alert of securityAlerts) {
          const allowedByPref = alert.critical
            ? userPrefs.fcmEnabled
            : (userPrefs.fcmEnabled && userPrefs.securityAlertsPushEnabled);
          if (!allowedByPref) continue;
          await sendUserFcmNotification({
            userId,
            fcmToken: afterData.fcmToken,
            title: alert.title,
            body: alert.body,
            type: alert.type,
            channelId: alert.channelId,
            targetRoute: alert.targetRoute,
            priority: "high",
          });
        }
      }
    }

    return null;
  });

/**
 * 4. Scheduled Function: Nightly Membership Expiration Checker (chunked <= 500 writes/batch)
 */
exports.checkExpiredMembershipsCron = functions.pubsub
  .schedule("every 24 hours")
  .onRun(async () => {
    const now = Date.now();
    const BATCH_LIMIT = 450;
    const MAX_PAGES = 20;
    let totalTransitioned = 0;

    // Process in bounded pages so large expiration spikes never exceed function memory.
    for (let page = 0; page < MAX_PAGES; page++) {
      const expiredSnap = await db
        .collection("users")
        .where("membershipStatus", "==", "ACTIVE")
        .where("membershipExpiry", ">", 0)
        .where("membershipExpiry", "<", now)
        .select()
        .limit(BATCH_LIMIT)
        .get();

      if (expiredSnap.empty) break;

      const batch = db.batch();
      expiredSnap.docs.forEach((doc) => {
        batch.update(doc.ref, {
          membershipStatus: "EXPIRED",
          membershipTier: "STANDARD",
          updatedAt: now,
        });
      });
      await batch.commit();
      totalTransitioned += expiredSnap.size;
      if (expiredSnap.size < BATCH_LIMIT) break;
    }

    if (totalTransitioned > 0) {
      console.log(`Transitioned ${totalTransitioned} expired memberships to EXPIRED state.`);
    }
    return null;
  });

/**
 * 5. HTTPS Callable: Server-side Gemini proxy (keeps GEMINI_API_KEY strictly off the client APK)
 */
exports.askGemini = sensitiveCallable(
  { action: "ask_gemini", maxRequests: 20, windowMs: 5 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const question = String(data?.question || "").trim();
  if (!question || question.length > 4000) {
    throw new functions.https.HttpsError("invalid-argument", "Question must be between 1 and 4000 characters.");
  }

  if (!geminiApiKey || geminiApiKey === "YOUR_GEMINI_API_KEY" || geminiApiKey === "MY_GEMINI_API_KEY") {
    throw new functions.https.HttpsError("failed-precondition", "Gemini server credentials are not configured.");
  }

  try {
    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${geminiModel}:generateContent`;
    const resp = await axios.post(
      endpoint,
      {
        contents: [{ parts: [{ text: question }] }],
        systemInstruction: {
          parts: [{
            text: "Tu es un assistant savant et bienveillant spécialisé dans les sciences islamiques et la vie communautaire pour l'application IDMuslim. Réponds avec précision, bienveillance, clarté et courtoisie en citant les sources authentiques (Coran, Sunna) lorsque pertinent. Ne donne pas de fatwa personnalisée obligatoire et rappelle de consulter un imam local en cas de doute complexe.",
          }],
        },
      },
      {
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": geminiApiKey,
        },
        timeout: 15000,
      }
    );

    const text = resp.data?.candidates?.[0]?.content?.parts?.[0]?.text || "";
    if (!text) {
      throw new functions.https.HttpsError("unavailable", "Empty response from Gemini service.");
    }
    return { answer: text };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("askGemini failed:", err.message);
    throw new functions.https.HttpsError("internal", "Unable to process assistant request.");
  }
});

/**
 * 6. HTTPS Callable: Allowlisted transactional email sender via SendGrid
 *    (keeps SENDGRID_API_KEY strictly server-side and prevents open-relay abuse)
 */
const EMAIL_TEMPLATES = {
  EVENT_CONFIRMATION: (payload) => {
    const eventTitle = String(payload?.eventTitle || "Événement IDMuslim").replace(/[\r\n]+/g, " ").trim().slice(0, 120);
    return {
      from: { email: sendgridFromEmail, name: "IDMuslim Events" },
      subject: `Confirmation d'inscription : ${eventTitle}`,
      body: `Bonjour,\n\nVous avez réussi votre inscription à l'événement : ${eventTitle}.\nVotre billet électronique a été généré et est disponible dans votre Espace Profil.\n\nMerci,\nL'équipe IDMuslim`,
    };
  },
  IDENTITY_VERIFIED: (payload) => {
    const fullName = String(payload?.fullName || "").replace(/[\r\n]+/g, " ").trim().slice(0, 100);
    const nameGreeting = fullName ? ` ${fullName}` : "";
    return {
      from: { email: sendgridSecurityEmail, name: "IDMuslim Sécurité" },
      subject: "Votre identité IDMuslim a été validée d'un badge vérifié !",
      body: `Bonjour${nameGreeting},\n\nFélicitations ! Votre demande de vérification d'identité a été évaluée avec succès par notre équipe d'accréditation numérique. Votre compte a désormais reçu le label de citoyen officiel et votre badge électronique 'VÉRIFIÉ' a été ajouté à votre profil.\n\nVous bénéficiez à présent d'un accès sécurisé à l'ensemble du réseau biométrique et événementiel d'IDMuslim.\n\nMerci,\nL'équipe Sécurité IDMuslim`,
    };
  },
  VERIFICATION_CODE: (payload) => {
    const code = String(payload?.code || "").replace(/[^A-Za-z0-9-]/g, "").slice(0, 12);
    if (!code) {
      throw new functions.https.HttpsError("invalid-argument", "Missing verification code.");
    }
    return {
      from: { email: sendgridFromEmail, name: "IDMuslim Security" },
      subject: "Code de vérification IDMuslim",
      body: `Bonjour,\n\nVotre code de vérification est : ${code}\n\nMerci,\nL'équipe IDMuslim`,
    };
  },
  WAITLIST_JOINED: (payload) => {
    const eventTitle = String(payload?.eventTitle || "Événement IDMuslim").replace(/[\r\n]+/g, " ").trim().slice(0, 120);
    return {
      from: { email: sendgridFromEmail, name: "IDMuslim Events" },
      subject: `Liste d'attente : ${eventTitle}`,
      body: `Bonjour,\n\nVous avez bien été ajouté à la liste d'attente pour l'événement : ${eventTitle}.\nNous vous informerons automatiquement dès qu'une place se libère.\n\nMerci,\nL'équipe IDMuslim`,
    };
  },
  WAITLIST_PROMOTED: (payload) => {
    const eventTitle = String(payload?.eventTitle || "Événement IDMuslim").replace(/[\r\n]+/g, " ").trim().slice(0, 120);
    return {
      from: { email: sendgridFromEmail, name: "IDMuslim Events" },
      subject: `Bonne nouvelle : Une place s'est libérée pour ${eventTitle} !`,
      body: `Bonjour,\n\nUne place s'est libérée et vous avez été automatiquement inscrit à l'événement : ${eventTitle}.\nVotre billet électronique a été généré et est disponible dans votre Espace Profil.\n\nMerci,\nL'équipe IDMuslim`,
    };
  },
};

exports.sendTransactionalEmail = sensitiveCallable(
  { action: "send_email", maxRequests: 10, windowMs: 15 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const templateType = String(data?.templateType || "").trim().toUpperCase();
  const builder = EMAIL_TEMPLATES[templateType];
  if (!builder) {
    throw new functions.https.HttpsError("invalid-argument", "Unsupported email template.");
  }

  const callerRole = resolveRoleFromClaims(context.auth.token);
  const isAdmin = callerRole === "ADMIN" || callerRole === "SUPER_ADMIN";
  if ((templateType === "IDENTITY_VERIFIED" || templateType === "VERIFICATION_CODE") && !isAdmin) {
    throw new functions.https.HttpsError("permission-denied", "Admin privileges required for this email template.");
  }

  const recipient = String(data?.toEmail || "").trim().toLowerCase();
  if (
    !recipient ||
    recipient.length > 254 ||
    /[\r\n\u0000-\u001f]/.test(recipient) ||
    !/^[^\s@<>()[\]\\,;:"']+@[^\s@<>()[\]\\,;:"']+\.[^\s@<>()[\]\\,;:"']{2,}$/.test(recipient)
  ) {
    throw new functions.https.HttpsError("invalid-argument", "Invalid recipient email address.");
  }

  const callerEmail = String(context.auth.token?.email || "").trim().toLowerCase();
  const isEmailVerified = context.auth.token?.email_verified === true;
  if (!isAdmin && (!isEmailVerified || !callerEmail || recipient !== callerEmail)) {
    throw new functions.https.HttpsError("permission-denied", "Non-admin callers may only send emails to their own verified account address.");
  }

  if (!sendgridApiKey || sendgridApiKey === "YOUR_SENDGRID_API_KEY") {
    throw new functions.https.HttpsError("failed-precondition", "SendGrid server credentials are not configured.");
  }

  const rendered = builder(data || {});

  try {
    await axios.post(
      "https://api.sendgrid.com/v3/mail/send",
      {
        personalizations: [{ to: [{ email: recipient }] }],
        from: rendered.from,
        subject: rendered.subject,
        content: [{ type: "text/plain", value: rendered.body }],
      },
      {
        headers: {
          Authorization: `Bearer ${sendgridApiKey}`,
          "Content-Type": "application/json",
        },
        timeout: 10000,
      }
    );
    return { sent: true, templateType };
  } catch (err) {
    console.error(`sendTransactionalEmail (${templateType}) failed:`, err.message);
    throw new functions.https.HttpsError("internal", "Unable to send email.");
  }
});

// -----------------------------------------------------------------------------
// 7. Digital ID Opaque Signed QR Tokens, Verification & Immediate Revocation
// -----------------------------------------------------------------------------

function computeHmacSignature(payloadString) {
  if (!qrSigningSecret || qrSigningSecret === "YOUR_QR_SIGNING_SECRET" || qrSigningSecret.length < 16) {
    throw new functions.https.HttpsError("failed-precondition", "QR signing secret is not configured on the server.");
  }
  return crypto.createHmac("sha256", qrSigningSecret).update(payloadString).digest("base64url");
}

function timingSafeEquals(a, b) {
  const bufA = Buffer.from(String(a || ""), "utf8");
  const bufB = Buffer.from(String(b || ""), "utf8");
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function resolveRoleFromClaims(token) {
  const claimRole = String(token?.role || "").toUpperCase();
  if (ALLOWED_ROLES.has(claimRole)) return claimRole;
  if (token?.admin === true) return "ADMIN";
  return "USER";
}

function computeIndependentStates(userData) {
  const isRevokedOrSuspended = Boolean(userData?.isRevoked) || Boolean(userData?.isSuspended);
  const idmuslimVerificationState = (!isRevokedOrSuspended && userData?.isVerified === true)
    ? "IDMUSLIM_VERIFIED"
    : "NON_VERIFIED";
  const now = Date.now();
  const membershipActive = !isRevokedOrSuspended &&
    String(userData?.membershipStatus || "").toUpperCase() === "ACTIVE" &&
    (!userData?.membershipExpiry || Number(userData.membershipExpiry) > now);
  const membershipState = membershipActive ? "MEMBERSHIP_ACTIVE" : "MEMBERSHIP_INACTIVE";
  return { idmuslimVerificationState, membershipState, isRevokedOrSuspended };
}

exports.issueVerificationQrToken = sensitiveCallable(
  { action: "issue_qr_token", maxRequests: 30, windowMs: 5 * 60 * 1000 },
  async (_data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const uid = context.auth.uid;
  const userSnap = await db.collection("users").doc(uid).get();
  const userData = userSnap.exists ? (userSnap.data() || {}) : {};
  const { idmuslimVerificationState, membershipState, isRevokedOrSuspended } = computeIndependentStates(userData);

  if (isRevokedOrSuspended) {
    throw new functions.https.HttpsError("permission-denied", "La carte numérique est révoquée ou suspendue.");
  }

  const tokenId = crypto.randomBytes(18).toString("base64url");
  const issuedAtMs = Date.now();
  const expiresAtMs = issuedAtMs + QR_TOKEN_TTL_MS;
  const nonce = crypto.randomBytes(8).toString("hex");
  const canonical = `${tokenId}.${issuedAtMs}.${expiresAtMs}.${nonce}`;
  const signature = computeHmacSignature(canonical);

  await db.collection("verification_tokens").doc(tokenId).set({
    tokenId,
    uid,
    memberRef: `IDM-${uid.slice(0, 8).toUpperCase()}`,
    idmuslimVerificationState,
    membershipState,
    nonce,
    issuedAtMs,
    expiresAtMs,
    revoked: false,
    verificationCount: 0,
    createdAt: admin.firestore.FieldValue.serverTimestamp(),
  });

  const opaqueQrToken = `IDMQ1.${tokenId}.${expiresAtMs}.${nonce}.${signature}`;
  return {
    token: opaqueQrToken,
    tokenId,
    expiresAtMs,
    idmuslimVerificationState,
    membershipState,
  };
});

exports.verifyMemberQrToken = sensitiveCallable(
  { action: "verify_qr_token", maxRequests: 60, windowMs: 5 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const rawToken = String(data?.token || "").trim();
  const parts = rawToken.split(".");
  if (parts.length !== 5 || parts[0] !== "IDMQ1") {
    throw new functions.https.HttpsError("invalid-argument", "Format de jeton QR invalide.");
  }

  const [, tokenId, expiresAtStr, nonce, providedSig] = parts;
  const tokenRef = db.collection("verification_tokens").doc(tokenId);
  const maxScans = data?.singleUse === true ? 1 : 5;
  const now = Date.now();

  return db.runTransaction(async (tx) => {
    const tokenSnap = await tx.get(tokenRef);
    if (!tokenSnap.exists) {
      return { valid: false, reason: "TOKEN_NOT_FOUND", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
    }

    const tokenData = tokenSnap.data() || {};
    const canonical = `${tokenId}.${tokenData.issuedAtMs}.${tokenData.expiresAtMs}.${tokenData.nonce}`;
    const expectedSig = computeHmacSignature(canonical);
    if (!timingSafeEquals(providedSig, expectedSig) || String(tokenData.expiresAtMs) !== expiresAtStr || tokenData.nonce !== nonce) {
      return { valid: false, reason: "SIGNATURE_MISMATCH", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
    }

    if (tokenData.revoked === true) {
      return { valid: false, reason: "TOKEN_REVOKED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
    }
    if (now > Number(tokenData.expiresAtMs || 0)) {
      return { valid: false, reason: "TOKEN_EXPIRED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
    }

    const userSnap = await tx.get(db.collection("users").doc(tokenData.uid));
    const userData = userSnap.exists ? (userSnap.data() || {}) : {};
    const liveStates = computeIndependentStates(userData);
    if (liveStates.isRevokedOrSuspended) {
      return { valid: false, reason: "CARD_REVOKED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
    }

    const currentCount = Number(tokenData.verificationCount || 0);
    if (currentCount >= maxScans) {
      return { valid: false, reason: "REPLAY_LIMIT_REACHED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
    }

    tx.update(tokenRef, {
      verificationCount: admin.firestore.FieldValue.increment(1),
      lastVerifiedAt: admin.firestore.FieldValue.serverTimestamp(),
      lastVerifierUid: context.auth.uid,
    });
    tx.set(db.collection("verification_history").doc(), {
      tokenId,
      subjectUid: tokenData.uid,
      memberRef: tokenData.memberRef,
      verifierUid: context.auth.uid,
      idmuslimVerificationState: liveStates.idmuslimVerificationState,
      membershipState: liveStates.membershipState,
      verifiedAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    return {
      valid: true,
      reason: "VALID",
      memberRef: tokenData.memberRef,
      idmuslimVerificationState: liveStates.idmuslimVerificationState,
      membershipState: liveStates.membershipState,
      expiresAtMs: tokenData.expiresAtMs,
      _notifyUid: tokenData.uid,
      _notifyToken: userData.fcmToken || "",
    };
  }).then(async (txResult) => {
    const notifyUid = txResult._notifyUid;
    const notifyToken = txResult._notifyToken;
    delete txResult._notifyUid;
    delete txResult._notifyToken;

    if (txResult.valid && notifyUid && notifyToken && notifyUid !== context.auth.uid) {
      const prefs = await getUserNotificationPreferences(notifyUid);
      if (prefs.fcmEnabled && prefs.securityAlertsPushEnabled) {
        await sendUserFcmNotification({
          userId: notifyUid,
          fcmToken: notifyToken,
          title: "Vérification de votre carte QR",
          body: "Votre identité numérique IDMuslim vient d'être vérifiée via un scan QR.",
          type: "QR_VERIFIED",
          channelId: "idmuslim_security_alerts",
          targetRoute: "verification_history",
          priority: "high",
          extraData: { verifiedAtMs: now },
        }).catch(() => {});
      }
    }
    return txResult;
  });
});

exports.revokeMemberCard = sensitiveCallable(
  { action: "revoke_member_card", maxRequests: 20, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const callerRole = resolveRoleFromClaims(context.auth.token);
  const targetUid = String(data?.targetUid || context.auth.uid).trim();
  const isOwner = targetUid === context.auth.uid;
  const isPrivileged = callerRole === "ADMIN" || callerRole === "SUPER_ADMIN";

  if (!isOwner && !isPrivileged) {
    throw new functions.https.HttpsError("permission-denied", "Autorisation insuffisante pour révoquer cette carte.");
  }

  const reason = String(data?.reason || "USER_OR_ADMIN_REVOCATION").replace(/[\r\n]+/g, " ").slice(0, 200);
  const now = Date.now();

  const BATCH_LIMIT = 440;
  const MAX_PAGES = 25;
  let revokedTokensCount = 0;

  // Fetch first page and atomically commit user revocation + audit log + first batch of tokens
  const firstPage = await db.collection("verification_tokens")
    .where("uid", "==", targetUid)
    .where("revoked", "==", false)
    .select()
    .limit(BATCH_LIMIT)
    .get();

  const firstBatch = db.batch();
  firstBatch.set(db.collection("users").doc(targetUid), {
    isRevoked: true,
    cardRevokedAt: now,
    revocationReason: reason,
    idmuslimVerificationState: "NON_VERIFIED",
    membershipState: "MEMBERSHIP_INACTIVE",
    updatedAt: now,
  }, { merge: true });
  firstPage.docs.forEach((doc) => {
    firstBatch.update(doc.ref, { revoked: true, revokedAt: now, revokedBy: context.auth.uid });
  });
  revokedTokensCount += firstPage.size;

  let lastPageSize = firstPage.size;
  firstBatch.set(db.collection("admin_audit_logs").doc(), {
    action: "CARD_REVOKED",
    targetUid,
    actorUid: context.auth.uid,
    actorRole: callerRole,
    reason,
    revokedTokensFirstBatch: firstPage.size,
    timestamp: admin.firestore.FieldValue.serverTimestamp(),
  });
  await firstBatch.commit();

  // Drain any remaining active tokens in bounded pages
  for (let page = 1; page < MAX_PAGES && lastPageSize === BATCH_LIMIT; page++) {
    const nextPage = await db.collection("verification_tokens")
      .where("uid", "==", targetUid)
      .where("revoked", "==", false)
      .select()
      .limit(BATCH_LIMIT)
      .get();
    if (nextPage.empty) break;
    const batch = db.batch();
    nextPage.docs.forEach((doc) => {
      batch.update(doc.ref, { revoked: true, revokedAt: now, revokedBy: context.auth.uid });
    });
    await batch.commit();
    revokedTokensCount += nextPage.size;
    lastPageSize = nextPage.size;
  }

  return { revoked: true, targetUid, revokedTokensCount };
});

exports.setUserRole = sensitiveCallable(
  { action: "set_user_role", maxRequests: 20, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const callerRole = resolveRoleFromClaims(context.auth.token);
  if (callerRole !== "SUPER_ADMIN") {
    throw new functions.https.HttpsError("permission-denied", "Seul un SUPER_ADMIN peut modifier les rôles.");
  }

  const targetUid = String(data?.targetUid || "").trim();
  const newRole = String(data?.role || "").trim().toUpperCase();
  if (!targetUid || !ALLOWED_ROLES.has(newRole)) {
    throw new functions.https.HttpsError("invalid-argument", "targetUid ou rôle invalide.");
  }

  const targetUser = await admin.auth().getUser(targetUid);
  const existingClaims = targetUser.customClaims || {};
  await admin.auth().setCustomUserClaims(targetUid, {
    ...existingClaims,
    role: newRole,
    admin: newRole === "ADMIN" || newRole === "SUPER_ADMIN",
  });

  const roleBatch = db.batch();
  roleBatch.set(db.collection("users").doc(targetUid), {
    role: newRole,
    isAdmin: newRole === "ADMIN" || newRole === "SUPER_ADMIN",
    updatedAt: Date.now(),
  }, { merge: true });
  roleBatch.set(db.collection("admin_audit_logs").doc(), {
    action: "ROLE_UPDATED",
    targetUid,
    newRole,
    actorUid: context.auth.uid,
    actorRole: callerRole,
    timestamp: admin.firestore.FieldValue.serverTimestamp(),
  });
  await roleBatch.commit();

  return { updated: true, targetUid, role: newRole };
});

async function deleteCollectionBatch(collectionRef) {
  const BATCH_LIMIT = 400;
  while (true) {
    const snap = await collectionRef.select().limit(BATCH_LIMIT).get();
    if (snap.empty) break;
    const batch = db.batch();
    snap.docs.forEach((doc) => batch.delete(doc.ref));
    await batch.commit();
    if (snap.size < BATCH_LIMIT) break;
  }
}

async function deleteQueryBatch(queryRef) {
  const BATCH_LIMIT = 400;
  while (true) {
    const snap = await queryRef.select().limit(BATCH_LIMIT).get();
    if (snap.empty) break;
    const batch = db.batch();
    snap.docs.forEach((doc) => batch.delete(doc.ref));
    await batch.commit();
    if (snap.size < BATCH_LIMIT) break;
  }
}

exports.cancelMySubscription = sensitiveCallable(
  { action: "cancel_subscription", maxRequests: 5, windowMs: 15 * 60 * 1000 },
  async (_data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const uid = context.auth.uid;
  const now = Date.now();
  const userRef = db.collection("users").doc(uid);
  const userSnap = await userRef.get();
  const userData = userSnap.exists ? (userSnap.data() || {}) : {};
  const paypalSubId = String(userData.paypalSubscriptionId || "").trim();
  const currentExpiry = Number(userData.membershipExpiry || 0);
  const keepPaidPeriod = currentExpiry > now;
  const targetStatus = keepPaidPeriod ? "CANCELED_AT_PERIOD_END" : "EXPIRED";
  let paypalCanceled = false;

  if (paypalSubId && paypalSubId.startsWith("I-") && paypalClientId && paypalClientSecret) {
    const subSnap = await db.collection("paypal_subscriptions").doc(paypalSubId).get();
    if (subSnap.exists && subSnap.data()?.uid && String(subSnap.data().uid).trim() !== uid) {
      throw new functions.https.HttpsError("permission-denied", "Subscription does not belong to authenticated user.");
    }
    try {
      const token = await getPayPalAccessToken();
      await axios.post(
        `${paypalBaseUrl}/v1/billing/subscriptions/${encodeURIComponent(paypalSubId)}/cancel`,
        { reason: "Annulation demandée par le membre depuis IDMuslim." },
        {
          headers: {
            Authorization: `Bearer ${token}`,
            "Content-Type": "application/json",
          },
          timeout: 12000,
        }
      );
      paypalCanceled = true;
    } catch (err) {
      console.error("PayPal subscription cancel API error:", err.response?.data?.message || err.message);
      throw new functions.https.HttpsError("internal", "Unable to cancel PayPal subscription at provider.");
    }
  }

  const updatePayload = {
    membershipAutoRenew: false,
    membershipStatus: targetStatus,
    ...(paypalCanceled ? { paypalSubscriptionStatus: "CANCELLED" } : {}),
    updatedAt: now,
  };
  if (!keepPaidPeriod) {
    updatePayload.membershipTier = "STANDARD";
  }
  const cancelBatch = db.batch();
  cancelBatch.set(userRef, updatePayload, { merge: true });
  if (paypalCanceled && paypalSubId) {
    const cleanSubId = String(paypalSubId).trim().replace(/[^A-Za-z0-9_-]/g, "").slice(0, 128);
    if (cleanSubId) {
      const subPayload = {
        subscriptionId: cleanSubId,
        uid,
        status: targetStatus,
        paypalStatus: "CANCELLED",
        autoRenew: false,
        canceledAt: now,
        updatedAt: now,
      };
      cancelBatch.set(userRef.collection("subscriptions").doc(cleanSubId), subPayload, { merge: true });
      cancelBatch.set(db.collection("paypal_subscriptions").doc(cleanSubId), subPayload, { merge: true });
    }
  }
  cancelBatch.set(userRef.collection("activity_logs").doc(), {
    action: "SUBSCRIPTION_CANCEL_REQUESTED",
    status: targetStatus,
    paypalCanceled,
    timestamp: now,
    source: "CLOUD_FUNCTION_SUBSCRIPTION_SYNC",
  });
  await cancelBatch.commit();

  return {
    canceled: true,
    paypalCanceled,
    membershipAutoRenew: false,
    membershipStatus: targetStatus,
  };
});

exports.exportMyPersonalData = sensitiveCallable(
  { action: "export_personal_data", maxRequests: 3, windowMs: 60 * 60 * 1000 },
  async (_data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const uid = context.auth.uid;
  const userRef = db.collection("users").doc(uid);
  const userSnap = await userRef.get();
  const profile = userSnap.exists ? (userSnap.data() || {}) : {};
  delete profile.fcmToken;

  const [familySnap, docsSnap, paymentsSnap, waqfSnap, subscriptionsSnap, activitySnap] = await Promise.all([
    userRef.collection("family_members").orderBy("createdAt", "desc").limit(200).get(),
    userRef.collection("documents").orderBy("uploadedAt", "desc").limit(500).get(),
    userRef.collection("payments").orderBy("timestamp", "desc").limit(500).get(),
    userRef.collection("waqf_donations").orderBy("timestamp", "desc").limit(500).get(),
    userRef.collection("subscriptions").orderBy("updatedAt", "desc").limit(100).get(),
    userRef.collection("activity_logs").orderBy("timestamp", "desc").limit(200).get(),
  ]);

  return {
    exportedAt: new Date().toISOString(),
    uid,
    profile,
    familyMembers: familySnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    documentsMetadata: docsSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    payments: paymentsSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    waqfDonations: waqfSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    subscriptions: subscriptionsSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    recentActivityLogs: activitySnap.docs.map((d) => ({ id: d.id, ...d.data() })),
  };
});

exports.deleteMyAccountData = sensitiveCallable(
  { action: "delete_account_data", maxRequests: 3, windowMs: 60 * 60 * 1000 },
  async (_data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const uid = context.auth.uid;
  const userRef = db.collection("users").doc(uid);

  const erasableSubcollections = [
    "documents",
    "family_members",
    "familyMembers",
    "settings",
    "payout_settings",
    "received_payments",
    "activity_logs",
    "room_backups",
    "private_profile",
    "subscriptions",
    "push_state",
    "ad_events",
  ];
  for (const sub of erasableSubcollections) {
    await deleteCollectionBatch(userRef.collection(sub));
  }

  try {
    const bucket = admin.storage().bucket();
    const prefixes = [`encrypted_documents/${uid}/`, `user_docs/${uid}/`, `verification_docs/${uid}/`];
    for (const prefix of prefixes) {
      await bucket.deleteFiles({ prefix, force: true });
    }
  } catch (storageErr) {
    console.warn("Storage cleanup during account deletion had warnings:", storageErr.message);
  }

  await deleteQueryBatch(db.collection("paypal_subscriptions").where("uid", "==", uid));
  await deleteQueryBatch(db.collection("verification_tokens").where("uid", "==", uid));
  await deleteQueryBatch(db.collection("verification_history").where("subjectUid", "==", uid));
  await deleteQueryBatch(db.collection("verification_requests").where("userId", "==", uid));
  await deleteQueryBatch(db.collection("payment_intents").where("userId", "==", uid));
  await deleteQueryBatch(db.collection("emergency_declarations").where("userId", "==", uid));
  await deleteQueryBatch(db.collection("moderation_reports").where("reporterUid", "==", uid));
  await deleteQueryBatch(db.collection("tickets").where("userId", "==", uid));

  const finalizeBatch = db.batch();
  finalizeBatch.delete(userRef);
  finalizeBatch.set(db.collection("admin_audit_logs").doc(), {
    action: "ACCOUNT_DELETED_BY_USER",
    targetUid: uid,
    timestamp: admin.firestore.FieldValue.serverTimestamp(),
  });
  await finalizeBatch.commit();

  await admin.auth().deleteUser(uid);
  return { deleted: true, uid };
});

// -----------------------------------------------------------------------------
// 8. Real SOS Emergency Alert System (Firestore + FCM Moderator Dispatch)
// -----------------------------------------------------------------------------

exports.triggerSosAlert = sensitiveCallable(
  { action: "trigger_sos", maxRequests: 5, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
    const uid = context.auth.uid;
    const now = Date.now();
    const sanitized = sanitizeSosPayload(data || {});

    const [userSnap] = await db.getAll(db.collection("users").doc(uid), {
      fieldMask: ["fullName"],
    });
    const userData = userSnap && userSnap.exists ? (userSnap.data() || {}) : {};
    const senderName = String(userData.fullName || context.auth.token?.name || "Membre IDMuslim")
      .replace(/[\r\n]+/g, " ")
      .slice(0, 120);

    const alertRef = db.collection("emergency_declarations").doc();
    const alertPayload = {
      userId: uid,
      senderName,
      status: "ACTIVE",
      type: "SILENT_SOS",
      location: sanitized.locationLabel,
      latitude: sanitized.latitude,
      longitude: sanitized.longitude,
      accuracyMeters: sanitized.accuracyMeters,
      message: sanitized.message,
      includeMedicalInfo: sanitized.includeMedicalInfo,
      createdAt: now,
      updatedAt: now,
    };

    const batch = db.batch();
    batch.set(alertRef, alertPayload);
    batch.set(db.collection("users").doc(uid).collection("activity_logs").doc(), {
      actionType: "SOS_ALERT_TRIGGERED",
      description: sanitized.hasCoords
        ? `Alerte SOS envoyée avec position GPS (${sanitized.locationLabel}).`
        : "Alerte SOS envoyée (position GPS indisponible).",
      location: sanitized.locationLabel,
      status: "ACTIVE",
      source: "CLOUD_FUNCTION_SOS",
      timestamp: now,
    });
    await batch.commit();

    // Notify active moderators/admins via FCM if valid tokens exist (never fake dispatch)
    let notifiedModerators = 0;
    try {
      const modSnap = await db
        .collection("users")
        .where("role", "in", ["MODERATOR", "ADMIN", "SUPER_ADMIN"])
        .select("fcmToken")
        .limit(50)
        .get();
      const tokens = [...new Set(
        modSnap.docs
          .filter((d) => d.id !== uid)
          .map((d) => String(d.data()?.fcmToken || "").trim())
          .filter((t) => t.length >= 20)
      )];

      if (tokens.length > 0) {
        const messagingResp = await admin.messaging().sendEachForMulticast({
          tokens,
          notification: {
            title: "Alerte SOS IDMuslim",
            body: sanitized.hasCoords
              ? `${senderName} a déclenché une alerte SOS (${sanitized.locationLabel}).`
              : `${senderName} a déclenché une alerte SOS (position indisponible).`,
          },
          data: {
            type: "SOS_ALERT",
            alertId: alertRef.id,
            location: sanitized.locationLabel,
          },
          android: { priority: "high" },
        });
        notifiedModerators = messagingResp.successCount || 0;
      }
    } catch (fcmErr) {
      console.warn("triggerSosAlert FCM dispatch warning:", fcmErr.message);
    }

    await alertRef.update({ notifiedModerators, updatedAt: Date.now() });

    return {
      alertId: alertRef.id,
      status: "ACTIVE",
      locationAttached: sanitized.hasCoords,
      notifiedModerators,
      createdAt: now,
    };
  }
);

exports.resolveSosAlert = sensitiveCallable(
  { action: "resolve_sos", maxRequests: 10, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
    const uid = context.auth.uid;
    const role = resolveRoleFromClaims(context.auth.token);
    const isMod = role === "MODERATOR" || role === "ADMIN" || role === "SUPER_ADMIN";
    const alertId = sanitizeEventId(data?.alertId);
    if (!alertId) {
      throw new functions.https.HttpsError("invalid-argument", "Identifiant d'alerte invalide.");
    }

    const alertRef = db.collection("emergency_declarations").doc(alertId);
    const snap = await alertRef.get();
    if (!snap.exists) {
      throw new functions.https.HttpsError("not-found", "Alerte SOS introuvable.");
    }
    const existing = snap.data() || {};
    if (existing.userId !== uid && !isMod) {
      throw new functions.https.HttpsError("permission-denied", "Accès refusé à cette alerte SOS.");
    }

    const now = Date.now();
    const resolveBatch = db.batch();
    resolveBatch.update(alertRef, {
      status: "RESOLVED",
      resolvedBy: uid,
      resolvedAt: now,
      updatedAt: now,
    });
    if (existing.userId) {
      resolveBatch.set(db.collection("users").doc(existing.userId).collection("activity_logs").doc(), {
        actionType: "SOS_ALERT_RESOLVED",
        description: existing.userId === uid
          ? "Alerte SOS résolue par le membre."
          : "Alerte SOS résolue par l'équipe de modération.",
        location: String(existing.location || "Lieu non spécifié").slice(0, 200),
        status: "RESOLVED",
        source: "CLOUD_FUNCTION_SOS",
        timestamp: now,
      });
    }
    await resolveBatch.commit();

    return { alertId, status: "RESOLVED", resolvedAt: now };
  }
);

// -----------------------------------------------------------------------------
// 9. Real Events Backend (Atomic Firestore Transactions, Tickets & Waitlist)
// -----------------------------------------------------------------------------

exports.registerForEvent = sensitiveCallable(
  { action: "register_event", maxRequests: 15, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
    const uid = context.auth.uid;
    const eventId = sanitizeEventId(data?.eventId);
    if (!eventId) {
      throw new functions.https.HttpsError("invalid-argument", "eventId invalide.");
    }
    const memberId = sanitizeMemberId(data?.memberId, uid);
    const [userSnap] = await db.getAll(db.collection("users").doc(uid), {
      fieldMask: ["isRevoked", "isSuspended", "isVerified"],
    });
    const userData = userSnap && userSnap.exists ? (userSnap.data() || {}) : {};
    if (userData.isRevoked || userData.isSuspended) {
      throw new functions.https.HttpsError("permission-denied", "Compte suspendu ou révoqué.");
    }
    if (userData.isVerified !== true) {
      throw new functions.https.HttpsError(
        "failed-precondition",
        "Votre identité doit être vérifiée côté serveur pour vous inscrire à un événement."
      );
    }

    const eventRef = db.collection("events").doc(eventId);
    const regRef = eventRef.collection("registrations").doc(uid);
    const waitRef = eventRef.collection("waitlist").doc(uid);
    const now = Date.now();

    return db.runTransaction(async (tx) => {
      const [eventSnap, regSnap, waitSnap] = await Promise.all([
        tx.get(eventRef),
        tx.get(regRef),
        tx.get(waitRef),
      ]);

      if (!eventSnap.exists) {
        throw new functions.https.HttpsError("not-found", "Événement introuvable sur le serveur.");
      }

      if (regSnap.exists && String(regSnap.data()?.status || "").toUpperCase() === "CONFIRMED") {
        const existingReg = regSnap.data() || {};
        return {
          registered: true,
          alreadyRegistered: true,
          status: "CONFIRMED",
          eventId,
          ticketId: existingReg.ticketId || "",
          scanCode: existingReg.scanCode || "",
        };
      }

      const eventData = eventSnap.data() || {};
      const maxTickets = Number(eventData.maxTickets || 0);
      const registeredCount = Number(eventData.registeredCount || 0);
      const availableTickets = Number(
        eventData.availableTickets !== undefined ? eventData.availableTickets : Math.max(0, maxTickets - registeredCount)
      );

      if (maxTickets > 0 && availableTickets <= 0) {
        if (!waitSnap.exists) {
          tx.set(waitRef, {
            userId: uid,
            memberId,
            status: "WAITLISTED",
            joinedAt: now,
          });
        }
        return {
          registered: false,
          waitlisted: true,
          status: "WAITLISTED",
          eventId,
          ticketId: "",
          scanCode: "",
        };
      }

      const ticketRef = db.collection("tickets").doc();
      const rawCode = `EVT-${eventId}-${ticketRef.id}-${crypto.randomBytes(6).toString("hex")}`;
      const scanCode = qrSigningSecret && qrSigningSecret !== "YOUR_QR_SIGNING_SECRET" && qrSigningSecret.length >= 16
        ? `${rawCode}.${crypto.createHmac("sha256", qrSigningSecret).update(rawCode).digest("base64url").slice(0, 16)}`
        : rawCode;

      tx.set(ticketRef, {
        eventId,
        userId: uid,
        memberId,
        scanCode,
        status: "VALID",
        eventTitle: String(eventData.title || "").slice(0, 200),
        createdAt: now,
        updatedAt: now,
      });

      tx.set(regRef, {
        userId: uid,
        memberId,
        ticketId: ticketRef.id,
        scanCode,
        status: "CONFIRMED",
        registeredAt: now,
      });

      if (waitSnap.exists) {
        tx.delete(waitRef);
      }

      const updateFields = {
        registeredCount: admin.firestore.FieldValue.increment(1),
        updatedAt: now,
      };
      if (maxTickets > 0) {
        updateFields.availableTickets = Math.max(0, availableTickets - 1);
      }
      tx.update(eventRef, updateFields);

      return {
        registered: true,
        waitlisted: false,
        status: "CONFIRMED",
        eventId,
        ticketId: ticketRef.id,
        scanCode,
      };
    });
  }
);

exports.cancelEventRegistration = sensitiveCallable(
  { action: "cancel_event", maxRequests: 15, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
    const uid = context.auth.uid;
    const eventId = sanitizeEventId(data?.eventId);
    if (!eventId) {
      throw new functions.https.HttpsError("invalid-argument", "eventId invalide.");
    }

    const eventRef = db.collection("events").doc(eventId);
    const regRef = eventRef.collection("registrations").doc(uid);
    const now = Date.now();

    return db.runTransaction(async (tx) => {
      const [eventSnap, regSnap] = await Promise.all([tx.get(eventRef), tx.get(regRef)]);
      if (!eventSnap.exists) {
        throw new functions.https.HttpsError("not-found", "Événement introuvable.");
      }
      if (!regSnap.exists || String(regSnap.data()?.status || "").toUpperCase() !== "CONFIRMED") {
        return { canceled: false, reason: "NOT_REGISTERED" };
      }

      const regData = regSnap.data() || {};
      if (regData.ticketId) {
        tx.update(db.collection("tickets").doc(regData.ticketId), {
          status: "CANCELLED",
          updatedAt: now,
        });
      }
      tx.update(regRef, { status: "CANCELLED", canceledAt: now });

      const eventData = eventSnap.data() || {};
      const maxTickets = Number(eventData.maxTickets || 0);
      const nextWaitSnap = await tx.get(
        eventRef.collection("waitlist").orderBy("joinedAt", "asc").limit(1)
      );

      if (!nextWaitSnap.empty) {
        const promotedDoc = nextWaitSnap.docs[0];
        const promotedData = promotedDoc.data() || {};
        const promotedTicketRef = db.collection("tickets").doc();
        const rawCode = `EVT-${eventId}-${promotedTicketRef.id}-${crypto.randomBytes(6).toString("hex")}`;
        const scanCode = qrSigningSecret && qrSigningSecret !== "YOUR_QR_SIGNING_SECRET" && qrSigningSecret.length >= 16
          ? `${rawCode}.${crypto.createHmac("sha256", qrSigningSecret).update(rawCode).digest("base64url").slice(0, 16)}`
          : rawCode;

        tx.set(promotedTicketRef, {
          eventId,
          userId: promotedDoc.id,
          memberId: promotedData.memberId || promotedDoc.id,
          scanCode,
          status: "VALID",
          eventTitle: String(eventData.title || "").slice(0, 200),
          promotedFromWaitlist: true,
          createdAt: now,
          updatedAt: now,
        });
        tx.set(eventRef.collection("registrations").doc(promotedDoc.id), {
          userId: promotedDoc.id,
          memberId: promotedData.memberId || promotedDoc.id,
          ticketId: promotedTicketRef.id,
          scanCode,
          status: "CONFIRMED",
          registeredAt: now,
        });
        tx.delete(promotedDoc.ref);
        tx.update(eventRef, { updatedAt: now });
        return { canceled: true, promotedUid: promotedDoc.id };
      }

      const updateFields = {
        registeredCount: Math.max(0, Number(eventData.registeredCount || 1) - 1),
        updatedAt: now,
      };
      if (maxTickets > 0) {
        updateFields.availableTickets = Math.min(maxTickets, Number(eventData.availableTickets || 0) + 1);
      }
      tx.update(eventRef, updateFields);
      return { canceled: true, promotedUid: null };
    });
  }
);

/**
 * Scheduled Function: Dispatches real Firebase push prayer reminders & pre-prayer alerts
 * for opted-in users in bounded paginated batches with per-window deduplication.
 */
exports.sendScheduledPrayerRemindersCron = functions.pubsub
  .schedule("every 5 minutes")
  .onRun(async () => {
    const now = new Date();
    const PAGE_SIZE = 200;
    const MAX_PAGES = 10;
    let lastDoc = null;
    let totalSent = 0;

    for (let page = 0; page < MAX_PAGES; page++) {
      let query = db
        .collectionGroup("settings")
        .where("fcmEnabled", "==", true)
        .where("prayerPushEnabled", "==", true)
        .select("prayerTimezone", "prayerCalculationMethod", "prePrayerReminderMinutes", "prayerLat", "prayerLng")
        .limit(PAGE_SIZE);

      if (lastDoc) {
        query = query.startAfter(lastDoc);
      }

      const snap = await query.get();
      if (snap.empty) break;

      for (const settingsDoc of snap.docs) {
        try {
          if (settingsDoc.id !== "notifications") continue;
          const userRef = settingsDoc.ref.parent.parent;
          if (!userRef) continue;

          const cfg = settingsDoc.data() || {};
          const lat = Number(cfg.prayerLat);
          const lng = Number(cfg.prayerLng);
          if (!Number.isFinite(lat) || !Number.isFinite(lng)) continue;

          const due = findDuePrayerNotification({
            now,
            timezone: String(cfg.prayerTimezone || "UTC"),
            latitude: lat,
            longitude: lng,
            methodId: Number(cfg.prayerCalculationMethod || 12),
            preReminderMinutes: Number(cfg.prePrayerReminderMinutes ?? 15),
            windowMinutes: 5,
          });
          if (!due) continue;

          const pushStateRef = userRef.collection("push_state").doc("prayer");
          const [userSnap, stateSnap] = await Promise.all([
            db.getAll(userRef, { fieldMask: ["fcmToken"] }).then((snaps) => snaps[0]),
            pushStateRef.get(),
          ]);
          if (!userSnap || !userSnap.exists) continue;
          const fcmToken = String(userSnap.data()?.fcmToken || "").trim();
          if (fcmToken.length < 20) continue;

          const lastSentKey = stateSnap.exists ? String(stateSnap.data()?.lastSentKey || "") : "";
          if (lastSentKey === due.key) continue;

          const result = await sendUserFcmNotification({
            userId: userRef.id,
            fcmToken,
            title: due.title,
            body: due.body,
            type: due.type,
            channelId: due.channelId,
            targetRoute: "qibla",
            priority: "high",
            extraData: {
              prayerName: due.prayerName,
              prayerTime: due.prayerTimeFormatted,
              isPreReminder: due.isPreReminder ? "true" : "false",
            },
          });

          if (result.sent) {
            totalSent += 1;
            await pushStateRef.set({
              lastSentKey: due.key,
              lastPrayerName: due.prayerName,
              lastSentAt: Date.now(),
            }, { merge: true });
          }
        } catch (userErr) {
          console.warn(`sendScheduledPrayerRemindersCron skipped user entry (${userErr?.code || userErr?.name || "error"})`);
        }
      }

      lastDoc = snap.docs[snap.docs.length - 1];
      if (snap.size < PAGE_SIZE) break;
    }

    console.log(`sendScheduledPrayerRemindersCron completed: sent=${totalSent}`);
    return null;
  });

/**
 * HTTPS Callable: Sends a real test FCM push strictly to the authenticated caller's own device.
 * Fails loudly with failed-precondition if no FCM token is registered (never fakes delivery).
 */
exports.sendTestPushNotification = sensitiveCallable(
  { action: "test_push_notification", maxRequests: 5, windowMs: 10 * 60 * 1000 },
  async (data, context) => {
    const uid = context.auth.uid;
    const category = String(data?.category || "security").trim().toLowerCase() === "prayer"
      ? "prayer"
      : "security";

    const userSnap = await db.collection("users").doc(uid).get();
    const fcmToken = userSnap.exists ? String(userSnap.data()?.fcmToken || "").trim() : "";
    if (fcmToken.length < 20) {
      throw new functions.https.HttpsError(
        "failed-precondition",
        "Aucun jeton FCM valide n'est enregistré pour cet appareil. Activez les notifications et appuyez sur Synchroniser."
      );
    }

    const isPrayer = category === "prayer";
    const payload = isPrayer
      ? {
          title: "Test rappel de prière IDMuslim",
          body: "Vos notifications push de prière sont bien configurées via Firebase Cloud Messaging.",
          type: "PRAYER_REMINDER",
          channelId: "prayer_pre_reminder_channel",
          targetRoute: "qibla",
        }
      : {
          title: "Test alerte de sécurité IDMuslim",
          body: "Vos alertes push de sécurité d'identité numérique sont opérationnelles via Firebase.",
          type: "SECURITY_ALERT",
          channelId: "idmuslim_security_alerts",
          targetRoute: "verification_history",
        };

    const dispatch = await sendUserFcmNotification({
      userId: uid,
      fcmToken,
      ...payload,
      priority: "high",
      extraData: { testPush: "true" },
    });

    if (!dispatch.sent) {
      console.warn(`sendTestPushNotification failed (${dispatch.reason || "unknown"})`);
      throw new functions.https.HttpsError(
        "internal",
        "Échec d'envoi de la notification push de test. Vérifiez votre enregistrement FCM et réessayez."
      );
    }

    return {
      sent: true,
      category,
      channelId: payload.channelId,
      messageId: dispatch.messageId,
    };
  }
);

