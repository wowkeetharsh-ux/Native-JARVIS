import http from "node:http";
import { timingSafeEqual } from "node:crypto";

const PORT = Number(process.env.PORT || 10000);
const OPENAI_API_KEY = process.env.OPENAI_API_KEY || "";
const OPENAI_MODEL = process.env.OPENAI_MODEL || "gpt-6.2-sol";
const CLIENT_TOKEN = process.env.JARVIS_CLIENT_TOKEN || "";
const MAX_BODY = 16 * 1024;
const requestsByIp = new Map();
let dailyWindow = new Date().toISOString().slice(0, 10);
let dailyRequestCount = 0;
const DAILY_REQUEST_LIMIT = Math.max(1, Number(process.env.JARVIS_DAILY_REQUEST_LIMIT || 100));

const responseSchema = {
  type: "object",
  additionalProperties: false,
  properties: {
    intent: { type: "string", enum: ["chat", "research", "action", "clarify"] },
    action: { type: "string", enum: ["none", "flashlight_on", "flashlight_off", "open_app", "open_settings", "get_time", "get_date", "get_battery", "set_alarm", "set_timer", "open_dialer", "prepare_whatsapp_message"] },
    target: { type: "string" },
    reply: { type: "string" },
    sources: { type: "array", items: { type: "string" } },
    confirmation_required: { type: "boolean" },
    parameters: {
      type: "object",
      additionalProperties: false,
      properties: {
        app: { type: "string" },
        setting: { type: "string" },
        time: { type: "string" },
        minutes: { type: "string" },
        phone: { type: "string" },
        message: { type: "string" },
        language: { type: "string" }
      },
      required: ["app", "setting", "time", "minutes", "phone", "message", "language"]
    }
  },
  required: ["intent", "action", "target", "reply", "sources", "confirmation_required", "parameters"]
};

const instructions = `
You are the language and intent engine for J.A.R.V.I.S, an Android voice assistant.
Understand natural Hindi, English, Hinglish, accents, transcription errors, context and follow-up references.
Return only the requested structured object. Never claim an Android action was completed; the Android app will execute it after validating the action.
For a device/app action, use intent="action" and select only an allowed action.
Allowed targets/apps: WhatsApp, YouTube, Chrome, Camera, Settings, Phone/Dialer and installed apps by exact human-readable app name.
Allowed settings: wifi, bluetooth, airplane, display, sound, system.
Use flashlight_on / flashlight_off only when the user's intent is clear. If the phrase is ambiguous, use intent="clarify", action="none", and ask one short question.
For calls and WhatsApp messages, set confirmation_required=true. The app must show the system dialer or a pre-filled message; never place a call or send a message yourself.
For normal questions and conversation, use intent="chat" or intent="research", action="none", and provide a concise natural reply in the user's language.
Use intent="research" for requests about current/latest/today's news, live facts, current prices, schedules, or information that needs fresh web sources. Use web search when needed. For research, include URLs actually supplied by web search in the sources array; never invent URLs. For ordinary conversation, sources must be an empty array.
For a follow-up such as "how old is he?", use the recent conversation history.
If you do not understand the request, ask a short clarification rather than guessing.
Do not invent current facts. Do not treat an unrecognized command as a web-search query.
`;

function send(res, status, body) {
  const data = JSON.stringify(body);
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff"
  });
  res.end(data);
}

function authorized(req) {
  if (!CLIENT_TOKEN) return false;
  const supplied = (req.headers.authorization || "").replace(/^Bearer\s+/i, "");
  const a = Buffer.from(supplied);
  const b = Buffer.from(CLIENT_TOKEN);
  return a.length === b.length && timingSafeEqual(a, b);
}

function rateAllowed(req) {
  const today = new Date().toISOString().slice(0, 10);
  if (today !== dailyWindow) {
    dailyWindow = today;
    dailyRequestCount = 0;
    requestsByIp.clear();
  }
  if (dailyRequestCount >= DAILY_REQUEST_LIMIT) return false;
  const ip = req.socket.remoteAddress || "unknown";
  const now = Date.now();
  const recent = (requestsByIp.get(ip) || []).filter((t) => now - t < 60_000);
  if (recent.length >= 10) return false;
  recent.push(now);
  requestsByIp.set(ip, recent);
  dailyRequestCount++;
  return true;
}

