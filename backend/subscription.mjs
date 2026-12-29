import { createHmac, timingSafeEqual } from "node:crypto";
import { getSession } from "./auth.mjs";

const PLANS = Object.freeze({
  month: { amount: 2100, days: 30, label: "1 Month" },
  year: { amount: 4900, days: 365, label: "1 Year" },
  lifetime: { amount: 9900, days: null, label: "Lifetime" }
});
const lastPaymentReconcileByUser = new Map();
const PAYMENT_RECONCILE_COOLDOWN_MS = 30_000;
const rememberedAccountIds = new Set();

export function isSubscriptionActive(row, now = Date.now()) {
  if (!row || row.status !== "active") return false;
  if (!row.expires_at) return true;
  const expires = Date.parse(row.expires_at);
  return Number.isFinite(expires) && expires > now;
}

function send(res, status, body) {
  res.writeHead(status, { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" });
  res.end(JSON.stringify(body));
}

function constantTimeHexMatch(expectedHex, suppliedHex) {
  const supplied = String(suppliedHex || "").trim().toLowerCase();
  if (!/^[a-f0-9]{64}$/.test(supplied)) return false;
  const expected = Buffer.from(expectedHex, "hex");
  const actual = Buffer.from(supplied, "hex");
  return expected.length === actual.length && timingSafeEqual(expected, actual);
}

export function isLiveRazorpayKeyId(keyId) {
  return typeof keyId === "string" && keyId.startsWith("rzp_live_") && keyId.length > 12;
}

export function isRazorpayKeyIdForMode(keyId, mode) {
  if (mode === "live") return isLiveRazorpayKeyId(keyId);
  return mode === "test" && typeof keyId === "string" &&
    keyId.startsWith("rzp_test_") && keyId.length > 12;
}

export function verifyRazorpayPaymentSignature(orderId, paymentId, signature, keySecret) {
  if (!/^order_[A-Za-z0-9]+$/.test(String(orderId || "")) ||
      !/^pay_[A-Za-z0-9]+$/.test(String(paymentId || "")) ||
      !keySecret) return false;
  const expected = createHmac("sha256", keySecret)
    .update(String(orderId) + "|" + String(paymentId), "utf8")
    .digest("hex");
  return constantTimeHexMatch(expected, signature);
}

export function verifyRazorpayWebhookSignature(rawBody, signature, webhookSecret) {
  if (!rawBody || !webhookSecret) return false;
  const expected = createHmac("sha256", webhookSecret)
    .update(rawBody)
    .digest("hex");
  return constantTimeHexMatch(expected, signature);
}

async function readJson(req) {
  let size = 0;
  const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 32 * 1024) throw new Error("Request body too large.");
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString("utf8"));
}

async function readRawBody(req) {
  let size = 0;
  const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 256 * 1024) throw new Error("Webhook body too large.");
    chunks.push(chunk);
  }
  return Buffer.concat(chunks);
}

