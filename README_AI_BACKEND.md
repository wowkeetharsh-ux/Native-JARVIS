# JARVIS AI backend setup

The Android app keeps wake-word detection, calculations, and approved device actions local. Natural conversation, flexible Hindi/Hinglish intent understanding, and current-information research use this optional server.

## Deploy

1. Open Render and create a new Blueprint from this GitHub repository.
2. Select the `main` branch and the `render.yaml` file.
3. Review the proposed service before approving its creation.
4. After the service is created, open its **Environment** page and set `GEMINI_API_KEY` as a secret.
5. Keep the generated `JARVIS_CLIENT_TOKEN` value private. Do not put the provider API key in the Android app or GitHub.
6. Deploy the service and open `https://YOUR-SERVICE.onrender.com/health`. A healthy service returns JSON with `ok: true`.

The backend uses the Google Gemini API with the configured Gemini model (default: gemini-2.5-flash). Gemini API availability and free-tier quotas depend on Google's current limits and may change. This backend currently does not perform live web search.

## Connect the Android app

1. Install and open J.A.R.V.I.S 2.1.
2. Scroll to **AI BRAIN • OPTIONAL BACKEND**.
3. Paste the Render service's HTTPS URL into **BACKEND HTTPS URL**.
4. Copy the generated `JARVIS_CLIENT_TOKEN` value from Render into **BACKEND ACCESS TOKEN**.
5. Tap **SAVE AI SETTINGS**.
6. Test a natural conversation, an app-launch request, and a current-information question.

The app encrypts the backend access token with Android Keystore. The provider API key is never stored in the APK. Clearing the backend URL disables AI requests; local commands remain available.

## API

- `GET /health` — service health check.
- `POST /api/assistant` — accepts recognized text and recent conversation turns; returns a constrained intent/action, a concise reply, and an empty sources array (live web search is not enabled in this Gemini version).

The app independently validates AI-suggested actions against a local allow-list. Calls and WhatsApp messages open a review screen; they are not placed or sent silently.

## Privacy and limitations

- Speech-to-text runs on Android. The app sends recognized text and recent conversation turns to the configured backend; it does not upload raw microphone audio.
- If web research is used, source links are shown in the app's detail/status area.
- The backend access token is encrypted by Android Keystore. The provider key stays on the server.
- A free hosting service may sleep while idle, so the first request after a long idle period can take longer.
- Android and Xiaomi background-microphone restrictions still apply. A backend does not bypass permissions, notification taps, or screen-lock app-launch restrictions.
