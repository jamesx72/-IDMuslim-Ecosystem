"use strict";

/**
 * Pure-JS astronomical prayer time calculator and security alert classifier
 * used by Firebase Cloud Functions (no extra npm dependencies required).
 */

const DEG_TO_RAD = Math.PI / 180;
const RAD_TO_DEG = 180 / Math.PI;

const METHOD_PARAMS = {
  1: { name: "KARACHI", fajrAngle: 18, ishaAngle: 18, ishaMinutes: null },
  2: { name: "ISNA", fajrAngle: 15, ishaAngle: 15, ishaMinutes: null },
  3: { name: "MWL", fajrAngle: 18, ishaAngle: 17, ishaMinutes: null },
  4: { name: "UMM_AL_QURA", fajrAngle: 18.5, ishaAngle: null, ishaMinutes: 90 },
  5: { name: "EGYPT", fajrAngle: 19.5, ishaAngle: 17.5, ishaMinutes: null },
  12: { name: "UOIF", fajrAngle: 12, ishaAngle: 12, ishaMinutes: null },
  13: { name: "DIYANET", fajrAngle: 18, ishaAngle: 17, ishaMinutes: null },
};

function fixAngle(angle) {
  let a = angle - 360 * Math.floor(angle / 360);
  return a < 0 ? a + 360 : a;
}

function fixHour(hour) {
  let h = hour - 24 * Math.floor(hour / 24);
  return h < 0 ? h + 24 : h;
}

function julianDate(year, month, day) {
  let y = year;
  let m = month;
  if (m <= 2) {
    y -= 1;
    m += 12;
  }
  const a = Math.floor(y / 100);
  const b = 2 - a + Math.floor(a / 4);
  return Math.floor(365.25 * (y + 4716)) + Math.floor(30.6001 * (m + 1)) + day + b - 1524.5;
}

function sunPosition(jd) {
  const d = jd - 2451545.0;
  const g = fixAngle(357.529 + 0.98560028 * d);
  const q = fixAngle(280.459 + 0.98564736 * d);
  const l = fixAngle(q + 1.915 * Math.sin(g * DEG_TO_RAD) + 0.020 * Math.sin(2 * g * DEG_TO_RAD));
  const e = 23.439 - 0.00000036 * d;
  const ra = Math.atan2(
    Math.cos(e * DEG_TO_RAD) * Math.sin(l * DEG_TO_RAD),
    Math.cos(l * DEG_TO_RAD)
  ) * RAD_TO_DEG / 15;
  const decl = Math.asin(Math.sin(e * DEG_TO_RAD) * Math.sin(l * DEG_TO_RAD)) * RAD_TO_DEG;
  const eqt = q / 15 - fixHour(ra);
  return { declination: decl, equationOfTime: eqt };
}

function safeHourAngle(lat, decl, angle) {
  const num = -Math.sin(angle * DEG_TO_RAD) - Math.sin(lat * DEG_TO_RAD) * Math.sin(decl * DEG_TO_RAD);
  const den = Math.cos(lat * DEG_TO_RAD) * Math.cos(decl * DEG_TO_RAD);
  if (Math.abs(den) < 1e-9) return null;
  const cosH = num / den;
  if (cosH < -1 || cosH > 1) return null;
  return Math.acos(cosH) * RAD_TO_DEG / 15;
}

function resolveTimezoneOffsetMinutes(timezone, date) {
  const safeTz = isValidTimezone(timezone) ? timezone : "UTC";
  try {
    const formatter = new Intl.DateTimeFormat("en-US", {
      timeZone: safeTz,
      timeZoneName: "shortOffset",
    });
    const parts = formatter.formatToParts(date);
    const tzPart = parts.find((p) => p.type === "timeZoneName")?.value || "GMT";
    const match = tzPart.match(/GMT([+-])(\d{1,2})(?::?(\d{2}))?/i);
    if (!match) return 0;
    const sign = match[1] === "-" ? -1 : 1;
    const hours = Number(match[2] || 0);
    const mins = Number(match[3] || 0);
    return sign * (hours * 60 + mins);
  } catch {
    return 0;
  }
}

function isValidTimezone(timezone) {
  if (!timezone || typeof timezone !== "string" || timezone.length > 64) return false;
  try {
    Intl.DateTimeFormat(undefined, { timeZone: timezone });
    return true;
  } catch {
    return false;
  }
}

