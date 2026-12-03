# JARVIS Gemini AI backend setup

The Android app keeps wake-word detection, calculations, and approved device actions local. Natural Hindi/Hinglish conversation and flexible command understanding use this optional server.

## Render service

- Service: `jarvis-ai-backend`
- Backend URL: `https://jarvis-ai-backend-cowa.onrender.com`
- Model: `gemini-2.5-flash`
- Health check: `https://jarvis-ai-backend-cowa.onrender.com/health`

The Render service uses these environment variables:
- `GEMINI_API_KEY` — Google AI Studio provider key; keep it only in Render.
- `GEMINI_MODEL` — defaults to `gemini-2.5-flash`.
- `JARVIS_CLIENT_TOKEN` — private app-to-backend access token. Do not commit it to GitHub or package it inside the APK.

Gemini API free-tier quotas and availability depend on Google's current limits and can change. This backend currently does not perform live web search; the assistant should not claim to have verified live/current information.

## Set up the Android app

1. Install and open J.A.R.V.I.S 2.4.
2. Scroll to **AI BRAIN • OPTIONAL BACKEND**.
3. The Backend HTTPS URL is prefilled. Keep it as `https://jarvis-ai-backend-cowa.onrender.com`.
4. In Render → service → Environment, copy the current `JARVIS_CLIENT_TOKEN` value.
5. Paste that value into **BACKEND ACCESS TOKEN** in the app.
6. Tap **SAVE AI SETTINGS**. The token is encrypted with Android Keystore on the device.
7. Test a normal Hindi/Hinglish question and a safe app-launch command.

Never paste `GEMINI_API_KEY` into the Android app. If a client token has been shared publicly or in an unsafe place, replace it in Render and update the app with the new value.

## API

- `GET /health` — reports service health, whether Gemini is configured, and active model.
- `POST /api/assistant` — accepts recognized text and up to eight recent conversation turns; returns a constrained intent/action, a concise reply, and an empty sources array.

The app independently validates AI-suggested actions against a local allow-list. Calls and WhatsApp messages open a review screen; they are not placed or sent silently.

## Privacy and limitations

- Speech-to-text runs on Android. The app sends recognized text and recent conversation turns to the configured backend; it does not upload raw microphone audio.
- The provider API key stays on the server. The app stores only the separate client token using Android Keystore encryption.
- Render free services can sleep while idle, so the first request after a long idle period may take longer.
- Android and Xiaomi background-microphone restrictions still apply. A backend does not bypass permissions, notification taps, or screen-lock app-launch restrictions.
