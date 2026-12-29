import { createHmac, X509Certificate, timingSafeEqual, verify as verifySignature } from "node:crypto";
import { OAuth2Client } from "google-auth-library";

const googleClient = new OAuth2Client();
const ISSUER = "jarvis-auth";
const AUDIENCE = "jarvis-android";
const SESSION_DAYS = 30;
const FIREBASE_PROJECT_ID = String(process.env.FIREBASE_PROJECT_ID || "jarvis-243f6").trim();
const FIREBASE_CERT_URL = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com";
let firebaseCertificateCache = { values: null, expiresAt: 0 };
const AUTH_RATE_WINDOW_MS = 5 * 60 * 1000;
const AUTH_RATE_LIMIT = 25;
const AUTH_RATE_BUCKET_LIMIT = 5000;
const MAX_CONSUMED_NONCES = 100000;
const authRateBuckets = new Map();
const consumedNonces = new Map();

function authRateAllowed(req) {
  const forwarded = String(req.headers["x-forwarded-for"] || "").split(",")[0].trim();
  const ip = forwarded || String(req.socket?.remoteAddress || "unknown");
  const now = Date.now();
  const current = authRateBuckets.get(ip);
  if (!current || now - current.startedAt >= AUTH_RATE_WINDOW_MS) {
    if (authRateBuckets.size >= AUTH_RATE_BUCKET_LIMIT) {
      for (const [key, bucket] of authRateBuckets) {
        if (now - bucket.startedAt >= AUTH_RATE_WINDOW_MS) authRateBuckets.delete(key);
      }
      // Bound memory under spoofed or high-cardinality IP traffic.
      if (authRateBuckets.size >= AUTH_RATE_BUCKET_LIMIT) return false;
    }
    authRateBuckets.set(ip, { startedAt: now, count: 1 });
  } else {
    if (current.count >= AUTH_RATE_LIMIT) return false;
    current.count += 1;
  }
  return true;
}

function consumeNonce(nonce) {
  const now = Date.now();
  for (const [value, expiresAt] of consumedNonces) {
    if (expiresAt <= now) consumedNonces.delete(value);
  }
  if (consumedNonces.has(nonce)) return false;
  // Never evict an unexpired nonce: that would reopen a replay window.
  if (consumedNonces.size >= MAX_CONSUMED_NONCES) return false;
  consumedNonces.set(nonce, now + 10 * 60 * 1000);
  return true;
}

function send(res, status, body) {
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff"
  });
  res.end(JSON.stringify(body));
}

function authorized(req) {
  const expected = String(process.env.JARVIS_CLIENT_TOKEN || "").trim();
  const supplied = String(req.headers.authorization || "").replace(/^Bearer\s+/i, "").trim();
  if (!expected || !supplied) return false;
  const left = Buffer.from(supplied), right = Buffer.from(expected);
  return left.length === right.length && timingSafeEqual(left, right);
}

function secret() {
  const value = String(process.env.JARVIS_AUTH_SECRET || "");
  if (Buffer.byteLength(value, "utf8") < 32) {
    const error = new Error("JARVIS_AUTH_SECRET must contain at least 32 characters.");
    error.status = 503;
    throw error;
  }
  return value;
}

function webClientId() {
  return String(process.env.GOOGLE_WEB_CLIENT_ID || "").trim();
}

function constantTimeTextEqual(a, b) {
  const left = Buffer.from(String(a || ""));
  const right = Buffer.from(String(b || ""));
  return left.length === right.length && left.length > 0 && timingSafeEqual(left, right);
}

