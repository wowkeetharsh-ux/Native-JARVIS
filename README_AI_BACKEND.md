# JARVIS Gemini AI backend setup

The Android app keeps wake-word detection, calculations, and approved device actions local. Natural Hindi/Hinglish conversation and flexible command understanding use this server.

## Render service

- Service: `jarvis-ai-backend`
- Backend URL: `https://jarvis-ai-backend-cowa.onrender.com`
- Model: `gemini-3.5-flash-lite`
- Health check: `https://jarvis-ai-backend-cowa.onrender.com/health`

Render environment variables:
- `GEMINI_API_KEY` — Google AI Studio provider key; keep it only in Render.
- `GEMINI_MODEL` — set to `gemini-3.5-flash-lite`.
- `JARVIS_CLIENT_TOKEN` — private app-to-backend access token. Do not commit it to GitHub or package it inside the APK.

## Set up the Android app

1. Install and open J.A.R.V.I.S 2.4.2 or newer.
2. Scroll to **AI BRAIN • OPTIONAL BACKEND**.
3. Keep the prefilled backend URL: `https://jarvis-ai-backend-cowa.onrender.com`.
4. Open Render → `jarvis-ai-backend` → Environment.
5. Find `JARVIS_CLIENT_TOKEN`. Use the eye icon to show it and the copy icon to copy its current value.
6. Paste it into **BACKEND ACCESS TOKEN** in the app.
7. Tap **SAVE AI SETTINGS**. The token is encrypted with Android Keystore on this device.
8. Tap **TEST AI CONNECTION**. A successful test shows **CONNECTED**. If it fails, the app displays the HTTP status/error detail.

Never paste `GEMINI_API_KEY` into the Android app. Do not reuse a token shared publicly in chat; use the current value in Render.

## Model and search limits

The backend uses `gemini-3.5-flash-lite`, the successor named by Google's API error for accounts that can no longer use `gemini-2.5-flash`. Google lists Gemini 3.5 Flash-Lite with free input and output token pricing on its current pricing page.

Google Search grounding is not available on this model's Free Tier according to the current pricing table. If a current/latest query receives that restriction, the backend returns a clear message rather than failing the entire AI connection or inventing a live answer. Current-information grounding may require an eligible paid tier; check Google's current pricing and limits before enabling billing.

## API and research

- `GET /health` — reports service health, whether Gemini is configured, and active model.
- `POST /api/assistant` — accepts recognized text and up to eight recent conversation turns; returns a constrained intent/action, concise reply, and source URLs when grounding is available.
- Ordinary conversation uses structured JSON output. Search grounding is attempted only for requests about current/latest/news/weather/prices/schedules/scores.

## Privacy and limitations

- Speech-to-text runs on Android. The app sends recognized text and recent conversation turns to the configured backend; it does not upload raw microphone audio.
- The provider API key stays on the server. The app stores only the separate client token using Android Keystore encryption.
- Render free services can sleep while idle, so the first request after a long idle period may take longer.
- Android and Xiaomi background-microphone restrictions still apply. A backend does not bypass permissions, notification taps, or screen-lock app-launch restrictions.
