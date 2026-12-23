import { timingSafeEqual } from "node:crypto";

const PLANS = Object.freeze({
  month: { amount: 2100, days: 30, label: "1 Month" },
  year: { amount: 4900, days: 365, label: "1 Year" },
  lifetime: { amount: 9900, days: null, label: "Lifetime" }
});

function send(res, status, body) {
  res.writeHead(status, { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff" });
  res.end(JSON.stringify(body));
}

function authorized(req) {
  const expected = String(process.env.JARVIS_CLIENT_TOKEN || "").trim();
  const supplied = String(req.headers.authorization || "").replace(/^Bearer\\s+/i, "").trim();
  if (!expected || !supplied) return false;
  const left = Buffer.from(supplied), right = Buffer.from(expected);
  return left.length === right.length && timingSafeEqual(left, right);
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

function config() {
  const keyId = String(process.env.RAZORPAY_KEY_ID || "").trim();
  const keySecret = String(process.env.RAZORPAY_KEY_SECRET || "").trim();
  const supabaseUrl = String(process.env.SUPABASE_URL || "").trim().replace(/\\/$/, "");
  const serviceKey = String(process.env.SUPABASE_SERVICE_ROLE_KEY || "").trim();
  if (!keyId || !keySecret || !supabaseUrl || !serviceKey) {
    const error = new Error("Premium payment backend अभी configure नहीं है। Render में Razorpay और Supabase variables भरें और subscription SQL चलाएँ।");
    error.status = 503;
    throw error;
  }
  return { keyId, keySecret, supabaseUrl, serviceKey };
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

function cleanDeviceId(value) {
  const id = String(value || "").trim();
  if (!/^[A-Za-z0-9._-]{8,100}$/.test(id)) throw new Error("Invalid installation ID.");
  return id;
}

async function readSubscription(cfg, deviceId) {
  const rows = await supabaseRequest(cfg, "jarvis_subscriptions", "GET",
    "user_id=eq." + encodeURIComponent(deviceId) + "&select=user_id,plan,status,expires_at,payment_id&limit=1");
  return rows[0] || null;
}

function statusPayload(row) {
  const expires = row?.expires_at ? Date.parse(row.expires_at) : null;
  const active = Boolean(row && row.status === "active" && (expires === null || (Number.isFinite(expires) && expires > Date.now())));
  return {
    active, plan: active ? row.plan : "", expiresAtEpochMs: active && expires !== null ? expires : null,
    lifetime: active && expires === null
  };
}

async function createOrder(req, res) {
  if (!authorized(req)) return send(res, 401, { error: "JARVIS backend access token is incorrect." });
  const cfg = config();
  const body = await readJson(req);
  const deviceId = cleanDeviceId(body.deviceId);
  const planId = String(body.plan || "");
  const plan = PLANS[planId];
  if (!plan) return send(res, 400, { error: "Please choose a valid Premium plan." });

  const existing = await readSubscription(cfg, deviceId);
  if (existing?.status === "active" && existing.plan === "lifetime" && !existing.expires_at) {
    return send(res, 409, { error: "Lifetime Premium पहले से active है।" });
  }

  const order = await razorpayRequest(cfg, "/orders", "POST", {
    amount: plan.amount,
    currency: "INR",
    receipt: ("jarvis_" + Date.now().toString(36)).slice(0, 40),
    notes: { product: "J.A.R.V.I.S Premium", plan: planId, device_id: deviceId }
  });
  await supabaseRequest(cfg, "jarvis_payment_orders", "POST", "", {
    order_id: order.id, user_id: deviceId, plan: planId,
    amount_paise: plan.amount, currency: "INR", status: "created"
  }, "return=minimal");
  return send(res, 200, {
    orderId: order.id, keyId: cfg.keyId, amount: plan.amount,
    currency: "INR", plan: planId, planName: plan.label
  });
}

async function verifyPayment(req, res) {
  if (!authorized(req)) return send(res, 401, { error: "JARVIS backend access token is incorrect." });
  const cfg = config();
  const body = await readJson(req);
  const deviceId = cleanDeviceId(body.deviceId);
  const orderId = String(body.orderId || "").trim();
  const paymentId = String(body.paymentId || "").trim();
  if (!/^order_[A-Za-z0-9]+$/.test(orderId) || !/^pay_[A-Za-z0-9]+$/.test(paymentId)) {
    return send(res, 400, { error: "Invalid payment reference." });
  }

  const rows = await supabaseRequest(cfg, "jarvis_payment_orders", "GET",
    "order_id=eq." + encodeURIComponent(orderId) + "&user_id=eq." + encodeURIComponent(deviceId) + "&select=*&limit=1");
  const order = rows[0];
  if (!order) return send(res, 404, { error: "Payment order was not found for this installation." });
  if (order.status === "paid" && order.payment_id === paymentId) {
    return send(res, 200, statusPayload(await readSubscription(cfg, deviceId)));
  }
  if (order.status !== "created") return send(res, 409, { error: "This payment order is no longer pending." });
  if (Number(order.amount_paise) !== PLANS[order.plan]?.amount || order.currency !== "INR") {
    return send(res, 409, { error: "Stored order amount does not match this Premium plan." });
  }

  const used = await supabaseRequest(cfg, "jarvis_payment_orders", "GET",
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
  if (payment.status !== "captured") {
    return send(res, 402, { error: "Payment has not been captured yet. Premium is still locked." });
  }

  const plan = PLANS[order.plan];
  const current = await readSubscription(cfg, deviceId);
  const now = Date.now();
  if (current?.status === "active" && current.plan === "lifetime" && !current.expires_at) {
    return send(res, 409, { error: "Lifetime Premium पहले से active है।" });
  }
  let expiry = null;
  if (plan.days !== null) {
    const existingExpiry = current?.expires_at ? Date.parse(current.expires_at) : 0;
    const start = Math.max(now, Number.isFinite(existingExpiry) ? existingExpiry : 0);
    expiry = new Date(start + plan.days * 24 * 60 * 60 * 1000).toISOString();
  }

  await supabaseRequest(cfg, "jarvis_subscriptions", "POST", "on_conflict=user_id", {
    user_id: deviceId, plan: order.plan, status: "active", expires_at: expiry,
    payment_id: paymentId, updated_at: new Date().toISOString()
  }, "resolution=merge-duplicates,return=minimal");
  await supabaseRequest(cfg, "jarvis_payment_orders", "PATCH",
    "order_id=eq." + encodeURIComponent(orderId) + "&user_id=eq." + encodeURIComponent(deviceId), {
      status: "paid", payment_id: paymentId, updated_at: new Date().toISOString()
    }, "return=minimal");
  return send(res, 200, statusPayload(await readSubscription(cfg, deviceId)));
}

async function subscriptionStatus(req, res) {
  if (!authorized(req)) return send(res, 401, { error: "JARVIS backend access token is incorrect." });
  const cfg = config();
  const url = new URL(req.url, "http://localhost");
  const deviceId = cleanDeviceId(url.searchParams.get("deviceId"));
  return send(res, 200, statusPayload(await readSubscription(cfg, deviceId)));
}

export async function handleSubscriptionRequest(req, res) {
  const url = new URL(req.url, "http://localhost");
  const route = url.pathname;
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