async function readJson(req) {
  let size = 0;
  const chunks = [];
  for await (const chunk of req) {
    size += chunk.length;
    if (size > MAX_BODY) throw new Error("Request too large.");
    chunks.push(chunk);
  }
  return JSON.parse(Buffer.concat(chunks).toString("utf8"));
}

function extractText(data) {
  const chunks = [];
  for (const item of data.output || []) {
    if (item.type !== "message" || item.role !== "assistant") continue;
    for (const part of item.content || []) {
      if (part.type === "output_text" && typeof part.text === "string") chunks.push(part.text);
    }
  }
  return chunks.join("\n").trim();
}

const server = http.createServer(async (req, res) => {
  if (req.method === "GET" && req.url === "/health") {
    return send(res, 200, {
      ok: true,
      service: "jarvis-ai-backend",
      aiConfigured: Boolean(OPENAI_API_KEY),
      model: OPENAI_MODEL
    });
  }
  if (req.method !== "POST" || req.url !== "/api/assistant") {
    return send(res, 404, { error: "Route not found." });
  }
  // Client token is optional for this personal, rate-limited deployment. If configured, require it.
  if (CLIENT_TOKEN && !authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
  if (!rateAllowed(req)) return send(res, 429, { error: "Too many requests. Try again shortly." });
  if (!OPENAI_API_KEY) return send(res, 503, { error: "OPENAI_API_KEY is not configured on the backend." });

  try {
    const body = await readJson(req);
    const userText = String(body.text || "").trim().slice(0, 2000);
    if (!userText) return send(res, 400, { error: "Text is required." });
    const history = Array.isArray(body.history) ? body.history.slice(-8) : [];
    const context = history.map((item) => {
      const role = item.role === "assistant" ? "JARVIS" : "User";
      return role + ": " + String(item.text || "").slice(0, 1000);
    }).join("\n");
    const input = context
      ? "Recent conversation (oldest first):\n" + context + "\n\nCurrent user request: " + userText
      : userText;

    const needsSearch = /\b(today|latest|current|recent|news|price|weather|schedule|score|now)\b|आज|ताजा|नवीनतम|अभी का|वर्तमान|मौजूदा|कीमत|मौसम|समाचार|स्कोर/.test(userText.toLowerCase());
    const request = {
      model: OPENAI_MODEL,
      instructions,
      input,
      text: {
        format: {
          type: "json_schema",
          name: "jarvis_intent",
          strict: true,
          schema: responseSchema
        }
      },
      max_output_tokens: 700
    };
    // Let the model decide when a question needs current sources. The tool is not forced,
    // so ordinary chat and local-action interpretation do not have to perform a search.
    request.tools = [{ type: "web_search" }];
    request.tool_choice = "auto";
    request.include = ["web_search_call.action.sources"];

    const upstream = await fetch("https://api.openai.com/v1/responses", {
      method: "POST",
      headers: {
        "Authorization": `Bearer ${OPENAI_API_KEY}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify(request),
      signal: AbortSignal.timeout(30_000)
    });
    const raw = await upstream.json();
    if (!upstream.ok) {
      const message = raw?.error?.message || `AI provider returned HTTP ${upstream.status}.`;
      return send(res, 502, { error: message });
    }

    const output = extractText(raw);
    let parsed;
    try { parsed = JSON.parse(output); }
    catch { return send(res, 502, { error: "AI returned an invalid structured response." }); }

    const validActions = new Set(["none", "flashlight_on", "flashlight_off", "open_app", "open_settings", "get_time", "get_date", "get_battery", "set_alarm", "set_timer", "open_dialer", "prepare_whatsapp_message"]);
    if (!validActions.has(parsed.action)) return send(res, 502, { error: "AI returned an unsupported action." });
    const fetchedSources = (raw.output || [])
      .filter((item) => item.type === "web_search_call")
      .flatMap((item) => item.action?.search?.sources || item.action?.sources || [])
      .map((source) => source.url || source.uri || "")
      .filter((url) => url.startsWith("https://"));
    parsed.sources = [...new Set(fetchedSources)].slice(0, 5);
    return send(res, 200, parsed);
  } catch (error) {
    console.error("Assistant request failed:", error);
    return send(res, 500, { error: error.message || "Assistant request failed." });
  }
});

server.listen(PORT, "0.0.0.0", () => {
  console.log(`JARVIS AI backend listening on ${PORT}`);
});
