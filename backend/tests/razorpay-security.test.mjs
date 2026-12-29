import test from "node:test";
import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import {
  isLiveRazorpayKeyId,
  isRazorpayKeyIdForMode,
  isSubscriptionActive,
  paymentMatchesStoredOrder,
  verifyRazorpayPaymentSignature,
  verifyRazorpayWebhookSignature
} from "../subscription.mjs";

test("only Live Mode Razorpay key IDs are accepted", () => {
  assert.equal(isLiveRazorpayKeyId("rzp_live_abc123"), true);
  assert.equal(isLiveRazorpayKeyId("rzp_test_abc123"), false);
  assert.equal(isLiveRazorpayKeyId(""), false);
  assert.equal(isLiveRazorpayKeyId(null), false);
  assert.equal(isRazorpayKeyIdForMode("rzp_live_abc123", "live"), true);
  assert.equal(isRazorpayKeyIdForMode("rzp_test_abc123", "test"), true);
  assert.equal(isRazorpayKeyIdForMode("rzp_test_abc123", "live"), false);
  assert.equal(isRazorpayKeyIdForMode("rzp_live_abc123", "test"), false);
  assert.equal(isRazorpayKeyIdForMode("rzp_live_abc123", "unknown"), false);
});

test("checkout payment signature uses server order ID and payment ID", () => {
  const secret = "unit-test-secret-not-a-real-credential";
  const orderId = "order_123ABC";
  const paymentId = "pay_456DEF";
  const signature = createHmac("sha256", secret)
    .update(orderId + "|" + paymentId, "utf8")
    .digest("hex");

  assert.equal(verifyRazorpayPaymentSignature(orderId, paymentId, signature, secret), true);
  assert.equal(verifyRazorpayPaymentSignature(orderId, paymentId, "0".repeat(64), secret), false);
  assert.equal(verifyRazorpayPaymentSignature("order_other", paymentId, signature, secret), false);
  assert.equal(verifyRazorpayPaymentSignature(orderId, paymentId, signature, ""), false);
});

test("webhook signature verifies the exact raw request body", () => {
  const secret = "webhook-unit-test-secret-not-a-real-credential";
  const rawBody = Buffer.from('{"event":"order.paid","payload":{"order":{"entity":{"id":"order_123ABC"}}}}');
  const signature = createHmac("sha256", secret).update(rawBody).digest("hex");

  assert.equal(verifyRazorpayWebhookSignature(rawBody, signature, secret), true);
  assert.equal(verifyRazorpayWebhookSignature(Buffer.from(rawBody.toString() + " "), signature, secret), false);
  assert.equal(verifyRazorpayWebhookSignature(rawBody, signature, ""), false);
});

test("pending payment recovery requires the exact stored order, amount and currency", () => {
  const order = {
    order_id: "order_123ABC",
    amount_paise: 2100,
    currency: "INR"
  };
  assert.equal(paymentMatchesStoredOrder(order, {
    id: "pay_456DEF",
    order_id: "order_123ABC",
    amount: 2100,
    currency: "INR",
    status: "captured"
  }), true);
  assert.equal(paymentMatchesStoredOrder(order, {
    id: "pay_456DEF",
    order_id: "order_other",
    amount: 2100,
    currency: "INR",
    status: "captured"
  }), false);
  assert.equal(paymentMatchesStoredOrder(order, {
    id: "pay_456DEF",
    order_id: "order_123ABC",
    amount: 4900,
    currency: "INR",
    status: "captured"
  }), false);
  assert.equal(paymentMatchesStoredOrder(order, {
    id: "pay_456DEF",
    order_id: "order_123ABC",
    amount: 2100,
    currency: "USD",
    status: "captured"
  }), false);
});

test("any valid active subscription blocks another purchase", () => {
  const now = Date.now();
  assert.equal(isSubscriptionActive({ status: "active", plan: "lifetime", expires_at: null }, now), true);
  assert.equal(isSubscriptionActive({ status: "active", plan: "month", expires_at: new Date(now + 1000).toISOString() }, now), true);
  assert.equal(isSubscriptionActive({ status: "active", plan: "month", expires_at: new Date(now - 1000).toISOString() }, now), false);
  assert.equal(isSubscriptionActive({ status: "created", plan: "month", expires_at: null }, now), false);
  assert.equal(isSubscriptionActive(null, now), false);
});