function getLocalDateParts(date, timezone) {
  const safeTz = isValidTimezone(timezone) ? timezone : "UTC";
  const fmt = new Intl.DateTimeFormat("en-CA", {
    timeZone: safeTz,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  });
  const parts = fmt.formatToParts(date);
  const pick = (type) => Number(parts.find((p) => p.type === type)?.value || 0);
  const hourRaw = pick("hour");
  return {
    year: pick("year"),
    month: pick("month"),
    day: pick("day"),
    hour: hourRaw === 24 ? 0 : hourRaw,
    minute: pick("minute"),
    dateKey: `${pick("year")}-${String(pick("month")).padStart(2, "0")}-${String(pick("day")).padStart(2, "0")}`,
    timezone: safeTz,
  };
}

/**
 * Computes daily prayer times in local minutes since midnight [0..1440).
 */
function computeDailyPrayerMinutes({ year, month, day, latitude, longitude, methodId = 12, tzOffsetMinutes = 0 }) {
  const params = METHOD_PARAMS[Number(methodId)] || METHOD_PARAMS[12];
  const jd = julianDate(year, month, day) - longitude / (15 * 24);
  const sun = sunPosition(jd + 0.5);
  const tzHours = tzOffsetMinutes / 60;
  const dhuhrHours = fixHour(12 + tzHours - longitude / 15 - sun.equationOfTime);

  const fajrHa = safeHourAngle(latitude, sun.declination, params.fajrAngle);
  const fajrHours = fajrHa !== null ? fixHour(dhuhrHours - fajrHa) : null;

  // Standard Shafi Asr shadow factor = 1
  const asrAngle = -Math.atan(1 / (1 + Math.tan(Math.abs(latitude - sun.declination) * DEG_TO_RAD))) * RAD_TO_DEG;
  const asrHa = safeHourAngle(latitude, sun.declination, asrAngle);
  const asrHours = asrHa !== null ? fixHour(dhuhrHours + asrHa) : null;

  const maghribHa = safeHourAngle(latitude, sun.declination, 0.833);
  const maghribHours = maghribHa !== null ? fixHour(dhuhrHours + maghribHa) : null;

  let ishaHours = null;
  if (params.ishaMinutes !== null) {
    ishaHours = maghribHours !== null ? fixHour(maghribHours + params.ishaMinutes / 60) : null;
  } else {
    const ishaHa = safeHourAngle(latitude, sun.declination, params.ishaAngle);
    ishaHours = ishaHa !== null ? fixHour(dhuhrHours + ishaHa) : null;
  }

  const toMinutes = (h) => (h === null || !Number.isFinite(h) ? null : Math.round(h * 60) % 1440);
  return {
    Fajr: toMinutes(fajrHours),
    Dhuhr: toMinutes(dhuhrHours),
    Asr: toMinutes(asrHours),
    Maghrib: toMinutes(maghribHours),
    Isha: toMinutes(ishaHours),
  };
}

function formatMinutesHHMM(totalMinutes) {
  const norm = ((Math.round(totalMinutes) % 1440) + 1440) % 1440;
  const hh = String(Math.floor(norm / 60)).padStart(2, "0");
  const mm = String(norm % 60).padStart(2, "0");
  return `${hh}:${mm}`;
}

/**
 * Checks whether a prayer time or pre-prayer reminder falls within the current cron window.
 * @param {object} opts
 * @param {Date} opts.now
 * @param {string} opts.timezone
 * @param {number} opts.latitude
 * @param {number} opts.longitude
 * @param {number} [opts.methodId=12]
 * @param {number} [opts.preReminderMinutes=15]
 * @param {number} [opts.windowMinutes=5]
 * @returns {object|null} due notification descriptor or null
 */
