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
# JARVIS Gemini AI connection and security

## Direct Gemini API mode (recommended for simple voice chat setup)

J.A.R.V.I.S 2.30.1 lets each user add their own Google Gemini API key inside the app. This avoids requiring a Render URL and JARVIS client token for normal voice-AI conversation.

1. Open **Settings → AI Connection** in J.A.R.V.I.S.
2. Tap **GOOGLE AI STUDIO खोलें**. The app opens the official key page: https://aistudio.google.com/app/apikey
3. Sign in with your Google Account.
4. Open **Get API key** / **API keys**, then choose **Create API key**. Select or create a Google Cloud project if prompted.
5. Copy the new key. Return to J.A.R.V.I.S, paste it into **GEMINI API KEY**, and tap **SAVE & VERIFY GEMINI API KEY**.
6. J.A.R.V.I.S checks the key against Google's model list, chooses an available model that supports generateContent, encrypts the key and clears the entry field. A **SECURE KEY SAVED** status confirms the setup.

Google's current API documentation: https://ai.google.dev/gemini-api/docs/get-started and https://ai.google.dev/api/generate-content. The app sends the API key in the x-goog-api-key HTTPS request header, not in the URL.

### Device-side protection

- The API key is encrypted with AES-GCM using a separate, non-exportable Android Keystore key.
- Ciphertext is stored in private app preferences. Android app backup is disabled.
- The AI Connection screen uses Android FLAG_SECURE so screenshots and screen recordings are blocked while that screen is open.
- The password-style input is cleared after save. If the clipboard still holds the exact pasted key, the app clears that matching clipboard item. The app does not display or provide a share/export button for the saved key.
- The key is not bundled in APK code, BuildConfig, GitHub, backend config, or application logs.
- Direct Gemini requests use HTTPS and an x-goog-api-key header. The app does not append the key to a URL or query string.

**Important limitation:** An API key used directly by an app must be decrypted in app memory to make a request. No on-device design can promise absolute protection against a rooted, malware-infected or runtime-instrumented device. Restrict the key to the Generative Language API, monitor usage/quotas, and revoke/recreate it from Google AI Studio immediately if it may have leaked. For stronger provider-secret isolation, use the optional server-only Render mode instead.

## Optional Render backend mode

The backend remains available for server-dependent integrations including OAuth/Plugins, Spotify actions and cloud sync. Configure these only if you use those features:

- Render service: jarvis-ai-backend-us
- URL: https://jarvis-ai-backend-us.onrender.com
- Backend environment variables: GEMINI_API_KEY, GEMINI_MODEL, JARVIS_CLIENT_TOKEN, plus the optional OAuth/Supabase settings in render.yaml.

In J.A.R.V.I.S, expand **OPTIONAL BACKEND CONNECTION** under Settings → AI Connection. Enter the HTTPS backend URL and JARVIS_CLIENT_TOKEN, then save and verify the token. The provider GEMINI_API_KEY belongs on Render only when using server-only mode; never commit it to GitHub or share it in chat.

The app uses Direct Gemini mode when a verified direct API key is saved. If no direct key is saved, ordinary AI chat can use the configured Render backend. Screen/document and provider-integration functions may still need the optional backend depending on the feature.

## Privacy

Recognized speech text and selected recent conversation context are sent to Gemini for answering. Raw microphone audio is not uploaded by the direct text-chat path. Screen captures are sent through the direct Gemini key only after the user explicitly starts Screen Understanding. PDF/document import may use the optional backend. Never paste a provider API key into chat, screenshots, issues, or public repositories.
