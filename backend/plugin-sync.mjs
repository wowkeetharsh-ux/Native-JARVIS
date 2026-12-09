import { createHash, createHmac, randomBytes, createCipheriv, createDecipheriv, timingSafeEqual } from "node:crypto";

const CLIENT_TOKEN = String(process.env.JARVIS_CLIENT_TOKEN || "").trim();
const PUBLIC_URL = (process.env.JARVIS_PUBLIC_URL || "").replace(/\/$/, "");
const OAUTH_SECRET = process.env.JARVIS_OAUTH_STATE_SECRET || "";
const TOKEN_KEY = process.env.JARVIS_TOKEN_ENCRYPTION_KEY || "";
const SUPABASE_URL = (process.env.SUPABASE_URL || "").replace(/\/$/, "");
const SUPABASE_KEY = process.env.SUPABASE_SERVICE_ROLE_KEY || "";
const CALLBACK = PUBLIC_URL ? PUBLIC_URL + "/api/oauth/callback" : "";
const providers = {
  spotify: {
    clientId: process.env.SPOTIFY_CLIENT_ID || "", clientSecret: process.env.SPOTIFY_CLIENT_SECRET || "",
    authorize: "https://accounts.spotify.com/authorize", token: "https://accounts.spotify.com/api/token",
    scopes: "user-read-playback-state user-modify-playback-state user-read-currently-playing user-read-private"
  },
  google_drive: {
    clientId: process.env.GOOGLE_OAUTH_CLIENT_ID || "", clientSecret: process.env.GOOGLE_OAUTH_CLIENT_SECRET || "",
    authorize: "https://accounts.google.com/o/oauth2/v2/auth", token: "https://oauth2.googleapis.com/token",
    scopes: "https://www.googleapis.com/auth/drive.file"
  },
  notion: {
    clientId: process.env.NOTION_OAUTH_CLIENT_ID || "", clientSecret: process.env.NOTION_OAUTH_CLIENT_SECRET || "",
    authorize: "https://api.notion.com/v1/oauth/authorize", token: "https://api.notion.com/v1/oauth/token",
    scopes: ""
  }
};

