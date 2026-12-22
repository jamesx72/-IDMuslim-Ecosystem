const functions = require("firebase-functions");
const admin = require("firebase-admin");
const axios = require("axios");
const crypto = require("crypto");

if (!admin.apps.length) {
  admin.initializeApp();
}
const db = admin.firestore();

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
const geminiModel = (process.env.GEMINI_MODEL || "gemini-3.5-flash").replace(/[^A-Za-z0-9._-]/g, "");
const sendgridApiKey = process.env.SENDGRID_API_KEY || (functions.config().sendgrid ? functions.config().sendgrid.api_key : "");
const sendgridFromEmail = process.env.SENDGRID_FROM_EMAIL || "noreply@idmuslim.com";
const sendgridSecurityEmail = process.env.SENDGRID_SECURITY_EMAIL || "security@idmuslim.com";
const qrSigningSecret = process.env.QR_SIGNING_SECRET || (functions.config().qr ? functions.config().qr.signing_secret : "");

const MAX_WEBHOOK_RETRIES = 5;
const ALLOWED_ROLES = new Set(["USER", "VERIFIED_MEMBER", "MODERATOR", "ADMIN", "SUPER_ADMIN"]);
const QR_TOKEN_TTL_MS = 5 * 60 * 1000;

const PAYPAL_SERVER_PRICING_EUR = {
  EMERALD: { MONTHLY: "2.99", ANNUAL: "29.90" },
  WAQF_PATRON: { MONTHLY: "9.99", ANNUAL: "99.00" },
  PDF_UNLOCK: { MONTHLY: "4.99", ANNUAL: "4.99" },
};

// Optional USD server reference pricing (strictly enforced if a PayPal webhook arrives in USD)
const SERVER_PRICING_USD = {
  EMERALD: { MONTHLY: "3.29", ANNUAL: "32.90" },
  WAQF_PATRON: { MONTHLY: "10.99", ANNUAL: "109.00" },
  PDF_UNLOCK: { MONTHLY: "5.49", ANNUAL: "5.49" },
};

const VALID_TIERS = new Set(Object.keys(PAYPAL_SERVER_PRICING_EUR));
const VALID_CYCLES = new Set(["MONTHLY", "ANNUAL"]);
const ALLOWED_CURRENCIES = new Set(["EUR", "USD"]);

function resolveAuthoritativePrice(tierRaw, cycleRaw) {
  const normalizedTier = String(tierRaw || "").trim().toUpperCase();
  if (!VALID_TIERS.has(normalizedTier)) {
    throw new functions.https.HttpsError("invalid-argument", "Unsupported membership tier.");
  }
  const normalizedCycle = String(cycleRaw || "ANNUAL").trim().toUpperCase();
  if (!VALID_CYCLES.has(normalizedCycle)) {
    throw new functions.https.HttpsError("invalid-argument", "Unsupported billing cycle.");
  }
  return {
    tier: normalizedTier,
    billingCycle: normalizedCycle,
    amountEur: PAYPAL_SERVER_PRICING_EUR[normalizedTier][normalizedCycle],
  };
}

function isValidAmountMatch(actualAmountRaw, expectedAmountRaw) {
  const actual = Number(actualAmountRaw);
  const expected = Number(expectedAmountRaw);
  if (!Number.isFinite(actual) || !Number.isFinite(expected) || actual <= 0 || expected <= 0) {
    return false;
  }
  return Math.abs(actual - expected) < 0.01;
}

/**
 * Helper: Atomically claim a webhook event ID with explicit lifecycle states:
 * PROCESSING -> PROCESSED | FAILED. Allows controlled retry when FAILED and attempts < MAX_WEBHOOK_RETRIES.
 * Returns { claimed: boolean, ref: DocumentReference|null, duplicate?: boolean, retryExhausted?: boolean }.
 */
