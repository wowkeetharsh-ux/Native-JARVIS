import test from "node:test";
import assert from "node:assert/strict";
import { createHmac } from "node:crypto";
import {
  isLiveRazorpayKeyId,
  isRazorpayKeyIdForMode,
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