function config() {
  const mode = String(process.env.JARVIS_RAZORPAY_MODE || "live").trim().toLowerCase();
  if (mode !== "live" && mode !== "test") {
    const error = new Error("JARVIS_RAZORPAY_MODE must be either live or test.");
    error.status = 503;
    throw error;
  }

  const testMode = mode === "test";
  const keyId = String(process.env[testMode ? "RAZORPAY_TEST_KEY_ID" : "RAZORPAY_KEY_ID"] || "").trim();
  const keySecret = String(process.env[testMode ? "RAZORPAY_TEST_KEY_SECRET" : "RAZORPAY_KEY_SECRET"] || "").trim();
  const webhookSecret = String(process.env[testMode ? "RAZORPAY_TEST_WEBHOOK_SECRET" : "RAZORPAY_WEBHOOK_SECRET"] || "").trim();
  const supabaseUrl = String(process.env.SUPABASE_URL || "").trim().replace(/\/+$/, "");
  const serviceKey = String(process.env.SUPABASE_SERVICE_ROLE_KEY || "").trim();

  if (!isRazorpayKeyIdForMode(keyId, mode)) {
    const prefix = testMode ? "rzp_test_" : "rzp_live_";
    const error = new Error(`Razorpay ${mode} mode key required. Expected a key ID beginning with ${prefix}.`);
    error.status = 503;
    throw error;
  }
  if (!keySecret || !supabaseUrl || !serviceKey) {
    const error = new Error(testMode
      ? "Test Premium backend is not configured. Set RAZORPAY_TEST_KEY_ID, RAZORPAY_TEST_KEY_SECRET and Supabase test tables."
      : "Premium backend अभी configure नहीं है। Render में Live Razorpay और Supabase variables भरें और Supabase SQL चलाएँ।");
    error.status = 503;
    throw error;
  }
  return {
    mode,
    keyId,
    keySecret,
    webhookSecret,
    supabaseUrl,
    serviceKey,
    paymentOrdersTable: testMode ? "jarvis_test_payment_orders" : "jarvis_payment_orders",
    subscriptionsTable: testMode ? "jarvis_test_subscriptions" : "jarvis_subscriptions",
    activateRpc: testMode ? "jarvis_activate_test_payment" : "jarvis_activate_payment"
  };
}

async function supabaseRequest(cfg, table, method, query = "", body = null, prefer = "") {
  const headers = {
    apikey: cfg.serviceKey,
    Authorization: "Bearer " + cfg.serviceKey,
    Accept: "application/json"
  };
  if (body !== null) headers["Content-Type"] = "application/json";
  if (prefer) headers.Prefer = prefer;
  const response = await fetch(cfg.supabaseUrl + "/rest/v1/" + table + (query ? "?" + query : ""), {
    method, headers, body: body === null ? undefined : JSON.stringify(body), signal: AbortSignal.timeout(15000)
  });
  const text = await response.text();
  let data = [];
  try { data = text ? JSON.parse(text) : []; } catch { data = []; }
  if (!response.ok) {
    const error = new Error(data?.message || data?.hint || ("Supabase returned HTTP " + response.status));
    error.status = 502;
    throw error;
  }
  return data;
}

async function supabaseRpc(cfg, functionName, body) {
  const response = await fetch(cfg.supabaseUrl + "/rest/v1/rpc/" + functionName, {
    method: "POST",
    headers: {
      apikey: cfg.serviceKey,
      Authorization: "Bearer " + cfg.serviceKey,
      Accept: "application/json",
      "Content-Type": "application/json"
    },
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(15000)
  });
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : null; } catch { data = null; }
  if (!response.ok) {
    const error = new Error(data?.message || data?.hint || ("Supabase payment activation returned HTTP " + response.status));
    error.status = 502;
    throw error;
  }
  return data;
}

async function razorpayRequest(cfg, path, method, body = null) {
  const auth = Buffer.from(cfg.keyId + ":" + cfg.keySecret).toString("base64");
  const response = await fetch("https://api.razorpay.com/v1" + path, {
    method,
    headers: {
      Authorization: "Basic " + auth,
      Accept: "application/json",
      ...(body === null ? {} : { "Content-Type": "application/json" })
    },
    body: body === null ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(20000)
  });
  const data = await response.json().catch(() => ({}));
  if (!response.ok) {
    const error = new Error(data?.error?.description || ("Razorpay returned HTTP " + response.status));
    error.status = response.status >= 500 ? 502 : 400;
    throw error;
  }
  return data;
}

async function readSubscription(cfg, accountId) {
  const rows = await supabaseRequest(cfg, cfg.subscriptionsTable, "GET",
    "user_id=eq." + encodeURIComponent(accountId) + "&select=user_id,plan,status,expires_at,payment_id&limit=1");
  return rows[0] || null;
}

