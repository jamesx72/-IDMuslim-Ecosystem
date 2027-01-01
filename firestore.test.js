const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";
const ADMIN_UID = "admin_789";
const MOD_UID = "mod_101";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

// --- 1. Unauthenticated Access & Public Catalogs ---

test("Unauthenticated user: denied user records, allowed public mosques/events reads", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("mosques").doc("m1").set({ name: "Grand Mosque" });
    await db.collection("events").doc("e1").set({ title: "Community Dinner" });
    await db.collection("users").doc(ALICE_UID).set({
      uid: ALICE_UID,
      fullName: "Alice",
      createdAt: Date.now() - 10000,
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertSucceeds(unauthDb.collection("mosques").doc("m1").get());
  await assertSucceeds(unauthDb.collection("events").doc("e1").get());

  await assertFails(unauthDb.collection("mosques").doc("m2").set({ name: "Fake" }));
  await assertFails(unauthDb.collection("events").doc("e2").set({ title: "Fake" }));
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("documents").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("activity_logs").get()
  );
});

// --- 2. Cross-User Isolation & Protected User Profile Fields ---

test("Users: cross-user isolation across profile and private subcollections", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const userRef = db.collection("users").doc(BOB_UID);
    await userRef.set({ uid: BOB_UID, fullName: "Bob", createdAt: Date.now() - 5000 });
    await userRef.collection("documents").doc("d1").set({
      name: "Bob ID",
      uploadedAt: Date.now() - 5000,
    });
    await userRef.collection("activity_logs").doc("l1").set({
      action: "LOGIN",
      timestamp: Date.now() - 5000,
    });
    await userRef.collection("private_profile").doc("identity").set({ dob: "ENC::abc" });
    await userRef.collection("settings").doc("privacy").set({ showEmail: false });
    await userRef.collection("payout_settings").doc("default").set({ defaultCurrency: "EUR" });
    await userRef.collection("received_payments").doc("rp1").set({ amount: 50, currency: "EUR" });
    await userRef.collection("family_members").doc("fm1").set({ fullName: "Child", createdAt: Date.now() - 5000 });
    await userRef.collection("room_backups").doc("latest").set({ encryptedJsonBlob: "ENC::xyz" });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobRef = aliceDb.collection("users").doc(BOB_UID);

  await assertFails(bobRef.get());
  await assertFails(bobRef.update({ fullName: "Hijacked" }));
  await assertFails(bobRef.collection("documents").doc("d1").get());
  await assertFails(bobRef.collection("activity_logs").doc("l1").get());
  await assertFails(bobRef.collection("private_profile").doc("identity").get());
  await assertFails(bobRef.collection("settings").doc("privacy").get());
  await assertFails(bobRef.collection("payout_settings").doc("default").get());
  await assertFails(bobRef.collection("received_payments").doc("rp1").get());
  await assertFails(bobRef.collection("family_members").doc("fm1").get());
  await assertFails(bobRef.collection("room_backups").doc("latest").get());
});

test("Users: owner cannot escalate role, isAdmin, membershipTier, or walletBalance", async () => {
  const aliceDb = testEnv
    .authenticatedContext(ALICE_UID, { email: "alice@example.com" })
    .firestore();
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);

  await assertSucceeds(
    aliceRef.set({
      uid: ALICE_UID,
      fullName: "Alice",
      email: "alice@example.com",
      community: "Paris",
      createdAt: Date.now() - 5000,
      updatedAt: Date.now() - 5000,
    })
  );

  await assertFails(aliceRef.update({ role: "ADMIN" }));
  await assertFails(aliceRef.update({ isAdmin: true }));
  await assertFails(aliceRef.update({ membershipTier: "PATRON" }));
  await assertFails(aliceRef.update({ walletBalance: 999999 }));
  await assertFails(aliceRef.delete());

  await assertSucceeds(
    aliceRef.update({
      fullName: "Alice M.",
      updatedAt: Date.now() - 1000,
    })
  );

  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { role: "ADMIN" }).firestore();
  await assertSucceeds(adminDb.collection("users").doc(ALICE_UID).get());
});

// --- 3. Activity Logs: Server Timestamp & Anti-Spoofing ---

