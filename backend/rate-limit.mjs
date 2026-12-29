/**
 * Per-account request limits for a single backend process.
 * State is intentionally bounded; production multi-instance deployments need shared Redis.
 */
export function createUserRateLimiter({
  dailyLimit = 100,
  perMinuteLimit = 10,
  now = () => Date.now(),
  maxEntries = 150000
} = {}) {
  const buckets = new Map();
  const entryLimit = Math.max(1, Math.floor(Number(maxEntries) || 1));

  return function allowUserRequest(userId) {
    const id = String(userId || "").trim();
    if (!id) return { allowed: false, reason: "account_required", retryAfterSeconds: 60 };

    const time = Number(now());
    const dayKey = new Date(time).toISOString().slice(0, 10);
    const minuteKey = Math.floor(time / 60000);
    let entry = buckets.get(id);

    if (!entry) {
      // Map order follows last successful use, so expired entries can be pruned
      // from the oldest end without sorting or allocating a second large array.
      if (buckets.size >= entryLimit) {
        const cutoff = time - 24 * 60 * 60 * 1000;
        for (const [key, value] of buckets) {
          if (value.lastSeen >= cutoff) break;
          buckets.delete(key);
        }
        // Never evict a live user's quota bucket just to admit another account.
        if (buckets.size >= entryLimit) {
          return { allowed: false, reason: "capacity_limit", retryAfterSeconds: 60 };
        }
      }
      entry = { dayKey, dailyCount: 0, minuteKey, minuteCount: 0, lastSeen: time };
    } else if (entry.dayKey !== dayKey) {
      entry.dayKey = dayKey;
      entry.dailyCount = 0;
      entry.minuteKey = minuteKey;
      entry.minuteCount = 0;
    } else if (entry.minuteKey !== minuteKey) {
      entry.minuteKey = minuteKey;
      entry.minuteCount = 0;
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
    // Refresh recency in O(1); Map iteration now starts with the least recently used account.
    buckets.delete(id);
    buckets.set(id, entry);
    return { allowed: true, remainingToday: Math.max(0, dailyLimit - entry.dailyCount) };
  };
}
