import http from "node:http";
import { timingSafeEqual } from "node:crypto";

const PORT = Number(process.env.PORT || 10000);
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-3.5-flash-lite";
const ELEVENLABS_API_KEY = process.env.ELEVENLABS_API_KEY || "";
const ELEVENLABS_MODEL_ID = process.env.ELEVENLABS_MODEL_ID || "eleven_multilingual_v2";
const CLIENT_TOKEN = process.env.JARVIS_CLIENT_TOKEN || "";
const MAX_BODY = 16 * 1024;
const requestsByIp = new Map();
const voiceRequestsByIp = new Map();
let voiceDailyWindow = new Date().toISOString().slice(0, 10);
let voiceDailyRequestCount = 0;
const VOICE_DAILY_REQUEST_LIMIT = Math.max(1, Number(process.env.JARVIS_VOICE_DAILY_REQUEST_LIMIT || 300));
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
You are JARVIS, an Android Hindi/English/Hinglish voice assistant. Understand short spoken phrases, Indian accents, transcription variations and recent context.
Return only the required JSON object. Be concise and fast.
For device/app commands, set intent="action" and choose only an allowed action: flashlight_on, flashlight_off, open_app, open_settings, get_time, get_date, get_battery, set_alarm, set_timer, open_dialer, prepare_whatsapp_message.
Allowed app targets include WhatsApp, YouTube, Chrome, Camera, Settings, Phone/Dialer and installed apps by their spoken name. Allowed settings: wifi, bluetooth, airplane, display, sound, system.
For calls and WhatsApp messages, set confirmation_required=true. Never place calls or send messages; Android displays a review screen.
For questions/conversation, use intent="chat" or "research", action="none", and reply briefly in the user's language.
Use research only for current/latest/news/weather/price/schedule/score requests. Never invent live facts or sources. If live search is unavailable, say so and leave sources empty.
For ambiguous commands, use intent="clarify" and ask one short question.
Never claim a device action is already completed; Android executes only validated actions.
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