test("activity_logs: valid Kotlin payload succeeds; spoofed source/action and future timestamps fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const logsRef = aliceDb.collection("users").doc(ALICE_UID).collection("activity_logs");
  const now = Date.now();

  await assertSucceeds(
    logsRef.doc("log_valid").set({
      action: "DOCUMENT_UPLOAD",
      actionType: "VAULT_SYNC",
      details: "Encrypted passport synced",
      description: "Encrypted passport synced",
      status: "SUCCESS",
      source: "ANDROID_CLIENT",
      timestamp: now - 1000,
      serverTimestamp: new Date(now - 1000),
    })
  );

  await assertFails(
    logsRef.doc("log_spoof_src").set({
      action: "PAYMENT_CONFIRMED",
      source: "CLOUD_FUNCTION_STRIPE",
      timestamp: now - 1000,
    })
  );
  await assertFails(
    logsRef.doc("log_spoof_action").set({
      action: "ADMIN_REVOKE_CARD",
      timestamp: now - 1000,
    })
  );
  await assertFails(
    logsRef.doc("log_spoof_action_type").set({
      actionType: "ADMIN_OVERRIDE",
      timestamp: now - 1000,
    })
  );
  await assertFails(
    logsRef.doc("log_future_ms").set({
      action: "LOGIN",
      timestamp: now + 600000,
    })
  );
  await assertFails(
    logsRef.doc("log_future_ts").set({
      action: "LOGIN",
      timestamp: now - 1000,
      serverTimestamp: new Date(now + 60000),
    })
  );
  await assertFails(logsRef.doc("log_valid").update({ status: "TAMPERED" }));
  await assertFails(logsRef.doc("log_valid").delete());
});

// --- 4. Documents: Server Timestamp & Immutable uploadedAt/serverUploadedAt/storagePath ---

test("documents: valid create/update succeed; future timestamps and immutable field mutation fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const docsRef = aliceDb.collection("users").doc(ALICE_UID).collection("documents");
  const now = Date.now();
  const initialUploadedAt = now - 10000;
  const initialServerTs = new Date(now - 10000);
  const validStoragePath = `encrypted_documents/${ALICE_UID}/passport_01.enc`;

  await assertSucceeds(
    docsRef.doc("doc_1").set({
      name: "Passport.pdf",
      url: "https://storage.googleapis.com/bucket/passport_01.enc",
      storagePath: validStoragePath,
      docType: "PASSPORT",
      mimeType: "application/pdf",
      eccAlgorithm: "ECDH-P256",
      encryptedSizeBytes: 2048,
      status: "ENCRYPTED",
      uploadedAt: initialUploadedAt,
      serverUploadedAt: initialServerTs,
    })
  );

  await assertFails(
    docsRef.doc("doc_future").set({
      name: "Future.pdf",
      uploadedAt: now + 600000,
    })
  );
  await assertFails(
    docsRef.doc("doc_bad_path").set({
      name: "Traversal.pdf",
      storagePath: `encrypted_documents/${BOB_UID}/secret.enc`,
      uploadedAt: now - 1000,
    })
  );

  await assertSucceeds(
    docsRef.doc("doc_1").update({
      name: "Passport (Renewed).pdf",
      status: "VERIFIED",
      uploadedAt: initialUploadedAt,
      serverUploadedAt: initialServerTs,
      storagePath: validStoragePath,
    })
  );

  await assertFails(
    docsRef.doc("doc_1").update({
      uploadedAt: now - 1000,
    })
  );
  await assertFails(
    docsRef.doc("doc_1").update({
      serverUploadedAt: new Date(now - 1000),
    })
  );
  await assertFails(
    docsRef.doc("doc_1").update({
      storagePath: `encrypted_documents/${ALICE_UID}/other.enc`,
    })
  );
});

// --- 5. Server-Only Collections Deny Client Writes ---

test("Server-written collections deny all client writes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const aliceUserRef = aliceDb.collection("users").doc(ALICE_UID);

  await assertFails(
    aliceUserRef.collection("payments").doc("p1").set({ amount: 100 })
  );
  await assertFails(
    aliceUserRef.collection("subscriptions").doc("s1").set({ status: "ACTIVE" })
  );
  await assertFails(
    aliceUserRef.collection("waqf_donations").doc("w1").set({ amount: 50 })
  );
  await assertFails(
    aliceDb.collection("stripe_events").doc("evt_1").set({ type: "paid" })
  );
  await assertFails(
    aliceDb.collection("tickets").doc("t1").set({ userId: ALICE_UID })
  );
  await assertFails(
    aliceDb.collection("rate_limits").doc("k1").set({ count: 0 })
  );
  await assertFails(aliceDb.collection("rate_limits").doc("k1").get());
});