function send(res, status, body, headers = {}) {
  res.writeHead(status, { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store", ...headers });
  res.end(JSON.stringify(body));
}
function authorized(req) {
  if (!CLIENT_TOKEN) return false;
  const supplied = Buffer.from((req.headers.authorization || "").replace(/^Bearer\s+/i, "").trim());
  const expected = Buffer.from(CLIENT_TOKEN.trim());
  return supplied.length === expected.length && timingSafeEqual(supplied, expected);
}
async function readBody(req, max = 2 * 1024 * 1024) {
  let size = 0; const chunks = [];
  for await (const chunk of req) { size += chunk.length; if (size > max) throw new Error("Payload too large."); chunks.push(chunk); }
  return chunks.length ? JSON.parse(Buffer.concat(chunks).toString("utf8")) : {};
}
function userId() { return createHash("sha256").update(CLIENT_TOKEN).digest("hex"); }
function stateSign(payload) {
  const body = Buffer.from(JSON.stringify(payload)).toString("base64url");
  const sig = createHmac("sha256", OAUTH_SECRET).update(body).digest("base64url");
  return body + "." + sig;
}
function stateRead(value) {
  if (!OAUTH_SECRET) throw new Error("JARVIS_OAUTH_STATE_SECRET is not configured.");
  const [body, sig] = String(value || "").split(".");
  if (!body || !sig) throw new Error("Invalid OAuth state.");
  const expected = createHmac("sha256", OAUTH_SECRET).update(body).digest();
  const supplied = Buffer.from(sig, "base64url");
  if (expected.length !== supplied.length || !timingSafeEqual(expected, supplied)) throw new Error("OAuth state signature is invalid.");
  const data = JSON.parse(Buffer.from(body, "base64url").toString("utf8"));
  if (!data.exp || data.exp < Date.now()) throw new Error("OAuth state expired.");
  return data;
}
function encrypt(value) {
  if (!/^[a-f0-9]{64}$/i.test(TOKEN_KEY)) throw new Error("JARVIS_TOKEN_ENCRYPTION_KEY must be 64 hex characters.");
  const iv = randomBytes(12), cipher = createCipheriv("aes-256-gcm", Buffer.from(TOKEN_KEY, "hex"), iv);
  const encrypted = Buffer.concat([cipher.update(JSON.stringify(value), "utf8"), cipher.final()]);
  return [iv, cipher.getAuthTag(), encrypted].map(x => x.toString("base64url")).join(".");
}
function decrypt(value) {
  const [iv, tag, data] = String(value).split(".").map(x => Buffer.from(x, "base64url"));
  const decipher = createDecipheriv("aes-256-gcm", Buffer.from(TOKEN_KEY, "hex"), iv);
  decipher.setAuthTag(tag);
  return JSON.parse(Buffer.concat([decipher.update(data), decipher.final()]).toString("utf8"));
}
function requireDatabase() {
  if (!SUPABASE_URL || !SUPABASE_KEY) throw new Error("SUPABASE_URL and SUPABASE_SERVICE_ROLE_KEY are required for secure plugin tokens and phone-PC sync.");
}
async function db(path, options = {}) {
  requireDatabase();
  const response = await fetch(SUPABASE_URL + "/rest/v1/" + path, {
    ...options,
    headers: {
      apikey: SUPABASE_KEY, Authorization: "Bearer " + SUPABASE_KEY,
      "Content-Type": "application/json", ...(options.headers || {})
    }
  });
  const text = await response.text();
  if (!response.ok) throw new Error("Supabase HTTP " + response.status + ": " + text.slice(0, 300));
  return text ? JSON.parse(text) : [];
}
async function storeToken(provider, token) {
  const now = Date.now();
  const record = {
    user_id: userId(), provider, token_ciphertext: encrypt({
      access_token: token.access_token, refresh_token: token.refresh_token || "",
      token_type: token.token_type || "Bearer", scope: token.scope || "",
      expires_at: now + Number(token.expires_in || 3600) * 1000
    }), updated_at: new Date(now).toISOString()
  };
  await db("jarvis_plugin_tokens?on_conflict=user_id,provider", {
    method: "POST", headers: { Prefer: "resolution=merge-duplicates,return=minimal" }, body: JSON.stringify(record)
  });
}
async function getToken(provider) {
  const rows = await db("jarvis_plugin_tokens?select=token_ciphertext&user_id=eq." + userId() + "&provider=eq." + encodeURIComponent(provider));
  if (!rows.length) throw new Error("Connect " + provider + " in JARVIS first.");
  const token = decrypt(rows[0].token_ciphertext);
  if (token.expires_at > Date.now() + 60_000) return token;
  if (!token.refresh_token) throw new Error("Provider token expired. Reconnect " + provider + ".");
  const cfg = providers[provider];
  let response;
  if (provider === "spotify") {
    response = await fetch(cfg.token, { method: "POST", headers: {
      Authorization: "Basic " + Buffer.from(cfg.clientId + ":" + cfg.clientSecret).toString("base64"),
      "Content-Type": "application/x-www-form-urlencoded"
    }, body: new URLSearchParams({ grant_type: "refresh_token", refresh_token: token.refresh_token }) });
  } else if (provider === "google_drive") {
    response = await fetch(cfg.token, { method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ client_id: cfg.clientId, client_secret: cfg.clientSecret, grant_type: "refresh_token", refresh_token: token.refresh_token }) });
  } else throw new Error("Notion token refresh requires reconnecting the integration.");
  const refreshed = await response.json();
  if (!response.ok) throw new Error("Token refresh failed: " + JSON.stringify(refreshed).slice(0, 250));
  await storeToken(provider, { ...refreshed, refresh_token: refreshed.refresh_token || token.refresh_token });
  return decrypt((await db("jarvis_plugin_tokens?select=token_ciphertext&user_id=eq." + userId() + "&provider=eq." + provider))[0].token_ciphertext);
}
function authUrl(provider) {
  const cfg = providers[provider];
  if (!cfg || !cfg.clientId || !cfg.clientSecret) throw new Error("Provider OAuth client ID/secret is missing in Render environment.");
  if (!CALLBACK || !OAUTH_SECRET) throw new Error("Set JARVIS_PUBLIC_URL and JARVIS_OAUTH_STATE_SECRET in Render environment.");
  const state = stateSign({ provider, user: userId(), exp: Date.now() + 10 * 60 * 1000, nonce: randomBytes(16).toString("hex") });
  const url = new URL(cfg.authorize);
  url.searchParams.set("client_id", cfg.clientId);
  url.searchParams.set("redirect_uri", CALLBACK);
  url.searchParams.set("response_type", "code");
  url.searchParams.set("state", state);
  if (cfg.scopes) url.searchParams.set("scope", cfg.scopes);
  if (provider === "spotify") url.searchParams.set("show_dialog", "true");
  if (provider === "google_drive") { url.searchParams.set("access_type", "offline"); url.searchParams.set("prompt", "consent"); }
  if (provider === "notion") url.searchParams.set("owner", "user");
  return url.toString();
}
async function exchange(provider, code) {
  const cfg = providers[provider];
  let response;
  if (provider === "spotify") {
    response = await fetch(cfg.token, { method: "POST", headers: {
      Authorization: "Basic " + Buffer.from(cfg.clientId + ":" + cfg.clientSecret).toString("base64"),
      "Content-Type": "application/x-www-form-urlencoded"
    }, body: new URLSearchParams({ grant_type: "authorization_code", code, redirect_uri: CALLBACK }) });
  } else if (provider === "google_drive") {
    response = await fetch(cfg.token, { method: "POST", headers: { "Content-Type": "application/x-www-form-urlencoded" },
      body: new URLSearchParams({ grant_type: "authorization_code", code, client_id: cfg.clientId, client_secret: cfg.clientSecret, redirect_uri: CALLBACK }) });
  } else {
    response = await fetch(cfg.token, { method: "POST", headers: {
      Authorization: "Basic " + Buffer.from(cfg.clientId + ":" + cfg.clientSecret).toString("base64"),
      "Content-Type": "application/json", "Notion-Version": "2022-06-28"
    }, body: JSON.stringify({ grant_type: "authorization_code", code, redirect_uri: CALLBACK }) });
  }
  const token = await response.json();
  if (!response.ok) throw new Error("OAuth token exchange failed: " + JSON.stringify(token).slice(0, 250));
  return token;
}
async function pluginApi(provider, endpoint, query = "") {
  const token = await getToken(provider);
  let url, headers = { Authorization: "Bearer " + token.access_token };
  if (provider === "spotify" && endpoint === "devices") url = "https://api.spotify.com/v1/me/player/devices";
  else if (provider === "spotify" && endpoint === "search") url = "https://api.spotify.com/v1/search?type=track&limit=10&q=" + encodeURIComponent(query);
  else if (provider === "spotify" && endpoint === "play") {
    if (!query.trim()) throw new Error("Song or artist name is required.");
    const searchResponse = await fetch("https://api.spotify.com/v1/search?type=track&limit=1&q=" + encodeURIComponent(query), { headers });
    const searchData = await searchResponse.json();
    if (!searchResponse.ok) throw new Error("Spotify search failed: " + JSON.stringify(searchData).slice(0, 250));
    const track = searchData.tracks?.items?.[0];
    if (!track?.uri) throw new Error("No matching Spotify track was found.");
    const playResponse = await fetch("https://api.spotify.com/v1/me/player/play", {
      method: "PUT", headers: { ...headers, "Content-Type": "application/json" },
      body: JSON.stringify({ uris: [track.uri] })
    });
    if (!playResponse.ok) throw new Error("Spotify playback failed: " + (playResponse.status === 404 ? "Open Spotify on an active device first." : "HTTP " + playResponse.status));
    return { ok: true, name: track.name, artist: (track.artists || []).map(x => x.name).join(", "), uri: track.uri };
  }
  else if (provider === "spotify" && endpoint === "pause") {
    const response = await fetch("https://api.spotify.com/v1/me/player/pause", { method: "PUT", headers });
    if (!response.ok) throw new Error("Spotify pause failed: HTTP " + response.status);
    return { ok: true };
  }
  else if (provider === "google_drive" && endpoint === "files") url = "https://www.googleapis.com/drive/v3/files?pageSize=30&fields=files(id,name,mimeType,webViewLink,modifiedTime)";
  else if (provider === "notion" && endpoint === "search") {
    url = "https://api.notion.com/v1/search"; headers["Notion-Version"] = "2022-06-28";
    const response = await fetch(url, { method: "POST", headers: { ...headers, "Content-Type": "application/json" }, body: JSON.stringify({ query }) });
    const data = await response.json(); if (!response.ok) throw new Error("Notion API failed: " + JSON.stringify(data).slice(0, 250)); return data;
  } else throw new Error("Unsupported provider operation.");
  const response = await fetch(url, { headers });
  const data = await response.json();
  if (!response.ok) throw new Error(provider + " API failed: " + JSON.stringify(data).slice(0, 250));
  return data;
}
export async function handlePluginRequest(req, res) {
  const url = new URL(req.url, "https://jarvis.local");
  if (req.method === "POST" && url.pathname === "/api/oauth/start") {
    if (!authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
    try {
      const body = await readBody(req);
      const provider = String(body.provider || "");
      if (!providers[provider]) return send(res, 400, { error: "Unsupported OAuth provider." });
      return send(res, 200, { authorizationUrl: authUrl(provider) });
    } catch (error) { return send(res, 503, { error: error.message }); }
  }
  if (req.method === "GET" && url.pathname === "/api/oauth/callback") {
    try {
      const state = stateRead(url.searchParams.get("state"));
      const provider = state.provider;
      if (!providers[provider] || state.user !== userId()) throw new Error("OAuth state does not match this JARVIS account.");
      if (url.searchParams.get("error")) throw new Error("Provider denied access: " + url.searchParams.get("error"));
      const token = await exchange(provider, url.searchParams.get("code") || "");
      await storeToken(provider, token);
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" });
      res.end("<!doctype html><meta name='viewport' content='width=device-width'><h2>J.A.R.V.I.S connected</h2><p>" + provider + " account connected securely. Return to the JARVIS app.</p>");
      return true;
    } catch (error) {
      res.writeHead(400, { "Content-Type": "text/html; charset=utf-8", "Cache-Control": "no-store" });
      res.end("<h2>J.A.R.V.I.S connection failed</h2><p>" + String(error.message).replace(/[<>]/g, "") + "</p>");
      return true;
    }
  }
  if (url.pathname === "/api/sync" && (req.method === "GET" || req.method === "PUT")) {
    if (!authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
    try {
      requireDatabase();
      const uid = userId();
      if (req.method === "GET") {
        const rows = await db("jarvis_sync_state?select=payload,updated_at&user_id=eq." + uid);
        return send(res, 200, rows[0] || { payload: {}, updated_at: null });
      }
      const body = await readBody(req, 2 * 1024 * 1024);
      const incoming = new Date(body.updatedAt || Date.now()).toISOString();
      const existing = await db("jarvis_sync_state?select=updated_at&user_id=eq." + uid);
      if (existing.length && new Date(existing[0].updated_at).getTime() > new Date(incoming).getTime()) {
        return send(res, 409, { error: "A newer device version already exists.", updated_at: existing[0].updated_at });
      }
      const rows = await db("jarvis_sync_state?on_conflict=user_id", {
        method: "POST", headers: { Prefer: "resolution=merge-duplicates,return=representation" },
        body: JSON.stringify({ user_id: uid, payload: body.payload || {}, updated_at: incoming })
      });
      return send(res, 200, rows[0] || { ok: true, updated_at: incoming });
    } catch (error) { return send(res, 503, { error: error.message }); }
  }
  if (req.method === "POST" && url.pathname === "/api/plugins/spotify/play") {
    if (!authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
    try {
      const body = await readBody(req);
      return send(res, 200, await pluginApi("spotify", "play", String(body.query || "")));
    } catch (error) { return send(res, 503, { error: error.message }); }
  }
  if (req.method === "POST" && url.pathname === "/api/plugins/spotify/pause") {
    if (!authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
    try { return send(res, 200, await pluginApi("spotify", "pause")); }
    catch (error) { return send(res, 503, { error: error.message }); }
  }
  const pluginMatch = url.pathname.match(/^\/api\/plugins\/(spotify|google_drive|notion)\/(devices|search|files)$/);
  if (req.method === "GET" && pluginMatch) {
    if (!authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
    try {
      const data = await pluginApi(pluginMatch[1], pluginMatch[2], url.searchParams.get("q") || "");
      return send(res, 200, data);
    } catch (error) { return send(res, 503, { error: error.message }); }
  }
  return false;
}