async function claimWebhookEvent(collectionName, eventId, metadata) {
  if (!eventId || typeof eventId !== "string") {
    return { claimed: true, ref: null };
  }
  const safeId = eventId.replace(/[^A-Za-z0-9._:-]/g, "_").slice(0, 128);
  const ref = db.collection(collectionName).doc(safeId);

  return db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    if (!snap.exists) {
      tx.set(ref, {
        eventId: safeId,
        status: "PROCESSING",
        attempts: 1,
        receivedAt: admin.firestore.FieldValue.serverTimestamp(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
        ...metadata,
      });
      return { claimed: true, ref };
    }

    const data = snap.data() || {};
    const status = String(data.status || "").toUpperCase();
    const attempts = Number(data.attempts || 1);

    if (status === "PROCESSED" || status === "PROCESSING") {
      return { claimed: false, ref, duplicate: true };
    }

    if (status === "FAILED" && attempts < MAX_WEBHOOK_RETRIES) {
      tx.update(ref, {
        status: "PROCESSING",
        attempts: attempts + 1,
        lastRetryAt: admin.firestore.FieldValue.serverTimestamp(),
        updatedAt: admin.firestore.FieldValue.serverTimestamp(),
      });
      return { claimed: true, ref };
    }

    return { claimed: false, ref, retryExhausted: true };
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
 * Helper: Find user document reference by Firebase UID, email or customer ID
 */
async function resolveUserDoc(userId, email, customerId) {
  if (userId) {
    const directRef = db.collection("users").doc(userId);
    const snap = await directRef.get();
    if (snap.exists) return { ref: directRef, uid: userId, data: snap.data() };
  }

  if (email) {
    const qSnap = await db.collection("users").where("email", "==", email.toLowerCase().trim()).limit(1).get();
    if (!qSnap.empty) {
      const doc = qSnap.docs[0];
      return { ref: doc.ref, uid: doc.id, data: doc.data() };
    }
  }

  if (customerId) {
    const qSnap = await db.collection("users").where("stripeCustomerId", "==", customerId).limit(1).get();
    if (!qSnap.empty) {
      const doc = qSnap.docs[0];
      return { ref: doc.ref, uid: doc.id, data: doc.data() };
    }
  }

  return null;
}

/**
 * 1. HTTP Cloud Function: Stripe Webhook Listener
 * Endpoint: https://<region>-<project-id>.cloudfunctions.net/stripeWebhook
 */
exports.stripeWebhook = functions.https.onRequest(async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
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
    webhookClaimRef = claim.ref;
    if (!claim.claimed) {
      return res.status(200).json({
        received: true,
        duplicate: Boolean(claim.duplicate),
        retryExhausted: Boolean(claim.retryExhausted),
      });
    }

    switch (eventType) {
      case "payment_intent.succeeded": {
        const paymentIntent = event.data.object;
        const userId = paymentIntent.metadata?.userId || paymentIntent.metadata?.uid;
        const customerEmail = paymentIntent.receipt_email || paymentIntent.metadata?.email;
        const customerId = paymentIntent.customer;
        const rawTier = String(paymentIntent.metadata?.tier || (paymentIntent.amount > 5000 ? "WAQF_PATRON" : "EMERALD")).toUpperCase();
        const tier = VALID_TIERS.has(rawTier) ? rawTier : "EMERALD";
        const rawCycle = String(paymentIntent.metadata?.billingCycle || "ANNUAL").toUpperCase();
        const billingCycle = VALID_CYCLES.has(rawCycle) ? rawCycle : "ANNUAL";
        const isRenewal = paymentIntent.metadata?.isRenewal === "true" || paymentIntent.metadata?.action === "RENEWAL";
        const amountEur = (paymentIntent.amount || 0) / 100;
        const currency = String(paymentIntent.currency || "").toUpperCase();

        if (currency !== "EUR" || !isValidAmountMatch(amountEur, PAYPAL_SERVER_PRICING_EUR[tier][billingCycle])) {
          console.error(`Stripe PaymentIntent ${paymentIntent.id} amount/currency mismatch: ${amountEur} ${currency} for ${tier}/${billingCycle}`);
          break;
        }

        const userRecord = await resolveUserDoc(userId, customerEmail, customerId);
        if (userRecord) {
          const durationDays = billingCycle === "ANNUAL" ? 365 : 30;
          const now = Date.now();
          const currentExpiry = userRecord.data?.membershipExpiry || now;
          const baseTime = (isRenewal && currentExpiry > now) ? currentExpiry : now;
          const expiryTimestamp = baseTime + durationDays * 24 * 60 * 60 * 1000;

          await userRecord.ref.set({
            membershipTier: tier,
            membershipStatus: "ACTIVE",
            membershipCycle: billingCycle,
            membershipExpiry: expiryTimestamp,
            membershipAutoRenew: true,
            hasPaidForPdf: true,
            stripeCustomerId: customerId || userRecord.data?.stripeCustomerId || null,
            lastPaymentMethod: "STRIPE_CARD",
            lastPaymentStatus: "SUCCEEDED",
            lastPaymentAmount: amountEur,
            lastPaymentCurrency: currency,
            lastTransactionRef: paymentIntent.id,
            updatedAt: now,
          }, { merge: true });

          await userRecord.ref.collection("payments").doc(paymentIntent.id).set({
            paymentId: paymentIntent.id,
            amount: amountEur,
            currency,
            provider: "STRIPE",
            status: "SUCCEEDED",
            tier,
            billingCycle,
            isRenewal,
            description: `Renouvellement Formule ${tier} (${billingCycle}) via Stripe`,
            timestamp: now,
          }, { merge: true });
        }
        break;
      }

      case "checkout.session.completed": {
        const session = event.data.object;
        if (session.payment_status !== "paid") {
          break;
        }
        const userId = session.client_reference_id || session.metadata?.userId;
        const customerEmail = session.customer_details?.email || session.customer_email;
        const customerId = session.customer;
        const rawTier = String(session.metadata?.tier || (session.amount_total > 5000 ? "WAQF_PATRON" : "EMERALD")).toUpperCase();
        const tier = VALID_TIERS.has(rawTier) ? rawTier : "EMERALD";
        const rawCycle = String(session.metadata?.billingCycle || (session.mode === "subscription" ? "ANNUAL" : "MONTHLY")).toUpperCase();
        const billingCycle = VALID_CYCLES.has(rawCycle) ? rawCycle : "ANNUAL";
        const amountEur = (session.amount_total || 0) / 100;
        const currency = String(session.currency || "").toUpperCase();

        if (currency !== "EUR" || !isValidAmountMatch(amountEur, PAYPAL_SERVER_PRICING_EUR[tier][billingCycle])) {
          console.error(`Stripe Checkout session ${session.id} amount/currency mismatch.`);
          break;
        }

        const userRecord = await resolveUserDoc(userId, customerEmail, customerId);
        if (userRecord) {
          const durationDays = billingCycle === "ANNUAL" ? 365 : 30;
          const now = Date.now();
          const expiryTimestamp = now + durationDays * 24 * 60 * 60 * 1000;

          await userRecord.ref.set({
            membershipTier: tier,
            membershipStatus: "ACTIVE",
            membershipCycle: billingCycle,
            membershipExpiry: expiryTimestamp,
            membershipAutoRenew: session.mode === "subscription",
            hasPaidForPdf: true,
            stripeCustomerId: customerId || null,
            stripeSubscriptionId: session.subscription || null,
            lastPaymentMethod: "CARD",
            lastPaymentStatus: "SUCCEEDED",
            lastPaymentAmount: amountEur,
            lastPaymentCurrency: currency,
            updatedAt: now,
          }, { merge: true });
        }
        break;
      }

      case "customer.subscription.updated":
      case "customer.subscription.created": {
        const subscription = event.data.object;
        const customerId = subscription.customer;
        const status = String(subscription.status || "").toLowerCase();
        const expiryTimestamp = (subscription.current_period_end || 0) * 1000;
        const cancelAtPeriodEnd = Boolean(subscription.cancel_at_period_end);
        const rawTier = String(subscription.metadata?.tier || "EMERALD").toUpperCase();
        const tier = VALID_TIERS.has(rawTier) ? rawTier : "EMERALD";

        const userRecord = await resolveUserDoc(subscription.metadata?.userId, null, customerId);
        if (userRecord) {
          const isActive = status === "active" || status === "trialing";
          const membershipStatus = isActive ? "ACTIVE" : (status === "past_due" ? "PAST_DUE" : "EXPIRED");

          await userRecord.ref.set({
            membershipTier: isActive ? tier : "STANDARD",
            membershipStatus,
            membershipExpiry: expiryTimestamp,
            membershipAutoRenew: !cancelAtPeriodEnd,
            stripeSubscriptionId: subscription.id,
            lastPaymentStatus: status.toUpperCase(),
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      case "customer.subscription.deleted": {
        const subscription = event.data.object;
        const customerId = subscription.customer;
        const userRecord = await resolveUserDoc(subscription.metadata?.userId, null, customerId);
        if (userRecord) {
          await userRecord.ref.set({
            membershipTier: "STANDARD",
            membershipStatus: "EXPIRED",
            membershipAutoRenew: false,
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      case "invoice.payment_succeeded": {
        const invoice = event.data.object;
        const customerId = invoice.customer;
        const userRecord = await resolveUserDoc(invoice.metadata?.userId, invoice.customer_email, customerId);
        if (userRecord) {
          const periodEnd = invoice.lines?.data?.[0]?.period?.end;
          const expiryTimestamp = periodEnd ? periodEnd * 1000 : (Date.now() + 30 * 24 * 60 * 60 * 1000);

          await userRecord.ref.set({
            membershipStatus: "ACTIVE",
            membershipExpiry: expiryTimestamp,
            lastPaymentStatus: "SUCCEEDED",
            hasPaidForPdf: true,
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      case "invoice.payment_failed": {
        const invoice = event.data.object;
        const userRecord = await resolveUserDoc(invoice.metadata?.userId, invoice.customer_email, invoice.customer);
        if (userRecord) {
          await userRecord.ref.set({
            membershipStatus: "PAST_DUE",
            lastPaymentStatus: "FAILED",
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      case "charge.refunded": {
        const charge = event.data.object;
        const userRecord = await resolveUserDoc(charge.metadata?.userId, charge.billing_details?.email, charge.customer);
        if (userRecord && charge.refunded === true) {
          await userRecord.ref.set({
            membershipTier: "STANDARD",
            membershipStatus: "REFUNDED",
            membershipAutoRenew: false,
            lastPaymentStatus: "REFUNDED",
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      default:
        console.log(`Unhandled Stripe event: ${eventType}`);
    }

    await markWebhookProcessed(webhookClaimRef);
    return res.status(200).json({ received: true, status: "PROCESSED" });
  } catch (error) {
    console.error("Error handling Stripe webhook:", error);
    await markWebhookFailed(webhookClaimRef, error).catch(() => {});
    return res.status(500).json({ error: "Internal webhook processing error" });
  }
});

/**
 * 1b. HTTPS Callable: Create Stripe PaymentIntent with server-authoritative EUR pricing
 */
exports.createStripePaymentIntent = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  if (!stripeClient) {
    throw new functions.https.HttpsError(
      "failed-precondition",
      "Stripe secret key is not configured on the server."
    );
  }

  const { tier, billingCycle, amountEur } = resolveAuthoritativePrice(data?.tier, data?.billingCycle);
  const amountCents = Math.round(Number(amountEur) * 100);
  const isRenewal = Boolean(data?.isRenewal);
  const paymentKind = String(data?.paymentKind || "SUBSCRIPTION_PERIOD").toUpperCase();

  try {
    const intent = await stripeClient.paymentIntents.create({
      amount: amountCents,
      currency: "eur",
      automatic_payment_methods: { enabled: true },
      metadata: {
        userId: context.auth.uid,
        tier,
        billingCycle,
        isRenewal: isRenewal ? "true" : "false",
        paymentKind: paymentKind === "WAQF_DONATION" ? "WAQF_DONATION" : "SUBSCRIPTION_PERIOD",
      },
    });

    await db.collection("payment_intents").doc(intent.id).set({
      intentId: intent.id,
      userId: context.auth.uid,
      provider: "STRIPE",
      tier,
      billingCycle,
      amount: Number(amountEur),
      currency: "EUR",
      status: "PENDING",
      paymentKind: paymentKind === "WAQF_DONATION" ? "WAQF_DONATION" : "SUBSCRIPTION_PERIOD",
      createdAt: admin.firestore.FieldValue.serverTimestamp(),
    });

    return {
      paymentIntentId: intent.id,
      clientSecret: intent.client_secret,
      amountEur: Number(amountEur),
      currency: "EUR",
      tier,
      billingCycle,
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
 * 2a. HTTPS Callable: Create PayPal Order v2 in EUR (server-authoritative pricing)
 */
exports.createPayPalOrder = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const { tier, billingCycle, amountEur } = resolveAuthoritativePrice(data?.tier, data?.billingCycle);

  try {
    const token = await getPayPalAccessToken();
    const orderResp = await axios.post(
      `${paypalBaseUrl}/v2/checkout/orders`,
      {
        intent: "CAPTURE",
        purchase_units: [
          {
            custom_id: `${context.auth.uid}|${tier}|${billingCycle}`,
            description: `IDMuslim ${tier} (${billingCycle})`,
            amount: {
              currency_code: "EUR",
              value: amountEur,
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
    };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("createPayPalOrder failed:", err.message);
    throw new functions.https.HttpsError("internal", "Unable to create PayPal order.");
  }
});

/**
 * 2b. HTTPS Callable: Capture Approved PayPal Order & Sync Membership
 */
exports.capturePayPalOrder = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const orderId = String(data?.orderId || "").trim();
  if (!orderId || !/^[A-Za-z0-9_-]{6,64}$/.test(orderId)) {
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
    const status = captureData.status;
    if (status !== "COMPLETED") {
      throw new functions.https.HttpsError("failed-precondition", `PayPal order status is ${status}`);
    }

    const purchaseUnit = captureData.purchase_units?.[0] || {};
    const capture = purchaseUnit.payments?.captures?.[0] || {};
    const customId = String(purchaseUnit.custom_id || capture.custom_id || "");
    const [orderUid, orderTierRaw, orderCycleRaw] = customId.split("|");

    if (!orderUid || orderUid !== context.auth.uid) {
      throw new functions.https.HttpsError("permission-denied", "PayPal order does not belong to authenticated user.");
    }

    const { tier, billingCycle, amountEur } = resolveAuthoritativePrice(orderTierRaw, orderCycleRaw);
    const capturedAmount = capture.amount?.value;
    const capturedCurrency = String(capture.amount?.currency_code || "").toUpperCase();

    if (capturedCurrency !== "EUR" || !isValidAmountMatch(capturedAmount, amountEur)) {
      throw new functions.https.HttpsError("failed-precondition", "Captured amount or currency mismatch.");
    }

    const isRenewal = Boolean(data?.isRenewal);
    const durationDays = billingCycle === "ANNUAL" ? 365 : 30;
    const now = Date.now();

    const userRef = db.collection("users").doc(context.auth.uid);
    const paymentRef = userRef.collection("payments").doc(orderId);
    const existingPayment = await paymentRef.get();
    if (existingPayment.exists && existingPayment.data()?.status === "COMPLETED") {
      return {
        status: "ALREADY_CAPTURED",
        orderId,
        tier: existingPayment.data()?.tier || tier,
        billingCycle: existingPayment.data()?.billingCycle || billingCycle,
        expiryTimestamp: existingPayment.data()?.expiryTimestamp || null,
      };
    }

    const existingSnap = await userRef.get();
    const existingExpiry = existingSnap.exists ? (existingSnap.data()?.membershipExpiry || 0) : 0;
    const baseTime = isRenewal && existingExpiry > now ? existingExpiry : now;
    const expiryTimestamp = baseTime + durationDays * 24 * 60 * 60 * 1000;

    // One-time order capture (intent: "CAPTURE") must NOT enable automatic renewal.
    await userRef.set({
      membershipTier: tier,
      membershipStatus: "ACTIVE",
      membershipCycle: billingCycle,
      membershipExpiry: expiryTimestamp,
      membershipAutoRenew: false,
      hasPaidForPdf: true,
      paypalSubscriptionId: orderId,
      lastPaymentMethod: "PAYPAL",
      lastPaymentStatus: "COMPLETED",
      lastPaymentAmount: Number(amountEur),
      lastPaymentCurrency: capturedCurrency,
      lastTransactionRef: orderId,
      updatedAt: now,
    }, { merge: true });

    await paymentRef.set({
      paymentId: orderId,
      provider: "PAYPAL",
      paymentKind: "ONE_TIME_ORDER",
      status: "COMPLETED",
      tier,
      billingCycle,
      amount: Number(amountEur),
      currency: capturedCurrency,
      expiryTimestamp,
      isRenewal,
      timestamp: now,
    }, { merge: true });

    return { status, orderId, tier, billingCycle, expiryTimestamp, autoRenew: false };
  } catch (err) {
    if (err instanceof functions.https.HttpsError) throw err;
    console.error("capturePayPalOrder failed:", err.message);
    throw new functions.https.HttpsError("internal", "Unable to capture PayPal order.");
  }
});

/**
 * 2c. HTTP Cloud Function: PayPal Webhook Listener
 * Endpoint: https://<region>-<project-id>.cloudfunctions.net/paypalWebhook
 */
exports.paypalWebhook = functions.https.onRequest(async (req, res) => {
  if (req.method !== "POST") {
    return res.status(405).json({ error: "Method not allowed" });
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
    webhookClaimRef = claim.ref;
    if (!claim.claimed) {
      return res.status(200).json({
        received: true,
        duplicate: Boolean(claim.duplicate),
        retryExhausted: Boolean(claim.retryExhausted),
      });
    }

    const resource = event.resource || {};
    const rawCustomId = resource.custom_id ||
      resource.purchase_units?.[0]?.custom_id ||
      resource.subscriber?.custom_id ||
      resource.metadata?.userId ||
      "";
    const [parsedUid, parsedTierRaw, parsedCycleRaw] = rawCustomId.includes("|")
      ? rawCustomId.split("|")
      : [rawCustomId, "", ""];

    const subscriberEmail = resource.subscriber?.email_address || resource.payer?.email_address;
    const subscriptionId = resource.id || resource.billing_agreement_id;

    const userRecord = await resolveUserDoc(parsedUid, subscriberEmail, null);

    switch (eventType) {
      case "BILLING.SUBSCRIPTION.ACTIVATED":
      case "PAYMENT.SALE.COMPLETED":
      case "PAYMENT.CAPTURE.COMPLETED": {
        if (!userRecord) break;

        const candidateCycle = String(
          parsedCycleRaw ||
          (resource.billing_info?.cycle_executions?.[0]?.tenure_type === "ANNUAL" ? "ANNUAL" : "MONTHLY")
        ).toUpperCase();
        const cycle = VALID_CYCLES.has(candidateCycle) ? candidateCycle : "ANNUAL";

        const candidateTier = String(
          parsedTierRaw || (resource.plan_id && resource.plan_id.includes("WAQF") ? "WAQF_PATRON" : "EMERALD")
        ).toUpperCase();
        const tier = VALID_TIERS.has(candidateTier) ? candidateTier : null;
        if (!tier) {
          console.error(`PayPal webhook ${event.id} rejected unknown tier: ${candidateTier}`);
          break;
        }

        const currency = String(
          resource.amount?.currency_code || resource.amount?.currency || ""
        ).toUpperCase();
        const amountVal = Number(resource.amount?.value || resource.amount?.total || 0);

        if (eventType !== "BILLING.SUBSCRIPTION.ACTIVATED") {
          const expectedAmount = currency === "USD"
            ? SERVER_PRICING_USD[tier][cycle]
            : PAYPAL_SERVER_PRICING_EUR[tier][cycle];
          if (!ALLOWED_CURRENCIES.has(currency) || !isValidAmountMatch(amountVal, expectedAmount)) {
            console.error(`PayPal webhook ${event.id} amount/currency mismatch: ${amountVal} ${currency} for ${tier}/${cycle}`);
            break;
          }
        }

        const isRecurringSubscriptionEvent = eventType === "BILLING.SUBSCRIPTION.ACTIVATED" || eventType === "PAYMENT.SALE.COMPLETED";
        const durationDays = cycle === "ANNUAL" ? 365 : 30;
        const now = Date.now();
        const currentExpiry = userRecord.data?.membershipExpiry || now;
        const baseTime = currentExpiry > now ? currentExpiry : now;
        const expiryTimestamp = baseTime + durationDays * 24 * 60 * 60 * 1000;

        await userRecord.ref.set({
          membershipTier: tier,
          membershipStatus: "ACTIVE",
          membershipExpiry: expiryTimestamp,
          membershipCycle: cycle,
          membershipAutoRenew: isRecurringSubscriptionEvent,
          hasPaidForPdf: true,
          paypalSubscriptionId: subscriptionId || null,
          lastPaymentMethod: "PAYPAL",
          lastPaymentStatus: "COMPLETED",
          lastPaymentAmount: amountVal,
          lastPaymentCurrency: ALLOWED_CURRENCIES.has(currency) ? currency : "EUR",
          lastTransactionRef: subscriptionId || null,
          updatedAt: now,
        }, { merge: true });

        if (subscriptionId) {
          await userRecord.ref.collection("payments").doc(subscriptionId).set({
            paymentId: subscriptionId,
            provider: "PAYPAL",
            paymentKind: isRecurringSubscriptionEvent ? "RECURRING_SUBSCRIPTION" : "ONE_TIME_ORDER",
            amount: amountVal,
            currency: ALLOWED_CURRENCIES.has(currency) ? currency : "EUR",
            status: "COMPLETED",
            tier,
            billingCycle: cycle,
            expiryTimestamp,
            timestamp: now,
          }, { merge: true });
        }
        break;
      }

      case "BILLING.SUBSCRIPTION.CANCELLED":
      case "BILLING.SUBSCRIPTION.EXPIRED":
      case "BILLING.SUBSCRIPTION.SUSPENDED": {
        if (userRecord) {
          await userRecord.ref.set({
            membershipTier: "STANDARD",
            membershipStatus: "EXPIRED",
            membershipAutoRenew: false,
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      case "PAYMENT.SALE.DENIED":
      case "PAYMENT.CAPTURE.DENIED": {
        if (userRecord) {
          await userRecord.ref.set({
            membershipStatus: "PAYMENT_FAILED",
            lastPaymentStatus: "DENIED",
            membershipAutoRenew: false,
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      case "PAYMENT.CAPTURE.REFUNDED":
      case "PAYMENT.SALE.REFUNDED": {
        if (userRecord) {
          await userRecord.ref.set({
            membershipTier: "STANDARD",
            membershipStatus: "REFUNDED",
            membershipAutoRenew: false,
            lastPaymentStatus: "REFUNDED",
            updatedAt: Date.now(),
          }, { merge: true });
        }
        break;
      }

      default:
        console.log(`Unhandled PayPal event: ${eventType}`);
    }

    await markWebhookProcessed(webhookClaimRef);
    return res.status(200).json({ received: true, status: "PROCESSED" });
  } catch (error) {
    console.error("Error handling PayPal webhook:", error);
    await markWebhookFailed(webhookClaimRef, error).catch(() => {});
    return res.status(500).json({ error: "Internal webhook processing error" });
  }
});

/**
 * 3. Firestore Trigger: Real-time Member Document Monitor
 */
exports.onMembershipDocumentUpdated = functions.firestore
  .document("users/{userId}")
  .onUpdate(async (change, context) => {
    const beforeData = change.before.data() || {};
    const afterData = change.after.data() || {};
    const userId = context.params.userId;

    const statusChanged = beforeData.membershipStatus !== afterData.membershipStatus;
    const tierChanged = beforeData.membershipTier !== afterData.membershipTier;
    const expiryChanged = beforeData.membershipExpiry !== afterData.membershipExpiry;

    if (statusChanged || tierChanged || expiryChanged) {
      const isUpgrade = afterData.membershipStatus === "ACTIVE" && afterData.membershipTier !== "STANDARD";
      const logAction = isUpgrade
        ? "MEMBERSHIP_ACTIVATED_CLOUD"
        : (afterData.membershipStatus === "EXPIRED" ? "MEMBERSHIP_EXPIRED_CLOUD" : "MEMBERSHIP_UPDATED_CLOUD");
      const logDetail = `Statut d'adhésion: ${afterData.membershipTier || "STANDARD"} (${afterData.membershipStatus || "INACTIF"}) synchronisé en temps réel.`;

      await change.after.ref.collection("activity_logs").add({
        action: logAction,
        details: logDetail,
        timestamp: Date.now(),
        source: "CLOUD_FUNCTION_WEBHOOK_SYNC",
      });

      if (afterData.fcmToken) {
        const messageTitle = isUpgrade ? "Adhésion Numérique Confirmée" : "Mise à jour de votre Adhésion";
        const messageBody = isUpgrade
          ? `Votre formule ${afterData.membershipTier} est active. Votre Digital ID a été actualisé.`
          : `Votre statut d'adhésion est désormais: ${afterData.membershipStatus}.`;

        try {
          await admin.messaging().send({
            token: afterData.fcmToken,
            notification: {
              title: messageTitle,
              body: messageBody,
            },
            data: {
              type: "MEMBERSHIP_UPDATE",
              membershipTier: String(afterData.membershipTier || "STANDARD"),
              membershipStatus: String(afterData.membershipStatus || "STANDARD"),
              membershipExpiry: String(afterData.membershipExpiry || 0),
            },
          });
        } catch (fcmErr) {
          console.warn("FCM push notification skipped/failed:", fcmErr.message);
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
    const expiredSnap = await db
      .collection("users")
      .where("membershipStatus", "==", "ACTIVE")
      .where("membershipExpiry", "<", now)
      .get();

    if (expiredSnap.empty) {
      return null;
    }

    const BATCH_LIMIT = 450;
    const docs = expiredSnap.docs;
    for (let i = 0; i < docs.length; i += BATCH_LIMIT) {
      const batch = db.batch();
      const slice = docs.slice(i, i + BATCH_LIMIT);
      slice.forEach((doc) => {
        batch.update(doc.ref, {
          membershipStatus: "EXPIRED",
          membershipTier: "STANDARD",
          updatedAt: now,
        });
      });
      await batch.commit();
    }

    console.log(`Transitioned ${docs.length} expired memberships to EXPIRED state.`);
    return null;
  });

/**
 * 5. HTTPS Callable: Server-side Gemini proxy (keeps GEMINI_API_KEY strictly off the client APK)
 */
exports.askGemini = functions.https.onCall(async (data, context) => {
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

exports.sendTransactionalEmail = functions.https.onCall(async (data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const templateType = String(data?.templateType || "").trim().toUpperCase();
  const builder = EMAIL_TEMPLATES[templateType];
  if (!builder) {
    throw new functions.https.HttpsError("invalid-argument", "Unsupported email template.");
  }

  const isAdmin = context.auth.token?.admin === true;
  if (templateType === "IDENTITY_VERIFIED" && !isAdmin) {
    throw new functions.https.HttpsError("permission-denied", "Admin privileges required for identity verification emails.");
  }

  const recipient = String(data?.toEmail || "").trim().toLowerCase();
  if (!recipient || recipient.length > 254 || !/^\S+@\S+\.\S+$/.test(recipient)) {
    throw new functions.https.HttpsError("invalid-argument", "Invalid recipient email address.");
  }

  const callerEmail = String(context.auth.token?.email || "").trim().toLowerCase();
  if (!isAdmin && (!callerEmail || recipient !== callerEmail)) {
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

exports.issueVerificationQrToken = functions.https.onCall(async (_data, context) => {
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

exports.verifyMemberQrToken = functions.https.onCall(async (data, context) => {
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
  const tokenSnap = await tokenRef.get();
  if (!tokenSnap.exists) {
    return { valid: false, reason: "TOKEN_NOT_FOUND", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
  }

  const tokenData = tokenSnap.data() || {};
  const canonical = `${tokenId}.${tokenData.issuedAtMs}.${tokenData.expiresAtMs}.${tokenData.nonce}`;
  const expectedSig = computeHmacSignature(canonical);
  if (!timingSafeEquals(providedSig, expectedSig) || String(tokenData.expiresAtMs) !== expiresAtStr || tokenData.nonce !== nonce) {
    return { valid: false, reason: "SIGNATURE_MISMATCH", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
  }

  const now = Date.now();
  if (tokenData.revoked === true) {
    return { valid: false, reason: "TOKEN_REVOKED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
  }
  if (now > Number(tokenData.expiresAtMs || 0)) {
    return { valid: false, reason: "TOKEN_EXPIRED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
  }

  const userSnap = await db.collection("users").doc(tokenData.uid).get();
  const userData = userSnap.exists ? (userSnap.data() || {}) : {};
  const liveStates = computeIndependentStates(userData);
  if (liveStates.isRevokedOrSuspended) {
    return { valid: false, reason: "CARD_REVOKED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
  }

  const maxScans = data?.singleUse === true ? 1 : 5;
  const currentCount = Number(tokenData.verificationCount || 0);
  if (currentCount >= maxScans) {
    return { valid: false, reason: "REPLAY_LIMIT_REACHED", idmuslimVerificationState: "NON_VERIFIED", membershipState: "MEMBERSHIP_INACTIVE" };
  }

  await tokenRef.update({
    verificationCount: admin.firestore.FieldValue.increment(1),
    lastVerifiedAt: admin.firestore.FieldValue.serverTimestamp(),
    lastVerifierUid: context.auth.uid,
  });

  await db.collection("verification_history").add({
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
  };
});

exports.revokeMemberCard = functions.https.onCall(async (data, context) => {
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

  await db.collection("users").doc(targetUid).set({
    isRevoked: true,
    cardRevokedAt: now,
    revocationReason: reason,
    idmuslimVerificationState: "NON_VERIFIED",
    membershipState: "MEMBERSHIP_INACTIVE",
    updatedAt: now,
  }, { merge: true });

  const activeTokens = await db.collection("verification_tokens")
    .where("uid", "==", targetUid)
    .where("revoked", "==", false)
    .get();

  const BATCH_LIMIT = 450;
  for (let i = 0; i < activeTokens.docs.length; i += BATCH_LIMIT) {
    const batch = db.batch();
    activeTokens.docs.slice(i, i + BATCH_LIMIT).forEach((doc) => {
      batch.update(doc.ref, { revoked: true, revokedAt: now, revokedBy: context.auth.uid });
    });
    await batch.commit();
  }

  await db.collection("admin_audit_logs").add({
    action: "CARD_REVOKED",
    targetUid,
    actorUid: context.auth.uid,
    actorRole: callerRole,
    reason,
    revokedTokensCount: activeTokens.size,
    timestamp: admin.firestore.FieldValue.serverTimestamp(),
  });

  return { revoked: true, targetUid, revokedTokensCount: activeTokens.size };
});

exports.setUserRole = functions.https.onCall(async (data, context) => {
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

  await db.collection("users").doc(targetUid).set({
    role: newRole,
    isAdmin: newRole === "ADMIN" || newRole === "SUPER_ADMIN",
    updatedAt: Date.now(),
  }, { merge: true });

  await db.collection("admin_audit_logs").add({
    action: "ROLE_UPDATED",
    targetUid,
    newRole,
    actorUid: context.auth.uid,
    actorRole: callerRole,
    timestamp: admin.firestore.FieldValue.serverTimestamp(),
  });

  return { updated: true, targetUid, role: newRole };
});

async function deleteCollectionBatch(collectionRef) {
  const BATCH_LIMIT = 400;
  while (true) {
    const snap = await collectionRef.limit(BATCH_LIMIT).get();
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
    const snap = await queryRef.limit(BATCH_LIMIT).get();
    if (snap.empty) break;
    const batch = db.batch();
    snap.docs.forEach((doc) => batch.delete(doc.ref));
    await batch.commit();
    if (snap.size < BATCH_LIMIT) break;
  }
}

exports.cancelMySubscription = functions.https.onCall(async (_data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const uid = context.auth.uid;
  const now = Date.now();
  await db.collection("users").doc(uid).set({
    membershipAutoRenew: false,
    membershipStatus: "CANCELED_AT_PERIOD_END",
    updatedAt: now,
  }, { merge: true });

  await db.collection("users").doc(uid).collection("activity_logs").add({
    action: "SUBSCRIPTION_CANCEL_REQUESTED",
    status: "CANCELED_AT_PERIOD_END",
    timestamp: now,
    source: "CLOUD_FUNCTION_SUBSCRIPTION_SYNC",
  });

  return { canceled: true, membershipAutoRenew: false, membershipStatus: "CANCELED_AT_PERIOD_END" };
});

exports.exportMyPersonalData = functions.https.onCall(async (_data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }
  const uid = context.auth.uid;
  const userRef = db.collection("users").doc(uid);
  const userSnap = await userRef.get();
  const profile = userSnap.exists ? (userSnap.data() || {}) : {};
  delete profile.fcmToken;

  const [familySnap, docsSnap, paymentsSnap, waqfSnap, activitySnap] = await Promise.all([
    userRef.collection("family_members").get(),
    userRef.collection("documents").get(),
    userRef.collection("payments").get(),
    userRef.collection("waqf_donations").get(),
    userRef.collection("activity_logs").limit(200).get(),
  ]);

  return {
    exportedAt: new Date().toISOString(),
    uid,
    profile,
    familyMembers: familySnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    documentsMetadata: docsSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    payments: paymentsSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    waqfDonations: waqfSnap.docs.map((d) => ({ id: d.id, ...d.data() })),
    recentActivityLogs: activitySnap.docs.map((d) => ({ id: d.id, ...d.data() })),
  };
});

exports.deleteMyAccountData = functions.https.onCall(async (_data, context) => {
  if (!context.auth) {
    throw new functions.https.HttpsError("unauthenticated", "Authentication required.");
  }

  const uid = context.auth.uid;
  const userRef = db.collection("users").doc(uid);

  const erasableSubcollections = ["documents", "family_members", "activity_logs", "room_backups", "private_profile"];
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

  await deleteQueryBatch(db.collection("verification_tokens").where("uid", "==", uid));
  await deleteQueryBatch(db.collection("verification_history").where("subjectUid", "==", uid));
  await deleteQueryBatch(db.collection("verification_requests").where("userId", "==", uid));
  await deleteQueryBatch(db.collection("payment_intents").where("userId", "==", uid));
  await deleteQueryBatch(db.collection("emergency_declarations").where("userId", "==", uid));
  await deleteQueryBatch(db.collection("moderation_reports").where("reporterUid", "==", uid));

  await userRef.delete();

  await db.collection("admin_audit_logs").add({
    action: "ACCOUNT_DELETED_BY_USER",
    targetUid: uid,
    timestamp: admin.firestore.FieldValue.serverTimestamp(),
  });

  await admin.auth().deleteUser(uid);
  return { deleted: true, uid };
});