// --- 6. Verification Requests, Emergency Declarations, Payment Intents ---

test("verification_requests: owner can create PENDING only; cannot self-approve", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { role: "ADMIN" }).firestore();

  await assertSucceeds(
    aliceDb.collection("verification_requests").doc("req_1").set({
      userId: ALICE_UID,
      status: "PENDING",
      documentUrl: "https://storage.googleapis.com/bucket/id.enc",
      createdAt: Date.now() - 1000,
    })
  );
  await assertFails(
    aliceDb.collection("verification_requests").doc("req_2").set({
      userId: ALICE_UID,
      status: "APPROVED",
      createdAt: Date.now() - 1000,
    })
  );
  await assertFails(
    aliceDb.collection("verification_requests").doc("req_1").update({ status: "APPROVED" })
  );
  await assertSucceeds(
    adminDb.collection("verification_requests").doc("req_1").update({ status: "APPROVED" })
  );
});

test("emergency_declarations: owner and moderator read; bounded coords enforced", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const modDb = testEnv.authenticatedContext(MOD_UID, { role: "MODERATOR" }).firestore();

  await assertFails(
    aliceDb.collection("emergency_declarations").doc("em_bad").set({
      userId: ALICE_UID,
      status: "ACTIVE",
      latitude: 120,
      longitude: 2.35,
      createdAt: Date.now() - 1000,
    })
  );
  await assertSucceeds(
    aliceDb.collection("emergency_declarations").doc("em_1").set({
      userId: ALICE_UID,
      status: "ACTIVE",
      latitude: 48.8566,
      longitude: 2.3522,
      accuracyMeters: 15,
      includeMedicalInfo: false,
      createdAt: Date.now() - 1000,
    })
  );
  await assertSucceeds(aliceDb.collection("emergency_declarations").doc("em_1").get());
  await assertSucceeds(modDb.collection("emergency_declarations").doc("em_1").get());
  await assertFails(bobDb.collection("emergency_declarations").doc("em_1").get());
  await assertFails(aliceDb.collection("emergency_declarations").doc("em_1").delete());
  await assertSucceeds(
    aliceDb.collection("emergency_declarations").doc("em_1").update({
      status: "RESOLVED",
      updatedAt: Date.now() - 500,
    })
  );
  await assertSucceeds(aliceDb.collection("emergency_declarations").doc("em_1").delete());
});

