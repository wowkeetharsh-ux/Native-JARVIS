/**
 * Per-account request limits for the single-process backend.
 * Production multi-instance deployments should move this state to shared Redis.
 */
export function createUserRateLimiter({
  dailyLimit = 100,
  perMinuteLimit = 10,
  now = () => Date.now(),
  maxEntries = 50000
} = {}) {
  const buckets = new Map();

  return function allowUserRequest(userId) {
    const id = String(userId || "").trim();
    if (!id) return { allowed: false, reason: "account_required", retryAfterSeconds: 60 };

    const time = Number(now());
    const dayKey = new Date(time).toISOString().slice(0, 10);
    const minuteKey = Math.floor(time / 60000);
    let entry = buckets.get(id);

    if (!entry || entry.dayKey !== dayKey) {
      entry = { dayKey, dailyCount: 0, minuteKey, minuteCount: 0, lastSeen: time };
    } else if (entry.minuteKey !== minuteKey) {
      entry.minuteKey = minuteKey;
      entry.minuteCount = 0;
      entry.lastSeen = time;
    }

    if (entry.dailyCount >= dailyLimit) {
      return {
        allowed: false,
        reason: "daily_limit",
        retryAfterSeconds: Math.max(1, Math.ceil((Date.parse(dayKey + "T00:00:00.000Z") + 86400000 - time) / 1000))
      };
    }
    if (entry.minuteCount >= perMinuteLimit) {
      return {
        allowed: false,
        reason: "minute_limit",
        retryAfterSeconds: Math.max(1, Math.ceil(((minuteKey + 1) * 60000 - time) / 1000))
      };
    }

    entry.dailyCount += 1;
    entry.minuteCount += 1;
    entry.lastSeen = time;
    buckets.set(id, entry);

    if (buckets.size > maxEntries) {
      const cutoff = time - 24 * 60 * 60 * 1000;
      for (const [key, value] of buckets) {
        if (value.lastSeen < cutoff) buckets.delete(key);
      }
      if (buckets.size > maxEntries) {
        const oldest = [...buckets.entries()].sort((a, b) => a[1].lastSeen - b[1].lastSeen);
        for (const [key] of oldest.slice(0, buckets.size - maxEntries)) buckets.delete(key);
      }
    }
    return { allowed: true, remainingToday: Math.max(0, dailyLimit - entry.dailyCount) };
  };
}