function signSession(account) {
  const now = Math.floor(Date.now() / 1000);
  const header = Buffer.from(JSON.stringify({ alg: "HS256", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(JSON.stringify({
    iss: ISSUER,
    aud: AUDIENCE,
    sub: account.sub,
    email: account.email,
    name: account.name || "",
    picture: account.picture || "",
    iat: now,
    exp: now + SESSION_DAYS * 24 * 60 * 60
  })).toString("base64url");
  const unsigned = header + "." + payload;
  const signature = createHmac("sha256", secret()).update(unsigned).digest("base64url");
  return { token: unsigned + "." + signature, expiresAtEpochMs: (now + SESSION_DAYS * 24 * 60 * 60) * 1000 };
}

async function loadFirebaseCertificates(forceRefresh = false) {
  const now = Date.now();
  if (!forceRefresh && firebaseCertificateCache.values && firebaseCertificateCache.expiresAt > now) {
    return firebaseCertificateCache.values;
  }
  const response = await fetch(FIREBASE_CERT_URL, {
    headers: { Accept: "application/json" },
    signal: AbortSignal.timeout(10000)
  });
  if (!response.ok) {
    const error = new Error("Firebase signing certificates are temporarily unavailable.");
    error.status = 503;
    throw error;
  }
  const values = await response.json();
  if (!values || typeof values !== "object" || Array.isArray(values)) {
    throw new Error("Firebase signing certificate response is invalid.");
  }
  const cacheControl = response.headers.get("cache-control") || "";
  const maxAge = Number(cacheControl.match(/max-age=(\d+)/i)?.[1] || 3600);
  firebaseCertificateCache = {
    values,
    expiresAt: Date.now() + Math.max(30, Math.min(maxAge, 86400)) * 1000
  };
  return values;
}

async function verifyFirebaseIdToken(token) {
  if (typeof token !== "string" || token.length < 100 || token.length > 12000) {
    throw new Error("Firebase ID token is missing or malformed.");
  }
  const parts = token.split(".");
  if (parts.length !== 3) throw new Error("Firebase ID token format is invalid.");
  const [headerPart, payloadPart, signaturePart] = parts;
  let header, payload;
  try {
    header = JSON.parse(Buffer.from(headerPart, "base64url").toString("utf8"));
    payload = JSON.parse(Buffer.from(payloadPart, "base64url").toString("utf8"));
  } catch {
    throw new Error("Firebase ID token could not be decoded.");
  }
  if (header.alg !== "RS256" || typeof header.kid !== "string" || !header.kid) {
    throw new Error("Firebase ID token signing algorithm is invalid.");
  }
  const now = Math.floor(Date.now() / 1000);
  const expectedIssuer = "https://securetoken.google.com/" + FIREBASE_PROJECT_ID;
  if (payload.aud !== FIREBASE_PROJECT_ID || payload.iss !== expectedIssuer ||
      typeof payload.sub !== "string" || !payload.sub || payload.sub.length > 128 ||
      !Number.isFinite(payload.exp) || payload.exp <= now ||
      !Number.isFinite(payload.iat) || payload.iat > now + 60 ||
      !Number.isFinite(payload.auth_time) || payload.auth_time > now + 60) {
    throw new Error("Firebase ID token issuer, audience, user or expiry is invalid.");
  }
  if (!payload.email || payload.email_verified !== true ||
      payload.firebase?.sign_in_provider !== "google.com") {
    throw new Error("Verified Google sign-in is required for J.A.R.V.I.S.");
  }

  let certificates = await loadFirebaseCertificates(false);
  if (!certificates[header.kid]) certificates = await loadFirebaseCertificates(true);
  const certificate = certificates[header.kid];
  if (typeof certificate !== "string") throw new Error("Firebase signing key was not recognized.");
  const publicKey = new X509Certificate(certificate).publicKey;
  const valid = verifySignature(
    "sha256",
    Buffer.from(headerPart + "." + payloadPart, "utf8"),
    publicKey,
    Buffer.from(signaturePart, "base64url")
  );
  if (!valid) throw new Error("Firebase ID token signature is invalid.");
  return payload;
}

function verifyLegacySession(token) {
  try {
    const parts = token.split(".");
    if (parts.length !== 3) return null;
    const [headerPart, payloadPart, signaturePart] = parts;
    const header = JSON.parse(Buffer.from(headerPart, "base64url").toString("utf8"));
    const payload = JSON.parse(Buffer.from(payloadPart, "base64url").toString("utf8"));
    if (header.alg !== "HS256" || header.typ !== "JWT" || payload.iss !== ISSUER) return null;
    const expected = createHmac("sha256", secret()).update(headerPart + "." + payloadPart).digest();
    const supplied = Buffer.from(signaturePart, "base64url");
    if (expected.length !== supplied.length || !timingSafeEqual(expected, supplied)) return null;
    const now = Math.floor(Date.now() / 1000);
    if (payload.aud !== AUDIENCE || !payload.sub ||
        !Number.isFinite(payload.exp) || payload.exp <= now ||
        !Number.isFinite(payload.iat) || payload.iat > now + 60) return null;
    return payload;
  } catch {
    return null;
  }
}

export async function getSession(req) {
  const token = String(req.headers.authorization || "").replace(/^Bearer\s+/i, "").trim();
  if (!token) return null;
  try {
    const parts = token.split(".");
    if (parts.length !== 3) return null;
    const payload = JSON.parse(Buffer.from(parts[1], "base64url").toString("utf8"));
    if (payload.iss === ISSUER) return verifyLegacySession(token);
    return await verifyFirebaseIdToken(token);
  } catch {
    return null;
  }
}

async function readJson(req) {
  let size = 0;
  const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > 24 * 1024) {
      const error = new Error("Request body too large.");
      error.status = 413;
      throw error;
    }
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString("utf8"));
}

function databaseConfig() {
  const url = String(process.env.SUPABASE_URL || "").trim().replace(/\/+$/, "");
  const key = String(process.env.SUPABASE_SERVICE_ROLE_KEY || "").trim();
  if (!url || !key) {
    const error = new Error("Supabase is not configured for JARVIS accounts.");
    error.status = 503;
    throw error;
  }
  return { url, key };
}

async function saveAccount(account) {
  const cfg = databaseConfig();
  const response = await fetch(cfg.url + "/rest/v1/jarvis_users?on_conflict=user_id", {
    method: "POST",
    headers: {
      apikey: cfg.key,
      Authorization: "Bearer " + cfg.key,
      "Content-Type": "application/json",
      Prefer: "resolution=merge-duplicates,return=minimal"
    },
    body: JSON.stringify({
      user_id: account.sub,
      email: account.email,
      display_name: account.name || "",
      picture_url: account.picture || "",
      last_login_at: new Date().toISOString(),
      updated_at: new Date().toISOString()
    }),
    signal: AbortSignal.timeout(12000)
  });
  if (!response.ok) {
    const message = await response.text();
    const error = new Error("Account record could not be saved: " + message.slice(0, 220));
    error.status = 502;
    throw error;
  }
}

async function migrateLegacyPurchase(deviceId, accountId) {
  const clean = String(deviceId || "").trim();
  if (!/^[A-Za-z0-9._-]{8,100}$/.test(clean) || clean === accountId) return;
  const cfg = databaseConfig();
  const base = cfg.url + "/rest/v1/";
  const headers = {
    apikey: cfg.key,
    Authorization: "Bearer " + cfg.key,
    Accept: "application/json",
    "Content-Type": "application/json"
  };
  const [legacyResponse, accountResponse] = await Promise.all([
    fetch(base + "jarvis_subscriptions?select=user_id,status,plan,expires_at,payment_id&user_id=eq." + encodeURIComponent(clean) + "&limit=1", { headers, signal: AbortSignal.timeout(12000) }),
    fetch(base + "jarvis_subscriptions?select=user_id&user_id=eq." + encodeURIComponent(accountId) + "&limit=1", { headers, signal: AbortSignal.timeout(12000) })
  ]);
  if (!legacyResponse.ok || !accountResponse.ok) throw new Error("Could not check legacy Premium status.");
  const legacyRows = await legacyResponse.json();
  const accountRows = await accountResponse.json();
  if (!legacyRows.length || accountRows.length) return;
  const legacy = legacyRows[0];
  const active = legacy.status === "active" && (!legacy.expires_at || Date.parse(legacy.expires_at) > Date.now());
  if (!active) return;

  const moved = await fetch(base + "jarvis_subscriptions?user_id=eq." + encodeURIComponent(clean), {
    method: "PATCH",
    headers: { ...headers, Prefer: "return=minimal" },
    body: JSON.stringify({ user_id: accountId, updated_at: new Date().toISOString() }),
    signal: AbortSignal.timeout(12000)
  });
  if (!moved.ok) throw new Error("Existing Premium could not be linked to this Google account.");
  const orders = await fetch(base + "jarvis_payment_orders?user_id=eq." + encodeURIComponent(clean), {
    method: "PATCH",
    headers: { ...headers, Prefer: "return=minimal" },
    body: JSON.stringify({ user_id: accountId, updated_at: new Date().toISOString() }),
    signal: AbortSignal.timeout(12000)
  });
  if (!orders.ok) throw new Error("Existing payment history could not be linked to this Google account.");
}

export async function handleAuthRequest(req, res) {
  const url = new URL(req.url, "http://localhost");
  if (req.method === "GET" && url.pathname === "/api/auth/config") {
    if (!authRateAllowed(req)) return send(res, 429, { error: "Too many sign-in attempts. Try again in a few minutes." });
    const clientId = webClientId();
    if (!clientId) return send(res, 503, { error: "Set GOOGLE_WEB_CLIENT_ID in Render before enabling Gmail Login." });
    return send(res, 200, { googleWebClientId: clientId });
  }
  if (req.method === "POST" && url.pathname === "/api/auth/google") {
    if (!authRateAllowed(req)) return send(res, 429, { error: "Too many sign-in attempts. Try again in a few minutes." });
    try {
      const clientId = webClientId();
      if (!clientId) return send(res, 503, { error: "Set GOOGLE_WEB_CLIENT_ID in Render." });
      const body = await readJson(req);
      const idToken = String(body.idToken || "");
      const nonce = String(body.nonce || "");
      if (idToken.length < 100 || idToken.length > 10000 || nonce.length < 20 || nonce.length > 160) {
        return send(res, 400, { error: "Google sign-in response is incomplete." });
      }
      const ticket = await googleClient.verifyIdToken({ idToken, audience: clientId });
      const payload = ticket.getPayload();
      if (!payload || !payload.sub || !payload.email || payload.email_verified !== true ||
          !String(payload.email).toLowerCase().endsWith("@gmail.com")) {
        return send(res, 401, { error: "Verified Gmail account से sign in करें।" });
      }
      if (!constantTimeTextEqual(payload.nonce, nonce) || !consumeNonce(nonce)) {
        return send(res, 401, { error: "Google sign-in security check failed. दोबारा कोशिश करें।" });
      }
      const account = {
        sub: String(payload.sub),
        email: String(payload.email).toLowerCase(),
        name: String(payload.name || "").slice(0, 180),
        picture: String(payload.picture || "").slice(0, 1000)
      };
      await saveAccount(account);
      await migrateLegacyPurchase(body.legacyDeviceId, account.sub);
      const session = signSession(account);
      return send(res, 200, {
        sessionToken: session.token,
        expiresAtEpochMs: session.expiresAtEpochMs,
        user: { id: account.sub, email: account.email, name: account.name, picture: account.picture }
      });
    } catch (error) {
      return send(res, Number(error.status) || 401, { error: error.message || "Google sign-in failed." });
    }
  }
  if (req.method === "GET" && url.pathname === "/api/auth/me") {
    const account = await getSession(req);
    if (!account) return send(res, 401, { error: "JARVIS session expired. Google से फिर sign in करें।" });
    return send(res, 200, {
      user: { id: account.sub, email: account.email, name: account.name || "", picture: account.picture || "" },
      expiresAtEpochMs: account.exp * 1000
    });
  }
  return false;
}