async function rememberAccountIdentity(cfg, account) {
  const userId = String(account?.sub || "").trim();
  const email = String(account?.email || "").trim().toLowerCase();
  if (!userId || !email || rememberedAccountIds.has(userId)) return;

  const existing = await supabaseRequest(cfg, "jarvis_users", "GET",
    "user_id=eq." + encodeURIComponent(userId) + "&select=user_id&limit=1");
  if (!existing.length) {
    const now = new Date().toISOString();
    await supabaseRequest(cfg, "jarvis_users", "POST", "?on_conflict=user_id", {
      user_id: userId,
      email,
      display_name: "",
      picture_url: "",
      last_login_at: now,
      updated_at: now
    }, "resolution=ignore-duplicates,return=minimal");
  }

  rememberedAccountIds.add(userId);
  if (rememberedAccountIds.size > 20000) {
    const oldest = rememberedAccountIds.values().next().value;
    if (oldest) rememberedAccountIds.delete(oldest);
  }
}

async function readPaymentOrder(cfg, orderId, accountId = "") {
  const filters = ["order_id=eq." + encodeURIComponent(orderId)];
  if (accountId) filters.push("user_id=eq." + encodeURIComponent(accountId));
  const rows = await supabaseRequest(cfg, cfg.paymentOrdersTable, "GET",
    filters.join("&") + "&select=*&limit=1");
  return rows[0] || null;
}

function statusPayload(row) {
  const expires = row?.expires_at ? Date.parse(row.expires_at) : null;
  const active = isSubscriptionActive(row);
  return {
    active,
    plan: active ? row.plan : "",
    expiresAtEpochMs: active && expires !== null ? expires : null,
    lifetime: active && expires === null
  };
}

export function paymentMatchesStoredOrder(order, payment) {
  return Boolean(order && payment &&
    payment.order_id === order.order_id &&
    Number(payment.amount) === Number(order.amount_paise) &&
    String(payment.currency || "").toUpperCase() === String(order.currency || "INR").toUpperCase());
}

async function activateCapturedPayment(cfg, order, payment) {
  const orderId = String(order?.order_id || "");
  const paymentId = String(payment?.id || "");
  if (!order || !PLANS[order.plan]) throw new Error("Payment order or Premium plan was not found.");
  if (payment.status !== "captured" && payment.captured !== true) {
    const error = new Error("Payment has not been captured. Premium is still locked.");
    error.status = 402;
    throw error;
  }
  if (payment.order_id !== orderId ||
      Number(payment.amount) !== Number(order.amount_paise) ||
      payment.currency !== "INR" ||
      Number(order.amount_paise) !== PLANS[order.plan].amount ||
      order.currency !== "INR") {
    const error = new Error("Captured payment does not match the stored JARVIS order.");
    error.status = 409;
    throw error;
  }
  const result = await supabaseRpc(cfg, cfg.activateRpc, {
    p_order_id: orderId,
    p_user_id: String(order.user_id),
    p_payment_id: paymentId,
    p_amount_paise: Number(order.amount_paise)
  });
  return result || { active: false, plan: "", expiresAtEpochMs: null, lifetime: false };
}

async function createOrder(req, res) {
  const account = await getSession(req);
  if (!account) return send(res, 401, { error: "Gmail से sign in करें।" });
  const accountId = String(account.sub);
  const cfg = config();
  const body = await readJson(req);
  const planId = String(body.plan || "");
  const plan = PLANS[planId];
  if (!plan) return send(res, 400, { error: "Please choose a valid Premium plan." });

  const existing = await readSubscription(cfg, accountId);
  if (isSubscriptionActive(existing)) {
    return send(res, 409, {
      error: "J.A.R.V.I.S PRO पहले से active है। दोबारा payment की जरूरत नहीं है।",
      subscription: statusPayload(existing)
    });
  }

  const order = await razorpayRequest(cfg, "/orders", "POST", {
    amount: plan.amount,
    currency: "INR",
    receipt: ("jarvis_" + Date.now().toString(36)).slice(0, 40),
    notes: { product: "J.A.R.V.I.S Premium", plan: planId, user_id: accountId }
  });
  await supabaseRequest(cfg, cfg.paymentOrdersTable, "POST", "", {
    order_id: order.id, user_id: accountId, plan: planId,
    amount_paise: plan.amount, currency: "INR", status: "created"
  }, "return=minimal");
  return send(res, 200, {
    orderId: order.id, keyId: cfg.keyId, amount: plan.amount,
    currency: "INR", plan: planId, planName: plan.label, mode: cfg.mode
  });
}

