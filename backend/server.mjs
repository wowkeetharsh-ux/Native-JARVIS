import http from "node:http";
import { timingSafeEqual } from "node:crypto";

const PORT = Number(process.env.PORT || 10000);
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-3.5-flash-lite";
const CLIENT_TOKEN = process.env.JARVIS_CLIENT_TOKEN || "";
const MAX_BODY = 16 * 1024;
const requestsByIp = new Map();
let dailyWindow = new Date().toISOString().slice(0, 10);
let dailyRequestCount = 0;
const DAILY_REQUEST_LIMIT = Math.max(1, Number(process.env.JARVIS_DAILY_REQUEST_LIMIT || 100));

const responseSchema = {
  type: "OBJECT",
  properties: {
    intent: { type: "STRING", enum: ["chat", "research", "action", "clarify"] },
    action: { type: "STRING", enum: ["none", "flashlight_on", "flashlight_off", "open_app", "open_settings", "get_time", "get_date", "get_battery", "set_alarm", "set_timer", "open_dialer", "prepare_whatsapp_message"] },
    target: { type: "STRING" },
    reply: { type: "STRING" },
    sources: { type: "ARRAY", items: { type: "STRING" } },
    confirmation_required: { type: "BOOLEAN" },
    parameters: {
      type: "OBJECT",
      properties: {
        app: { type: "STRING" },
        setting: { type: "STRING" },
        time: { type: "STRING" },
        minutes: { type: "STRING" },
        phone: { type: "STRING" },
        message: { type: "STRING" },
        language: { type: "STRING" }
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
Use flashlight_on / flashlight_off only when the user's intent is clear. If ambiguous, use intent="clarify", action="none", and ask one short question.
For calls and WhatsApp messages, set confirmation_required=true. The app must show the system dialer or a pre-filled message; never place a call or send a message yourself.
For normal questions and conversation, use intent="chat" or intent="research", action="none", and provide a concise natural reply in the user's language.
Use intent="research" for requests about current/latest/today's news, live facts, current prices, schedules, or information that needs fresh web sources. Do not invent sources or URLs. If live research is unavailable, clearly say so in reply and leave sources empty.
For follow-ups, use recent conversation history.
If you do not understand the request, ask a short clarification rather than guessing.
Do not invent current facts. Do not treat an unrecognized command as a web-search query.
`;

function send(res, status, body) {
  res.writeHead(status, {
    "Content-Type": "application/json; charset=utf-8",
    "Cache-Control": "no-store",
    "X-Content-Type-Options": "nosniff"
  });
  res.end(JSON.stringify(body));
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
  return (data.candidates?.[0]?.content?.parts || [])
    .map((part) => typeof part.text === "string" ? part.text : "")
    .join("\n").trim();
}

const server = http.createServer(async (req, res) => {
  if (req.method === "GET" && req.url === "/health") {
    return send(res, 200, {
      ok: true,
      service: "jarvis-ai-backend",
      aiConfigured: Boolean(GEMINI_API_KEY),
      model: GEMINI_MODEL,
      provider: "google-gemini"
    });
  }
  if (req.method !== "POST" || req.url !== "/api/assistant") {
    return send(res, 404, { error: "Route not found." });
  }
  if (CLIENT_TOKEN && !authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
  if (!rateAllowed(req)) return send(res, 429, { error: "Too many requests. Try again shortly." });
  if (!GEMINI_API_KEY) return send(res, 503, { error: "GEMINI_API_KEY is not configured on the backend." });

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
    const needsSearch = /\b(today|latest|current|recent|news|price|weather|schedule|score|now)\b|आज|ताज़ा|ताजा|नवीनतम|अभी का|वर्तमान|मौजूदा|कीमत|मौसम|समाचार|स्कोर/.test(userText.toLowerCase());

    const makeGeminiRequest = async (requestBody) => {
      const response = await fetch(
        `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(GEMINI_MODEL)}:generateContent?key=${encodeURIComponent(GEMINI_API_KEY)}`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify(requestBody),
          signal: AbortSignal.timeout(30_000)
        }
      );
      const data = await response.json();
      if (!response.ok) {
        const message = data?.error?.message || `Gemini returned HTTP ${response.status}.`;
        const error = new Error(message);
        error.statusCode = response.status;
        throw error;
      }
      return data;
    };

    if (needsSearch) {
      // Gemini 2.5 does not support Google Search grounding and JSON schema output
      // in the same generateContent request. Search is therefore a prose-only path;
      // the backend wraps it in the stable JSON contract expected by Android.
      const searchInstructions = instructions.replace(
        "Return only the requested structured object.",
        "For research requests, answer in concise natural prose, not JSON."
      );
      let raw;
      try {
        raw = await makeGeminiRequest({
          systemInstruction: { parts: [{ text: searchInstructions }] },
          contents: [{ role: "user", parts: [{ text: input }] }],
          tools: [{ google_search: {} }],
          generationConfig: { maxOutputTokens: 900, temperature: 1.0 }
        });
      } catch (searchError) {
        const searchMessage = String(searchError.message || "");
        const searchUnavailable =
          /google.?search|google_search|grounding/i.test(searchMessage) &&
          /not supported|not available|free tier|billing|enable/i.test(searchMessage);
        if (!searchUnavailable) throw searchError;
        console.warn("Google Search grounding is not available for this API tier:", searchMessage);
        return send(res, 200, {
          intent: "research",
          action: "none",
          target: "",
          reply: "इस Gemini API tier पर live Google Search उपलब्ध नहीं है, इसलिए मैं आज की या ताज़ा जानकारी verify नहीं कर पा रहा हूँ। सामान्य जानकारी वाला सवाल पूछ सकते हैं।",
          sources: [],
          confirmation_required: false,
          parameters: {
            app: "", setting: "", time: "", minutes: "",
            phone: "", message: "", language: ""
          }
        });
      }
      const reply = extractText(raw);
      if (!reply) return send(res, 502, { error: "Gemini Search returned an empty answer." });
      const groundingSources = (raw.candidates?.[0]?.groundingMetadata?.groundingChunks || [])
        .map((chunk) => chunk.web?.uri || "")
        .filter((uri) => uri.startsWith("https://"));
      return send(res, 200, {
        intent: "research",
        action: "none",
        target: "",
        reply,
        sources: [...new Set(groundingSources)].slice(0, 5),
        confirmation_required: false,
        parameters: {
          app: "", setting: "", time: "", minutes: "",
          phone: "", message: "", language: ""
        }
      });
    }

    const raw = await makeGeminiRequest({
      systemInstruction: { parts: [{ text: instructions }] },
      contents: [{ role: "user", parts: [{ text: input }] }],
      generationConfig: {
        responseMimeType: "application/json",
        responseSchema,
        maxOutputTokens: 700,
        temperature: 0.3
      }
    });

    const output = extractText(raw);
    let parsed;
    try { parsed = JSON.parse(output); }
    catch { return send(res, 502, { error: "Gemini returned an invalid structured response." }); }

    const validIntents = new Set(["chat", "research", "action", "clarify"]);
    const validActions = new Set(["none", "flashlight_on", "flashlight_off", "open_app", "open_settings", "get_time", "get_date", "get_battery", "set_alarm", "set_timer", "open_dialer", "prepare_whatsapp_message"]);
    if (!validIntents.has(parsed.intent) || !validActions.has(parsed.action) || !parsed.parameters || typeof parsed.reply !== "string") {
      return send(res, 502, { error: "Gemini returned an unsupported response." });
    }
    parsed.sources = [];
    return send(res, 200, parsed);
  } catch (error) {
    console.error("Assistant request failed:", error);
    return send(res, 500, { error: error.message || "Assistant request failed." });
  }
});

server.listen(PORT, "0.0.0.0", () => {
  console.log(`JARVIS Gemini backend listening on ${PORT}`);
});