function findDuePrayerNotification({
  now,
  timezone,
  latitude,
  longitude,
  methodId = 12,
  preReminderMinutes = 15,
  windowMinutes = 5,
}) {
  if (!Number.isFinite(latitude) || !Number.isFinite(longitude)) return null;
  if (latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) return null;

  const local = getLocalDateParts(now, timezone);
  const offsetMinutes = resolveTimezoneOffsetMinutes(local.timezone, now);
  const currentMinutes = local.hour * 60 + local.minute;
  const prayers = computeDailyPrayerMinutes({
    year: local.year,
    month: local.month,
    day: local.day,
    latitude,
    longitude,
    methodId,
    tzOffsetMinutes: offsetMinutes,
  });

  const safePre = Math.max(0, Math.min(120, Number(preReminderMinutes) || 0));
  const safeWindow = Math.max(1, Math.min(15, Number(windowMinutes) || 5));

  for (const [prayerName, prayerMin] of Object.entries(prayers)) {
    if (prayerMin === null) continue;

    // 1. Exact prayer time window: [prayerMin, prayerMin + window)
    const exactDelta = currentMinutes - prayerMin;
    if (exactDelta >= 0 && exactDelta < safeWindow) {
      return {
        key: `${local.dateKey}_${prayerName.toUpperCase()}_TIME`,
        type: "PRAYER_TIME",
        channelId: "prayer_times_channel",
        prayerName,
        prayerTimeFormatted: formatMinutesHHMM(prayerMin),
        isPreReminder: false,
        title: `C'est l'heure de ${prayerName} (${formatMinutesHHMM(prayerMin)})`,
        body: `Allahu Akbar — L'heure de la prière de ${prayerName} est arrivée.`,
      };
    }

    // 2. Pre-prayer reminder window: [prayerMin - pre, prayerMin - pre + window)
    if (safePre > 0) {
      const preTarget = ((prayerMin - safePre) % 1440 + 1440) % 1440;
      const preDelta = currentMinutes - preTarget;
      if (preDelta >= 0 && preDelta < safeWindow) {
        return {
          key: `${local.dateKey}_${prayerName.toUpperCase()}_PRE_${safePre}`,
          type: "PRAYER_REMINDER",
          channelId: "prayer_pre_reminder_channel",
          prayerName,
          prayerTimeFormatted: formatMinutesHHMM(prayerMin),
          isPreReminder: true,
          reminderMinutes: safePre,
          title: `Rappel : ${prayerName} dans ${safePre} min`,
          body: `Préparez vos ablutions (Wudu). La prière de ${prayerName} est prévue à ${formatMinutesHHMM(prayerMin)}.`,
        };
      }
    }
  }

  return null;
}

/**
 * Classifies security-relevant identity changes on users/{userId} updates
 * so Cloud Functions dispatch the right high-priority FCM alert.
 */
function classifyIdentitySecurityChanges(beforeData = {}, afterData = {}) {
  const alerts = [];

  // Critical: card revoked
  if (!beforeData.isRevoked && afterData.isRevoked === true) {
    alerts.push({
      type: "CARD_REVOKED",
      channelId: "idmuslim_security_alerts",
      targetRoute: "verification_history",
      critical: true,
      logAction: "CARD_REVOKED_ALERT",
      title: "Alerte sécurité : Carte numérique révoquée",
      body: "Votre carte IDMuslim a été révoquée et vos jetons QR actifs ont été invalidés.",
    });
  }

  // Critical: account suspended
  if (!beforeData.isSuspended && afterData.isSuspended === true) {
    alerts.push({
      type: "ACCOUNT_SUSPENDED",
      channelId: "idmuslim_security_alerts",
      targetRoute: "verification_history",
      critical: true,
      logAction: "ACCOUNT_SUSPENDED_ALERT",
      title: "Alerte sécurité : Compte suspendu",
      body: "Votre identité numérique IDMuslim a été suspendue par mesure de sécurité.",
    });
  }

  // Positive security transition: identity verified
  if (!beforeData.isVerified && afterData.isVerified === true) {
    alerts.push({
      type: "IDENTITY_VERIFIED",
      channelId: "idmuslim_security_alerts",
      targetRoute: "profile",
      critical: false,
      logAction: "IDENTITY_VERIFIED_ALERT",
      title: "Identité numérique vérifiée",
      body: "Votre profil IDMuslim est désormais officiellement vérifié et votre badge est actif.",
    });
  } else if (beforeData.isVerified === true && afterData.isVerified === false && !afterData.isRevoked && !afterData.isSuspended) {
    alerts.push({
      type: "SECURITY_ALERT",
      channelId: "idmuslim_security_alerts",
      targetRoute: "verification_history",
      critical: false,
      logAction: "VERIFICATION_STATUS_CHANGED_ALERT",
      title: "Alerte sécurité : Statut de vérification modifié",
      body: "Le statut de vérification de votre identité numérique a été mis à jour.",
    });
  }

  // Role privilege change
  const beforeRole = String(beforeData.role || "").toUpperCase();
  const afterRole = String(afterData.role || "").toUpperCase();
  if (afterRole && beforeRole && beforeRole !== afterRole) {
    alerts.push({
      type: "SECURITY_ALERT",
      channelId: "idmuslim_security_alerts",
      targetRoute: "profile",
      critical: true,
      logAction: "ROLE_CHANGED_ALERT",
      title: "Alerte sécurité : Changement de privilèges",
      body: `Le rôle associé à votre compte IDMuslim a été modifié (${afterRole}).`,
    });
  }

  return alerts;
}

module.exports = {
  METHOD_PARAMS,
  isValidTimezone,
  resolveTimezoneOffsetMinutes,
  getLocalDateParts,
  computeDailyPrayerMinutes,
  formatMinutesHHMM,
  findDuePrayerNotification,
  classifyIdentitySecurityChanges,
};