async function verifyPayment(req, res) {
  const account = await getSession(req);
  if (!account) return send(res, 401, { error: "Gmail से sign in करें।" });
  const accountId = String(account.sub);
  const cfg = config();
  const body = await readJson(req);
  const orderId = String(body.orderId || "").trim();
  const paymentId = String(body.paymentId || "").trim();
  const signature = String(body.signature || "").trim();
  if (!/^order_[A-Za-z0-9]+$/.test(orderId) || !/^pay_[A-Za-z0-9]+$/.test(paymentId)) {
    return send(res, 400, { error: "Invalid payment reference." });
  }

  const order = await readPaymentOrder(cfg, orderId, accountId);
  if (!order) return send(res, 404, { error: "Payment order was not found for this Google account." });
  if (!verifyRazorpayPaymentSignature(order.order_id, paymentId, signature, cfg.keySecret)) {
    return send(res, 401, { error: "Razorpay payment signature is invalid. Premium नहीं खोला गया।" });
  }

  const used = await supabaseRequest(cfg, cfg.paymentOrdersTable, "GET",
    "payment_id=eq." + encodeURIComponent(paymentId) + "&select=order_id&limit=1");
  if (used[0] && used[0].order_id !== orderId) return send(res, 409, { error: "This payment was already used." });

  let payment = await razorpayRequest(cfg, "/payments/" + encodeURIComponent(paymentId), "GET");
  if (payment.order_id !== orderId || Number(payment.amount) !== Number(order.amount_paise) || payment.currency !== "INR") {
    return send(res, 400, { error: "Payment details do not match the selected order." });
  }
  if (payment.status === "authorized") {
    payment = await razorpayRequest(cfg, "/payments/" + encodeURIComponent(paymentId) + "/capture", "POST", {
      amount: Number(order.amount_paise), currency: "INR"
    });
  }
  const activated = await activateCapturedPayment(cfg, order, payment);
  return send(res, 200, activated);
}

async function reconcilePendingPayments(cfg, accountId, currentSubscription) {
  if (isSubscriptionActive(currentSubscription)) return;

  const now = Date.now();
  const lastCheck = lastPaymentReconcileByUser.get(accountId) || 0;
  if (now - lastCheck < PAYMENT_RECONCILE_COOLDOWN_MS) return;
  lastPaymentReconcileByUser.set(accountId, now);
  if (lastPaymentReconcileByUser.size > 5000) {
    for (const [userId, checkedAt] of lastPaymentReconcileByUser) {
      if (now - checkedAt > PAYMENT_RECONCILE_COOLDOWN_MS * 4) lastPaymentReconcileByUser.delete(userId);
    }
  }

  const since = new Date(now - 7 * 24 * 60 * 60 * 1000).toISOString();
  const query = [
    "user_id=eq." + encodeURIComponent(accountId),
    "status=eq.created",
    "created_at=gte." + encodeURIComponent(since),
    "select=order_id,user_id,plan,amount_paise,currency,status,created_at",
    "order=created_at.desc",
    "limit=3"
  ].join("&");
  const orders = await supabaseRequest(cfg, cfg.paymentOrdersTable, "GET", query);

  await Promise.all(orders.map(async (order) => {
    try {
      const result = await razorpayRequest(cfg, "/orders/" + encodeURIComponent(order.order_id) + "/payments", "GET");
      const payments = Array.isArray(result?.items) ? result.items : [];
      for (const candidate of payments) {
        if (!candidate?.id || !paymentMatchesStoredOrder(order, candidate)) continue;
        let payment = candidate;
        if (payment.status === "authorized") {
          payment = await razorpayRequest(cfg, "/payments/" + encodeURIComponent(payment.id) + "/capture",
            "POST", { amount: Number(order.amount_paise), currency: "INR" });
        }
        if (payment.status === "captured" || payment.captured === true) {
          await activateCapturedPayment(cfg, order, payment);
          break;
        }
      }
    } catch (error) {
      console.warn("JARVIS pending payment reconciliation skipped:", error?.message || "Unknown error");
    }
  }));
}