test("payment_intents: client cannot create; owner may only transition PENDING to CANCELED", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("payment_intents").doc("pi_1").set({
      userId: ALICE_UID,
      status: "PENDING",
      amount: 1000,
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();

  await assertFails(
    aliceDb.collection("payment_intents").doc("pi_new").set({
      userId: ALICE_UID,
      status: "PENDING",
    })
  );
  await assertFails(
    aliceDb.collection("payment_intents").doc("pi_1").update({ status: "SUCCEEDED" })
  );
  await assertFails(
    bobDb.collection("payment_intents").doc("pi_1").update({ status: "CANCELED" })
  );
  await assertFails(
    aliceDb.collection("payment_intents").doc("pi_1").update({
      status: "CANCELED",
      canceledAt: new Date(Date.now() + 60000),
    })
  );
  await assertSucceeds(
    aliceDb.collection("payment_intents").doc("pi_1").update({
      status: "CANCELED",
      canceledAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

// --- 7. Ad Events (Append-Only Audit, Integer Validation & Cross-User Isolation) ---

test("ad_events: owner create valid payload succeeds; invalid types, future timestamp, update/delete, and cross-user access fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const adminDb = testEnv.authenticatedContext(ADMIN_UID, { role: "ADMIN" }).firestore();
  const now = Date.now();
  const aliceEvents = aliceDb.collection("users").doc(ALICE_UID).collection("ad_events");

  await assertSucceeds(
    aliceEvents.doc("evt_1").set({
      eventType: "AD_REWARD_CONFIRMED",
      provider: "ADMOB",
      placementTag: "support_badge",
      rewardAmount: 1,
      timestampMs: now - 1000,
      transactionId: "tx_abc_123",
      rewardType: "badge_point",
    })
  );

  // Unknown provider fails
  await assertFails(
    aliceEvents.doc("evt_bad_provider").set({
      eventType: "AD_REWARD_CONFIRMED",
      provider: "UNKNOWN_NETWORK",
      rewardAmount: 1,
      timestampMs: now - 1000,
    })
  );

  // Non-integer rewardAmount fails
  await assertFails(
    aliceEvents.doc("evt_float_reward").set({
      eventType: "AD_REWARD_CONFIRMED",
      provider: "UNITY",
      rewardAmount: 1.5,
      timestampMs: now - 1000,
    })
  );

  // Non-integer errorCode fails
  await assertFails(
    aliceEvents.doc("evt_float_err").set({
      eventType: "AD_SHOW_FAILED",
      provider: "ADMOB",
      rewardAmount: 0,
      timestampMs: now - 1000,
      errorCode: 3.14,
    })
  );

  // Future timestampMs (> 5 min ahead) fails
  await assertFails(
    aliceEvents.doc("evt_future").set({
      eventType: "AD_SHOW_STARTED",
      provider: "ADMOB",
      rewardAmount: 0,
      timestampMs: now + 600000,
    })
  );

  // Append-only: update and delete denied for owner
  await assertFails(aliceEvents.doc("evt_1").update({ rewardAmount: 50 }));
  await assertFails(aliceEvents.doc("evt_1").delete());

  // Cross-user read & write denied; admin read allowed
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("ad_events").doc("evt_1").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("ad_events").doc("evt_bob").set({
      eventType: "AD_SHOW_STARTED",
      provider: "UNITY",
      rewardAmount: 0,
      timestampMs: now - 1000,
    })
  );
  await assertSucceeds(adminDb.collection("users").doc(ALICE_UID).collection("ad_events").doc("evt_1").get());
});

// --- 8. Timestamp Upper-Bound Hardening & Subcollection Validation ---

test("Future numeric timestamps (> 5 min ahead) are rejected on user-writable collections", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const futureMs = Date.now() + 600000;
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);

  await assertFails(
    aliceRef.set({ uid: ALICE_UID, fullName: "Alice", createdAt: futureMs })
  );
  await assertFails(
    aliceRef.collection("family_members").doc("fm_future").set({
      id: "fm_future",
      fullName: "ENC::abc",
      dateOfBirth: "ENC::def",
      relation: "ENC::ghi",
      createdAt: futureMs,
    })
  );
  await assertFails(
    aliceRef.collection("received_payments").doc("rp_future").set({
      id: "rp_future",
      amount: 25,
      currency: "EUR",
      timestamp: futureMs,
    })
  );
  await assertFails(
    aliceDb.collection("verification_requests").doc("vr_future").set({
      userId: ALICE_UID,
      status: "PENDING",
      createdAt: futureMs,
    })
  );
  await assertFails(
    aliceDb.collection("emergency_declarations").doc("em_future").set({
      userId: ALICE_UID,
      status: "ACTIVE",
      createdAt: futureMs,
    })
  );
  await assertFails(
    aliceDb.collection("moderation_reports").doc("mr_future").set({
      reporterUid: ALICE_UID,
      status: "OPEN",
      reason: "Spam",
      createdAt: futureMs,
    })
  );

  // Valid near-now writes succeed
  const validMs = Date.now() - 1000;
  await assertSucceeds(
    aliceRef.collection("family_members").doc("fm_ok").set({
      id: "fm_ok",
      fullName: "ENC::abc",
      dateOfBirth: "ENC::def",
      relation: "ENC::ghi",
      createdAt: validMs,
    })
  );
  await assertSucceeds(
    aliceRef.collection("received_payments").doc("rp_ok").set({
      id: "rp_ok",
      amount: 25,
      currency: "EUR",
      timestamp: validMs,
    })
  );
  await assertSucceeds(
    aliceDb.collection("moderation_reports").doc("mr_ok").set({
      reporterUid: ALICE_UID,
      status: "OPEN",
      reason: "Spam",
      createdAt: validMs,
    })
  );
});

// --- 9. Client Query Alignment Tests ---

test("Client queries succeed for owner and fail for unauthorized/unfiltered access", async () => {
  const now = Date.now();
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const aliceRef = db.collection("users").doc(ALICE_UID);
    await aliceRef.collection("activity_logs").doc("a1").set({
      actionType: "LOGIN",
      timestamp: now - 2000,
    });
    await aliceRef.collection("documents").doc("d1").set({
      name: "ENC::doc",
      uploadedAt: now - 2000,
    });
    await aliceRef.collection("family_members").doc("f1").set({
      id: "f1",
      fullName: "ENC::child",
      createdAt: now - 2000,
    });
    await aliceRef.collection("waqf_donations").doc("w1").set({
      status: "COMPLETED",
      amount: 10,
      currency: "EUR",
      timestamp: now - 2000,
    });
    await db.collection("verification_history").doc("vh1").set({
      subjectUid: ALICE_UID,
      verifiedAt: new Date(now - 2000),
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);

  // Mirror EventViewModel & RealtimeAnalyticsRepository paginated queries
  await assertSucceeds(
    aliceRef.collection("activity_logs").orderBy("timestamp", "desc").limit(25).get()
  );
  await assertSucceeds(
    aliceRef.collection("documents").orderBy("uploadedAt", "desc").limit(25).get()
  );
  await assertSucceeds(
    aliceRef.collection("family_members").orderBy("createdAt", "desc").limit(25).get()
  );
  await assertSucceeds(
    aliceRef
      .collection("waqf_donations")
      .where("status", "in", ["COMPLETED", "SUCCEEDED", "PAID", "ACTIVE"])
      .where("timestamp", ">=", now - 60000)
      .orderBy("timestamp", "desc")
      .limit(30)
      .get()
  );
  await assertSucceeds(
    aliceDb
      .collection("verification_history")
      .where("subjectUid", "==", ALICE_UID)
      .orderBy("verifiedAt", "desc")
      .limit(30)
      .get()
  );

  // Unfiltered global verification_history & cross-user subcollection lists fail
  await assertFails(aliceDb.collection("verification_history").get());
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("documents").orderBy("uploadedAt", "desc").limit(25).get()
  );
});

// --- 10. Hardened Enum, Anti-Spoofing & Immutability Checks ---

test("settings/privacy restricts profileVisibility to valid enum values", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const privacyRef = aliceDb.collection("users").doc(ALICE_UID).collection("settings").doc("privacy");
  const now = Date.now() - 1000;

  await assertSucceeds(privacyRef.set({ profileVisibility: "Public", showEmail: false, updatedAt: now }));
  await assertSucceeds(privacyRef.set({ profileVisibility: "Contacts", showEmail: false, updatedAt: now }));
  await assertSucceeds(privacyRef.set({ profileVisibility: "Private", showEmail: false, updatedAt: now }));
  await assertFails(privacyRef.set({ profileVisibility: "EVERYONE_CUSTOM", showEmail: false, updatedAt: now }));
});

test("activity_logs blocks ADMIN_* and STRIPE_WEBHOOK_* spoofed sources while allowing PayPal client log", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const logsRef = aliceDb.collection("users").doc(ALICE_UID).collection("activity_logs");
  const now = Date.now() - 1000;

  await assertSucceeds(logsRef.doc("pp_ok").set({ action: "PAYPAL_SYNC", source: "PAYPAL_CHECKOUT_GATEWAY", timestamp: now }));
  await assertFails(logsRef.doc("admin_spoof").set({ action: "INFO", source: "ADMIN_CONSOLE", timestamp: now }));
  await assertFails(logsRef.doc("stripe_spoof").set({ action: "INFO", source: "STRIPE_WEBHOOK_HANDLER", timestamp: now }));
  await assertFails(logsRef.doc("paypal_wh_spoof").set({ action: "INFO", source: "PAYPAL_WEBHOOK_SALE", timestamp: now }));
  await assertFails(logsRef.doc("system_spoof").set({ action: "INFO", source: "SYSTEM_CRON", timestamp: now }));
  await assertFails(logsRef.doc("server_spoof").set({ action: "INFO", source: "SERVER_TASK", timestamp: now }));
  await assertFails(logsRef.doc("actiontype_wh_spoof").set({ actionType: "STRIPE_WEBHOOK_SYNC", source: "ANDROID_CLIENT", timestamp: now }));
  await assertFails(logsRef.doc("action_cf_spoof").set({ action: "CLOUD_FUNCTION_EXEC", source: "ANDROID_CLIENT", timestamp: now }));
  await assertSucceeds(logsRef.doc("stripe_client_ok").set({ actionType: "STRIPE_PAYMENT_SUCCESS", source: "ANDROID_CLIENT", timestamp: now }));
});

