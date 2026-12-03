# JARVIS Gemini AI backend setup

## Active backend migration

The Singapore Render service returned Google's `FAILED_PRECONDITION: User location is not supported for the API use`. A replacement free Render web service was created in Oregon:

- Service: `jarvis-ai-backend-us`
- URL: `https://jarvis-ai-backend-us.onrender.com`
- Region: Oregon, USA
- Model: `gemini-3.5-flash-lite`
- Health: `https://jarvis-ai-backend-us.onrender.com/health`
- Render dashboard: https://dashboard.render.com/web/srv-dc8pgb6i0phs739pli70

Render does not support changing the region of an existing service. Keep the original Singapore service until the Oregon endpoint has been tested successfully.

## One-time secret migration required

The replacement service has `GEMINI_MODEL` and the same `JARVIS_CLIENT_TOKEN` configured. The original `GEMINI_API_KEY` is intentionally not copied automatically because Render does not expose existing secret values to the deployment tools.

1. Open the old Singapore service: https://dashboard.render.com/web/srv-dc8n2d6i0phs73d82f80
2. Open Environment. Find `GEMINI_API_KEY`, reveal it with the eye icon, and copy it.
3. Open the new Oregon service: https://dashboard.render.com/web/srv-dc8pgb6i0phs739pli70
4. Open Environment → Edit → Add Environment Variable.
5. Key: `GEMINI_API_KEY`. Value: paste the copied key. Save.
6. Wait until the new service deploy status is Live.
7. Open `https://jarvis-ai-backend-us.onrender.com/health`. It must report `aiConfigured: true` and model `gemini-3.5-flash-lite`.

Do not paste the provider key into the Android app, GitHub, or chat.

## Android app

J.A.R.V.I.S 2.4.3 pre-fills the Oregon URL and automatically migrates a stored old Singapore URL. The existing encrypted client token is unchanged; do not paste the previous token into chat.

After installing 2.4.3:
1. Open AI BRAIN.
2. Confirm URL is `https://jarvis-ai-backend-us.onrender.com`.
3. Confirm the saved token status remains present.
4. Tap **TEST AI CONNECTION**.

Google Search grounding can still be restricted by the Gemini API plan. Ordinary conversational AI should work once the model key is configured and the location issue is resolved.

## Privacy

The provider API key stays only in Render. Recognized speech text and recent conversation turns are sent to the backend; raw microphone audio is not uploaded. The app encrypts its client token with Android Keystore.