function voiceRateAllowed(req) {
  const today = new Date().toISOString().slice(0, 10);
  if (today !== voiceDailyWindow) {
    voiceDailyWindow = today;
    voiceDailyRequestCount = 0;
    voiceRequestsByIp.clear();
  }
  if (voiceDailyRequestCount >= VOICE_DAILY_REQUEST_LIMIT) return false;
  const ip = req.socket.remoteAddress || "unknown";
  const now = Date.now();
  const recent = (voiceRequestsByIp.get(ip) || []).filter((t) => now - t < 60_000);
  if (recent.length >= 15) return false;
  recent.push(now);
  voiceRequestsByIp.set(ip, recent);
  voiceDailyRequestCount++;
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
      provider: "google-gemini",
      voiceConfigured: Boolean(ELEVENLABS_API_KEY)
    });
  }
  const isVoiceList = req.method === "GET" && req.url.startsWith("/api/voices");
  const isVoiceSynthesis = req.method === "POST" && req.url === "/api/voice/synthesize";
  if (isVoiceList || isVoiceSynthesis) {
    if (CLIENT_TOKEN && !authorized(req)) return send(res, 401, { error: "JARVIS backend token is incorrect." });
    if (!ELEVENLABS_API_KEY) return send(res, 503, { error: "ELEVENLABS_API_KEY is not configured on the backend." });
    if (!voiceRateAllowed(req)) return send(res, 429, { error: "Voice request limit reached. Try again shortly." });
    try {
      if (isVoiceList) {
        const parsedUrl = new URL(req.url, "http://localhost");
        const requestedGender = (parsedUrl.searchParams.get("gender") || "all").toLowerCase();
        if (!["all", "male", "female"].includes(requestedGender)) {
          return send(res, 400, { error: "gender must be all, male, or female." });
        }
        const upstreamUrl = new URL("https://api.elevenlabs.io/v2/voices");
        upstreamUrl.searchParams.set("page_size", "100");
        upstreamUrl.searchParams.set("include_total_count", "true");
        if (requestedGender !== "all") upstreamUrl.searchParams.set("gender", requestedGender);
        const upstream = await fetch(upstreamUrl, {
          headers: { "xi-api-key": ELEVENLABS_API_KEY, "Accept": "application/json" },
          signal: AbortSignal.timeout(15000)
        });
        const payload = await upstream.json();
        if (!upstream.ok) {
          const error = payload?.detail?.message || payload?.detail || payload?.message || "ElevenLabs voice list request failed.";
          return send(res, upstream.status, { error: String(error).slice(0, 300) });
        }
        const voices = (Array.isArray(payload.voices) ? payload.voices : []).map((voice) => ({
          voiceId: String(voice.voice_id || ""),
          name: String(voice.name || "Unnamed voice"),
          gender: String(voice.labels?.gender || "unknown").toLowerCase(),
          accent: String(voice.labels?.accent || ""),
          age: String(voice.labels?.age || ""),
          description: String(voice.description || voice.labels?.description || ""),
          previewUrl: String(voice.preview_url || ""),
          languages: Array.isArray(voice.verified_languages)
            ? voice.verified_languages.map((entry) => ({
                language: String(entry.language || ""),
                accent: String(entry.accent || ""),
                locale: String(entry.locale || "")
              }))
            : []
        })).filter((voice) => voice.voiceId);
        return send(res, 200, {
          provider: "elevenlabs",
          gender: requestedGender,
          voices,
          count: voices.length,
          nextPageToken: payload.next_page_token || null,
          hasMore: Boolean(payload.has_more)
        });
      }

      const body = await readJson(req);
      const text = String(body.text || "").trim().slice(0, 3000);
      const voiceId = String(body.voiceId || "").trim();
      if (!text) return send(res, 400, { error: "Speech text is required." });
      if (!/^[A-Za-z0-9_-]{8,80}$/.test(voiceId)) return send(res, 400, { error: "Invalid ElevenLabs voice ID." });
      const upstream = await fetch(
        "https://api.elevenlabs.io/v1/text-to-speech/" + encodeURIComponent(voiceId) + "/stream?output_format=mp3_44100_128",
        {
          method: "POST",
          headers: {
            "xi-api-key": ELEVENLABS_API_KEY,
            "Content-Type": "application/json",
            "Accept": "audio/mpeg"
          },
          body: JSON.stringify({
            text,
            model_id: ELEVENLABS_MODEL_ID,
            voice_settings: {
              stability: 0.48,
              similarity_boost: 0.82,
              style: 0.28,
              use_speaker_boost: true,
              speed: 0.96
            }
          }),
          signal: AbortSignal.timeout(45000)
        }
      );
      if (!upstream.ok) {
        const errorText = await upstream.text();
        return send(res, upstream.status, { error: "ElevenLabs speech failed: " + errorText.slice(0, 350) });
      }
      const audio = Buffer.from(await upstream.arrayBuffer());
      if (audio.length < 100 || audio.length > 20 * 1024 * 1024) {
        return send(res, 502, { error: "ElevenLabs returned an empty or oversized audio file." });
      }
      res.writeHead(200, {
        "Content-Type": "audio/mpeg",
        "Content-Length": String(audio.length),
        "Cache-Control": "no-store",
        "X-Content-Type-Options": "nosniff"
      });
      return res.end(audio);
    } catch (error) {
      console.error("ElevenLabs voice request failed:", error);
      return send(res, 502, { error: error.message || "ElevenLabs voice service unavailable." });
    }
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
    const history = Array.isArray(body.history) ? body.history.slice(-4) : [];
    const context = history.map((item) => {
      const role = item.role === "assistant" ? "JARVIS" : "User";
      return role + ": " + String(item.text || "").slice(0, 350);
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
          signal: AbortSignal.timeout(22_000)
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
        "Return only the required JSON object.",
        "For current-information requests, answer in concise natural prose, not JSON."
      );
      let raw;
      try {
        raw = await makeGeminiRequest({
          systemInstruction: { parts: [{ text: searchInstructions }] },
          contents: [{ role: "user", parts: [{ text: input }] }],
          tools: [{ google_search: {} }],
          generationConfig: {
            maxOutputTokens: 650,
            thinkingConfig: { thinkingLevel: "MINIMAL" }
          }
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
        maxOutputTokens: 360,
        thinkingConfig: { thinkingLevel: "MINIMAL" }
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
