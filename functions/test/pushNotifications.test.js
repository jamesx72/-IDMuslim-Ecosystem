"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const {
  computeDailyPrayerMinutes,
  findDuePrayerNotification,
  classifyIdentitySecurityChanges,
  formatMinutesHHMM,
  isValidTimezone,
} = require("../prayerSchedule");

test("computeDailyPrayerMinutes returns ordered valid prayer times for Paris (UOIF)", () => {
  const times = computeDailyPrayerMinutes({
    year: 2026,
    month: 3,
    day: 21,
    latitude: 48.9,
    longitude: 2.4,
    methodId: 12,
    tzOffsetMinutes: 60,
  });

  assert.ok(Number.isFinite(times.Fajr));
  assert.ok(Number.isFinite(times.Dhuhr));
  assert.ok(Number.isFinite(times.Asr));
  assert.ok(Number.isFinite(times.Maghrib));
  assert.ok(Number.isFinite(times.Isha));
  assert.ok(times.Fajr < times.Dhuhr);
  assert.ok(times.Dhuhr < times.Asr);
  assert.ok(times.Asr < times.Maghrib);
  assert.ok(times.Maghrib < times.Isha);
  // Equinox Dhuhr in Paris (+01:00) is around 12:58
  assert.ok(times.Dhuhr >= 12 * 60 + 40 && times.Dhuhr <= 13 * 60 + 15);
});

test("findDuePrayerNotification matches both exact prayer time and pre-reminder windows", () => {
  const times = computeDailyPrayerMinutes({
    year: 2026,
    month: 3,
    day: 21,
    latitude: 48.9,
    longitude: 2.4,
    methodId: 12,
    tzOffsetMinutes: 60,
  });

  // Exact Dhuhr (+01:00 -> subtract 60 min for UTC)
  const dhuhrUtcMin = times.Dhuhr - 60;
  const exactDate = new Date(Date.UTC(2026, 2, 21, Math.floor(dhuhrUtcMin / 60), dhuhrUtcMin % 60 + 1));
  const exactDue = findDuePrayerNotification({
    now: exactDate,
    timezone: "Europe/Paris",
    latitude: 48.9,
    longitude: 2.4,
    methodId: 12,
    preReminderMinutes: 15,
    windowMinutes: 5,
  });
  assert.ok(exactDue);
  assert.equal(exactDue.type, "PRAYER_TIME");
  assert.equal(exactDue.prayerName, "Dhuhr");
  assert.equal(exactDue.channelId, "prayer_times_channel");

  // 15 minutes before Dhuhr
  const preUtcMin = times.Dhuhr - 15 - 60;
  const preDate = new Date(Date.UTC(2026, 2, 21, Math.floor(preUtcMin / 60), preUtcMin % 60 + 1));
  const preDue = findDuePrayerNotification({
    now: preDate,
    timezone: "Europe/Paris",
    latitude: 48.9,
    longitude: 2.4,
    methodId: 12,
    preReminderMinutes: 15,
    windowMinutes: 5,
  });
  assert.ok(preDue);
  assert.equal(preDue.type, "PRAYER_REMINDER");
  assert.equal(preDue.prayerName, "Dhuhr");
  assert.equal(preDue.channelId, "prayer_pre_reminder_channel");
  assert.equal(preDue.isPreReminder, true);

  // Mid-morning outside any window -> null
  const quietDate = new Date(Date.UTC(2026, 2, 21, 9, 0));
  const noneDue = findDuePrayerNotification({
    now: quietDate,
    timezone: "Europe/Paris",
    latitude: 48.9,
    longitude: 2.4,
    methodId: 12,
    preReminderMinutes: 15,
    windowMinutes: 5,
  });
  assert.equal(noneDue, null);
});

test("classifyIdentitySecurityChanges detects revocation, suspension, verification, and role transitions", () => {
  const revoked = classifyIdentitySecurityChanges({ isRevoked: false }, { isRevoked: true });
  assert.equal(revoked.length, 1);
  assert.equal(revoked[0].type, "CARD_REVOKED");
  assert.equal(revoked[0].critical, true);

  const suspended = classifyIdentitySecurityChanges({ isSuspended: false }, { isSuspended: true });
  assert.equal(suspended.length, 1);
  assert.equal(suspended[0].type, "ACCOUNT_SUSPENDED");
  assert.equal(suspended[0].critical, true);

  const verified = classifyIdentitySecurityChanges({ isVerified: false }, { isVerified: true });
  assert.equal(verified.length, 1);
  assert.equal(verified[0].type, "IDENTITY_VERIFIED");
  assert.equal(verified[0].critical, false);

  const roleChanged = classifyIdentitySecurityChanges({ role: "MEMBER" }, { role: "MODERATOR" });
  assert.equal(roleChanged.length, 1);
  assert.equal(roleChanged[0].type, "SECURITY_ALERT");
  assert.equal(roleChanged[0].critical, true);

  const unchanged = classifyIdentitySecurityChanges({ fullName: "A" }, { fullName: "B" });
  assert.equal(unchanged.length, 0);
});

test("formatMinutesHHMM and isValidTimezone validate boundaries safely", () => {
  assert.equal(formatMinutesHHMM(0), "00:00");
  assert.equal(formatMinutesHHMM(1439), "23:59");
  assert.equal(formatMinutesHHMM(1445), "00:05");
  assert.equal(isValidTimezone("Europe/Paris"), true);
  assert.equal(isValidTimezone("Invalid/Timezone"), false);
});

test("functions/index.js exports push notification cron, test callable, and security alert wiring", () => {
  const indexJs = fs.readFileSync(path.join(__dirname, "..", "index.js"), "utf8");
  assert.ok(indexJs.includes("exports.sendScheduledPrayerRemindersCron"));
  assert.ok(indexJs.includes("exports.sendTestPushNotification"));
  assert.ok(indexJs.includes("classifyIdentitySecurityChanges"));
  assert.ok(indexJs.includes("QR_VERIFIED"));
  assert.ok(indexJs.includes("idmuslim_security_alerts"));
  assert.ok(indexJs.includes("prayer_pre_reminder_channel"));
  assert.ok(indexJs.includes('"push_state"'));
});