test("payout_settings restricts stripePaymentLink to empty, HTTPS, or ENC:: values", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const payoutRef = aliceDb.collection("users").doc(ALICE_UID).collection("payout_settings").doc("default");
  const now = Date.now() - 1000;

  await assertSucceeds(payoutRef.set({ stripePaymentLink: "", updatedAt: now }));
  await assertSucceeds(payoutRef.set({ stripePaymentLink: "https://buy.stripe.com/test_abc123", updatedAt: now }));
  await assertSucceeds(payoutRef.set({ stripePaymentLink: "ENC::YWJjZGVmMTIzNDU2", updatedAt: now }));
  await assertFails(payoutRef.set({ stripePaymentLink: "javascript:alert(1)", updatedAt: now }));
  await assertFails(payoutRef.set({ stripePaymentLink: "http://insecure.example.com/pay", updatedAt: now }));
});

test("received_payments & family_members enforce immutability, status enum, and ID matching", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceRef = aliceDb.collection("users").doc(ALICE_UID);
  const initialTs = Date.now() - 10000;

  await assertFails(
    aliceRef.collection("received_payments").doc("rp_bad_status").set({
      id: "rp_bad_status",
      amount: 50,
      currency: "EUR",
      status: "FAKE_SETTLED_BY_HACK",
      timestamp: initialTs,
    })
  );
  await assertSucceeds(
    aliceRef.collection("received_payments").doc("rp_1").set({
      id: "rp_1",
      amount: 50,
      currency: "EUR",
      status: "CONFIRMED",
      timestamp: initialTs,
    })
  );
  await assertFails(
    aliceRef.collection("received_payments").doc("rp_1").update({
      timestamp: Date.now() - 1000,
    })
  );
  await assertFails(
    aliceRef.collection("received_payments").doc("rp_1").update({
      amount: 999,
    })
  );
  await assertFails(
    aliceRef.collection("received_payments").doc("rp_1").update({
      currency: "USD",
    })
  );
  await assertSucceeds(
    aliceRef.collection("received_payments").doc("rp_1").update({
      payerName: "Updated Donor",
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("received_payments").doc("rp_1").get()
  );

  await assertFails(
    aliceRef.collection("family_members").doc("fm_1").set({
      id: "fm_wrong_id",
      fullName: "ENC::child",
      createdAt: initialTs,
    })
  );
  await assertSucceeds(
    aliceRef.collection("family_members").doc("fm_1").set({
      id: "fm_1",
      fullName: "ENC::child",
      createdAt: initialTs,
    })
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("family_members").doc("fm_1").delete()
  );
});

test("documents lock cryptographic integrity metadata on update", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const docRef = aliceDb.collection("users").doc(ALICE_UID).collection("documents").doc("vault_doc_1");
  const initialTs = Date.now() - 5000;

  await assertSucceeds(
    docRef.set({
      name: "ENC::docname",
      url: "ENC::httpsurl",
      storagePath: `encrypted_documents/${ALICE_UID}/vault_doc_1.enc`,
      docType: "ID",
      mimeType: "application/pdf",
      eccAlgorithm: "ECDH-P256",
      eccFingerprint: "FP123",
      sha256PlaintextHex: "abcd1234",
      sha256CiphertextHex: "ef567890",
      ecdsaSignatureBase64: "c2ln",
      encryptedSizeBytes: 2048,
      status: "SYNCED_CLOUD",
      uploadedAt: initialTs,
    })
  );
  await assertSucceeds(docRef.update({ name: "ENC::renamed" }));
  await assertFails(docRef.update({ sha256PlaintextHex: "tampered" }));
  await assertFails(docRef.update({ sha256CiphertextHex: "tampered" }));
  await assertFails(docRef.update({ ecdsaSignatureBase64: "dGFtcGVyZWQ=" }));
  await assertFails(docRef.update({ eccFingerprint: "EVIL_FP" }));
});