async function subscriptionStatus(req, res) {
  const account = await getSession(req);
  if (!account) return send(res, 401, { error: "Gmail से sign in करें।" });
  const cfg = config();
  const accountId = String(account.sub);
  await rememberAccountIdentity(cfg, account);
  let subscription = await readSubscription(cfg, accountId);
  if (!isSubscriptionActive(subscription)) {
    await reconcilePendingPayments(cfg, accountId, subscription);
    subscription = await readSubscription(cfg, accountId);
  }
  return send(res, 200, statusPayload(subscription));
}

async function razorpayWebhook(req, res) {
  const cfg = config();
  if (!cfg.webhookSecret) {
    const variable = cfg.mode === "test" ? "RAZORPAY_TEST_WEBHOOK_SECRET" : "RAZORPAY_WEBHOOK_SECRET";
    return send(res, 503, { error: variable + " is not configured." });
  }
  const rawBody = await readRawBody(req);
  const signature = String(req.headers["x-razorpay-signature"] || "");
  if (!verifyRazorpayWebhookSignature(rawBody, signature, cfg.webhookSecret)) {
    return send(res, 401, { error: "Invalid Razorpay webhook signature." });
  }

  let payload;
  try { payload = JSON.parse(rawBody.toString("utf8")); }
  catch { return send(res, 400, { error: "Invalid Razorpay webhook JSON." }); }

  const event = String(payload.event || "");
  if (event !== "order.paid" && event !== "payment.captured") {
    return send(res, 200, { ok: true, ignored: true });
  }
  const payment = payload.payload?.payment?.entity;
  const orderId = String(payload.payload?.order?.entity?.id || payment?.order_id || "");
  if (!orderId || !payment?.id) return send(res, 400, { error: "Razorpay webhook payment/order data is incomplete." });
  if (event === "order.paid" && payload.payload?.order?.entity?.status !== "paid") {
    return send(res, 409, { error: "Razorpay order event is not marked paid." });
  }

  const order = await readPaymentOrder(cfg, orderId);
  if (!order) return send(res, 404, { error: "JARVIS payment order not found." });
  const activated = await activateCapturedPayment(cfg, order, payment);
  return send(res, 200, { ok: true, active: Boolean(activated?.active), eventId: String(req.headers["x-razorpay-event-id"] || "") });
}

export async function handleSubscriptionRequest(req, res) {
  const url = new URL(req.url, "http://localhost");
  const route = url.pathname;
  if (req.method === "POST" && route === "/api/subscription/webhook") {
    try { await razorpayWebhook(req, res); }
    catch (error) { send(res, Number(error.status) || 500, { error: error.message || "Razorpay webhook failed." }); }
    return true;
  }

  const recognized = (req.method === "POST" && (route === "/api/subscription/create-order" || route === "/api/subscription/verify"))
    || (req.method === "GET" && route === "/api/subscription/status");
  if (!recognized) return false;
  try {
    if (req.method === "POST" && route === "/api/subscription/create-order") await createOrder(req, res);
    else if (req.method === "POST" && route === "/api/subscription/verify") await verifyPayment(req, res);
    else await subscriptionStatus(req, res);
  } catch (error) {
    send(res, Number(error.status) || 500, { error: error.message || "Premium subscription request failed." });
  }
  return true;
}
