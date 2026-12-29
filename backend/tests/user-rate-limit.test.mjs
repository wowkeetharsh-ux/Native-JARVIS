import test from "node:test";
import assert from "node:assert/strict";
import { createUserRateLimiter } from "../rate-limit.mjs";

test("daily and per-minute limits are enforced per account, not globally", () => {
  let current = Date.parse("2026-12-29T08:00:00.000Z");
  const allow = createUserRateLimiter({
    dailyLimit: 2,
    perMinuteLimit: 1,
    now: () => current
  });

  assert.equal(allow("user-a").allowed, true);
  assert.equal(allow("user-a").allowed, false);
  assert.equal(allow("user-a").reason, "minute_limit");

  // A different account has an independent quota.
  assert.equal(allow("user-b").allowed, true);
  assert.equal(allow("user-b").allowed, false);
  assert.equal(allow("user-b").reason, "minute_limit");

  current += 60_000;
  assert.equal(allow("user-a").allowed, true);
  assert.equal(allow("user-a").allowed, false);
  assert.equal(allow("user-a").reason, "daily_limit");

  // A new UTC day resets only that account's daily count.
  current = Date.parse("2026-12-30T00:00:00.000Z");
  assert.equal(allow("user-a").allowed, true);
});

test("missing account identifiers are rejected", () => {
  const allow = createUserRateLimiter();
  assert.equal(allow("").allowed, false);
  assert.equal(allow(null).reason, "account_required");
});

test("retry-after values are positive integers", () => {
  let current = Date.parse("2026-12-29T08:00:30.000Z");
  const allow = createUserRateLimiter({ dailyLimit: 1, perMinuteLimit: 1, now: () => current });
  allow("user-a");
  const blocked = allow("user-a");
  assert.equal(blocked.allowed, false);
  assert.ok(Number.isInteger(blocked.retryAfterSeconds));
  assert.ok(blocked.retryAfterSeconds > 0);
});

 
test("rate-limit storage is bounded and never evicts an active quota bucket", () => {
  let current = Date.parse("2026-12-29T08:00:00.000Z");
  const allow = createUserRateLimiter({
    dailyLimit: 10,
    perMinuteLimit: 10,
    maxEntries: 1,
    now: () => current
  });

  assert.equal(allow("user-a").allowed, true);
  assert.equal(allow("user-b").allowed, false);
  assert.equal(allow("user-b").reason, "capacity_limit");

  // After the old entry is older than the retention window, it can be pruned.
  current += 25 * 60 * 60 * 1000;
  assert.equal(allow("user-b").allowed, true);
});
