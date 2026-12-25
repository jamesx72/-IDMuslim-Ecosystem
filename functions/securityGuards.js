"use strict";

/**
 * Pure, unit-testable security guards for IDMuslim Cloud Functions:
 * - App Check verification helper
 * - Fixed-window rate limiter state evaluator
 * - SOS alert payload validator & sanitizer
 * - Event registration/cancellation validator
 */

function isAppCheckVerified(context, env = process.env) {
  // Always enforce unless explicitly disabled in isolated unit tests
  if (String(env.ENFORCE_APP_CHECK || "true").trim().toLowerCase() === "false") {
    return true;
  }
  return Boolean(context && context.app && (context.app.appId || context.app.token));
}

function evaluateRateLimitWindow(existingDoc, nowMs, windowMs, maxRequests) {
  const safeWindowMs = Math.max(1000, Number(windowMs) || 60000);
  const safeMax = Math.max(1, Number(maxRequests) || 10);
  const now = Number(nowMs) || Date.now();

  if (!existingDoc || typeof existingDoc !== "object") {
    return {
      allowed: true,
      count: 1,
      windowStartMs: now,
      resetAtMs: now + safeWindowMs,
      retryAfterSec: 0,
    };
  }

  const prevStart = Number(existingDoc.windowStartMs || 0);
  const prevCount = Number(existingDoc.count || 0);

  if (!Number.isFinite(prevStart) || prevStart <= 0 || now - prevStart >= safeWindowMs) {
    return {
      allowed: true,
      count: 1,
      windowStartMs: now,
      resetAtMs: now + safeWindowMs,
      retryAfterSec: 0,
    };
  }

  if (prevCount >= safeMax) {
    const remainingMs = Math.max(1000, prevStart + safeWindowMs - now);
    return {
      allowed: false,
      count: prevCount,
      windowStartMs: prevStart,
      resetAtMs: prevStart + safeWindowMs,
      retryAfterSec: Math.ceil(remainingMs / 1000),
    };
  }

  return {
    allowed: true,
    count: prevCount + 1,
    windowStartMs: prevStart,
    resetAtMs: prevStart + safeWindowMs,
    retryAfterSec: 0,
  };
}

function isValidSosCoordinates(latitude, longitude) {
  if (latitude === null || latitude === undefined || longitude === null || longitude === undefined) {
    return false;
  }
  const lat = Number(latitude);
  const lng = Number(longitude);
  return (
    Number.isFinite(lat) &&
    Number.isFinite(lng) &&
    lat >= -90 &&
    lat <= 90 &&
    lng >= -180 &&
    lng <= 180
  );
}

function sanitizeSosPayload(data) {
  const hasCoords = isValidSosCoordinates(data?.latitude, data?.longitude);
  const latitude = hasCoords ? Number(Number(data.latitude).toFixed(6)) : null;
  const longitude = hasCoords ? Number(Number(data.longitude).toFixed(6)) : null;
  const rawAccuracy = data?.accuracyMeters;
  const accuracyMeters =
    hasCoords && rawAccuracy !== null && rawAccuracy !== undefined && Number.isFinite(Number(rawAccuracy))
      ? Math.max(0, Math.min(100000, Math.round(Number(rawAccuracy))))
      : null;

  const rawMessage = String(data?.message || "")
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F\u007F]/g, "")
    .trim()
    .slice(0, 1000);
  const message = rawMessage || "Alerte SOS silencieuse déclenchée depuis IDMuslim.";
  const locationLabel = hasCoords ? `${latitude},${longitude}` : "UNAVAILABLE";

  return {
    hasCoords,
    latitude,
    longitude,
    accuracyMeters,
    locationLabel,
    message,
    includeMedicalInfo: Boolean(data?.includeMedicalInfo),
  };
}

function sanitizeEventId(rawEventId) {
  const str = String(rawEventId ?? "").trim();
  if (!str || str.length > 100 || !/^[A-Za-z0-9._-]+$/.test(str)) {
    return null;
  }
  return str;
}

function sanitizeMemberId(rawMemberId, fallbackUid) {
  const cleaned = String(rawMemberId || fallbackUid || "")
    .replace(/[\r\n\u0000-\u001F]/g, "")
    .trim()
    .slice(0, 128);
  return cleaned || null;
}

module.exports = {
  isAppCheckVerified,
  evaluateRateLimitWindow,
  isValidSosCoordinates,
  sanitizeSosPayload,
  sanitizeEventId,
  sanitizeMemberId,
};
