# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.35.6 — Native Voice Assistant**

## Seven optional modules

1. **Long-term Memory** — Private SQLite memory, edit/delete, sensitive-memory confirmation, relevant retrieval, voice commands and date reminders.
2. **Personality** — Default, formal, funny and sarcastic styles; serious subjects always override humour. Existing Voice Studio retains selected Android TTS voices.
3. **Expenses** — Hindi/English phrase parser, SQLite ledger, totals, undo, monthly category budgets and CSV export.
4. **Screen Understanding** — Explicit one-shot Android MediaProjection consent and Android 14 mediaProjection foreground service, Gemini visual/OCR interpretation, no automatic screenshots or disk saving.
5. **Document Q&A** — TXT/PDF/notes import, local text indexing, question retrieval and Gemini answers grounded in local passages with source document names.
6. **Plugins & Sync** — Spotify, Google Drive and Notion OAuth/API routes, encrypted server-side tokens, Android Keystore token vault, Watch Later list and timestamp-based last-write-wins sync.
7. **Focus Mode** — Usage Access-based daily app limits, personality-aware reminders, snooze and configurable maximum nudges per hour.

## Backend setup for OAuth and sync

- Add variables from backend/.env.example to the Render service environment.
- Create a Supabase project and run backend/SUPABASE_SCHEMA.sql once in its SQL editor.
- Register OAuth apps for Spotify, Google and Notion. Set each callback URL to https://jarvis-ai-backend-us.onrender.com/api/oauth/callback.
- Keep provider client secrets, Supabase service-role key, token-encryption key and OAuth-state secret on Render only. Never embed them in the APK.
- PDF extraction and screen understanding use the configured Gemini backend. PDF uploads are sent only after the user selects the file; screen capture requires Android consent each time.
- Sensitive memory entries are not included in cross-device sync.

## Voice Code Recording

- Settings > Voice Code & Recording lets you choose a 2–8 digit start code (default 112).
- Say “Jarvis 112” (or your chosen code) to begin a visible recording session.
- The recorder creates a new AAC/M4A file every five minutes in Music/JARVIS Recordings.
- Android microphone privacy indicator and persistent foreground notification remain visible. Stop from that notification or Settings.
- PocketSphinx releases the microphone while MediaRecorder owns it; a voice stop-code cannot be heard until recording stops.


## Emergency WhatsApp voice code

- In Settings > Voice Code & Recording, save an emergency voice code and 1–5 trusted phone numbers. Grant location permission if you want a current/last-known location in the alert; background location may be needed when the JARVIS voice service is running while the app is not visible.
- Say the saved voice code while the phone is unlocked. JARVIS requests one location fix (or uses an available last-known location) and opens the chosen WhatsApp/WhatsApp Business chat with a pre-filled emergency message.
- **JARVIS does not send the WhatsApp message automatically.** Review the recipient and text, then press Send yourself. The emergency draft flow does not need Accessibility permission.
- Screen Control is a separate, optional Accessibility feature. It reads visible screen content or performs a clearly requested click/scroll/text entry only after an explicit user tap or voice command. It does not collect screen-content-change events continuously. Password/editable areas are excluded from text reads and redacted in temporary screenshots; screenshots are not saved locally and may be sent to the configured AI endpoint for analysis.
- This is a one-time location pin for a user-triggered alert, not continuous live tracking. Emergency contacts should agree to receive these alerts.

## J.A.R.V.I.S 2.25.0 — Navigation map

The native app has six compact bottom tabs:

1. **Home** — Voice Core, live status, Start/Stop, Manual Mic, four Quick Actions and setup-health badge.
2. **Tools** — Alarm Center, Tasks & Timers, Expenses, Documents, Screen Understanding, Focus, Plugins & Accounts, Music & Recordings.
3. **Assistant** — Voice Codes, Emergency WhatsApp SOS, Hands-free Calling and Device Shortcuts.
4. **Memory** — AI memory notes and long-term memory management.
5. **Apps Notification** — spoken notification settings, per-app custom audio and App Store.
6. **Settings** — Profile & Wake Words, Voice & Personality, AI Connection, Permissions & Diagnostics, Modules and Privacy & About.

Alarm Center presents only one selected alarm form at a time: System Alarm, Voice Alarm or Audio Alarm. Tasks & Timers has simple Timer, Task and Countdown modes. The shared `JarvisUi.kt` UI kit supplies the dark card palette and common controls. Existing service, scheduler, SharedPreferences, Intent extras and Manifest component names are intentionally preserved.

## J.A.R.V.I.S 2.26.0 — Music, identity and AI connection

- Music Library uses a collection-first album grid. Starter collections (Favorites, Happy Mix, Chill Vibes and Focus Mode) are seeded once without overwriting existing playlists. Create a collection, open it, then import one or multiple local audio/MP4 files into that collection.
- Removing a track or collection removes only its JARVIS library reference; it does not delete the original file from device storage.
- The launcher icon and main Voice Core visual now use a cyan, blue and violet neural identity. The old gold reactor artwork is removed.
- AI Connection distinguishes a token stored locally from one accepted by the backend. **VERIFY BACKEND TOKEN** calls `GET /api/client-check` and does not call Gemini. The Render `JARVIS_CLIENT_TOKEN` remains secret; the app stores it encrypted with Android Keystore. If an encrypted value cannot be opened after reinstall/key loss, enter the current Render token again.
- When backend auth is rejected during voice use, JARVIS gives one concise setup prompt rather than repeatedly saying the token is wrong. Use Settings > AI Connection to run the exact token check.

## J.A.R.V.I.S 2.27.0 — Automatic app updates

- The app checks the official GitHub latest release on launch, throttled to once every six hours. A newer stable APK triggers an update prompt.
- **DOWNLOAD UPDATE** downloads the official `JARVIS-x.y.z.apk` asset using Android DownloadManager. On completion, the system notification offers an install action; Android's package installer asks the user to confirm **UPDATE**.
- Manual check: **Settings → Notifications & App Store → CHECK FOR UPDATES NOW**.
- Do not uninstall JARVIS before an update. Installing a higher `versionCode` APK with the same application ID and signing certificate updates the existing app and retains its app data.
- The first APK containing this updater (2.27.0) must be installed over the current app once. Later releases can be detected and installed through the in-app flow.
- Android requires the user to allow **Install unknown apps** for JARVIS and approve the system installer. Fully silent installation is not available to an ordinary sideloaded app.


## J.A.R.V.I.S 2.29.0 — Simpler navigation, alarm and timer screens

- Home layout is simplified around the existing animated Voice Core, status, main Voice Core control, Manual Mic and four Quick Actions.
- Bottom navigation is Home, Tools, Assistant, Memory, Apps Notification and Settings. Alarm Center and Tasks & Timers are easy to open from Tools.
- Alarm Center offers three clear choices (System, Voice, Audio); only the selected setup form is shown. Saved Alarms and exact-alarm permission remain available.
- Tasks & Timers offers Timer, Task and Countdown modes. Per-task completion audio, default completion audio, active timers and completed history remain supported.
- No backend URL is bundled in the APK or prefilled in the AI Connection form. Enter and save an HTTPS URL yourself; the app keeps the saved endpoint on-device.
- Hands-free contact calling stays opt-in. With Contacts and Phone permissions enabled, one unique saved contact match can be called without a second confirmation; ambiguous matches and emergency numbers are refused.
- WhatsApp emergency actions now open a pre-filled draft only. JARVIS never sends the message automatically; the user reviews the recipient/message and presses Send.
- Live Screen Control can read visible screen content and perform safe named clicks, scrolling and focused non-secret text entry after the user enables Android Accessibility. Payment, send, submit, delete, transfer and permission actions still require an explicit confirmation.
## J.A.R.V.I.S 2.30.1 — Direct Gemini API connection and key protection

- Settings → AI Connection now accepts a Google Gemini API key directly. **GOOGLE AI STUDIO खोलें** opens the official API-key page; paste the key and use **SAVE & VERIFY GEMINI API KEY**.
- The app verifies the key against Google's available model list and selects a model that supports generateContent. Main voice-AI requests use the selected model directly; the Render backend is no longer required for ordinary Gemini voice chat.
- The key is encrypted with a dedicated Android Keystore AES-GCM key, saved only in private app storage, omitted from APK source/BuildConfig/logs/backup, sent only in the x-goog-api-key HTTPS header, and cleared from the form after save. The key screen blocks screenshots and screen recording, and clears a matching clipboard copy after a successful save.
- The optional Render backend settings remain available for PDF/document extraction, Plugins/OAuth and cloud sync; one-shot Screen Understanding also uses the direct Gemini key. Do not paste the Google provider key into Render unless you intentionally choose server-only mode.
- On-device keys cannot be guaranteed 100% extraction-proof on rooted or instrumented devices. Restrict the key to the Generative Language API, monitor usage/quotas, and revoke it in Google AI Studio immediately if exposed.

## J.A.R.V.I.S 2.31.0 — Alarm crash and background reliability fixes

- Root cause addressed: an alarm receiver must not start a new microphone foreground service from background on Android 14+. An exact-alarm exemption does not grant while-in-use microphone access. The alarm receiver now only informs a voice service confirmed alive in the same process; otherwise alarm playback stays independent and the notification's **VOICE REPLY** action opens JARVIS visibly before microphone startup.
- The app no longer trusts a persisted running flag after process death. The foreground microphone service maintains a process-local liveness flag and safely reports/rejects an OS-blocked start instead of letting an uncaught service-start exception terminate the app.
- Custom alarm playback falls back from a missing/unavailable selected Android TTS engine to Android's default TTS engine, and then to the device alarm ringtone if speech is unavailable. Missing or corrupt attached audio also falls back to speech/tone.
- Saved alarms are committed synchronously before scheduling. Exact alarms use AlarmClockInfo; when exact-alarm access is denied, JARVIS schedules a best-effort inexact fallback and clearly documents that Android may delay it. Daily alarms are re-scheduled after fire/reboot/time changes/permission restoration.
- Task timer TTS/foreground-start failures now produce fallback alerts instead of uncaught process crashes.
- Xiaomi setup is documented in Settings → Permissions & Diagnostics and START-HERE-HI.txt: Alarms & reminders, Background autostart, Battery saver → No restrictions, and keeping JARVIS locked in Recents.
- Android still controls microphone while-in-use access and OEM background/force-stop restrictions. Alarm playback can start in the background; hands-free voice reply requires the user to tap **VOICE REPLY** when JARVIS voice core was not already running.

## Gmail Login and account-linked Premium

J.A.R.V.I.S uses Google Credential Manager for in-app Gmail sign-in. The backend verifies the Google ID token and nonce, then uses Google's stable account sub as the JARVIS account ID. Premium orders, captured payments and subscription status are stored against that account ID, so signing in with the same Google account on another phone restores Premium.

### One-time setup

1. In Google Cloud Console, configure the OAuth consent screen and create an OAuth 2.0 Web application client ID for JARVIS. Also configure the Android OAuth client for package name com.jarvis.nativeassistant.v20 and the SHA-1 signing certificate fingerprint used to sign the APK.
2. Copy the Web application client ID (ending in .apps.googleusercontent.com) to Render as GOOGLE_WEB_CLIENT_ID. The Android app requests this value from the backend; do not put a client secret in the APK.
3. Generate a random secret of at least 32 characters and set it as JARVIS_AUTH_SECRET in Render. Keep JARVIS_CLIENT_TOKEN, SUPABASE_SERVICE_ROLE_KEY, RAZORPAY_KEY_SECRET and JARVIS_AUTH_SECRET server-side only.
4. Confirm these Render variables are set: JARVIS_CLIENT_TOKEN, JARVIS_PUBLIC_URL (where used), GOOGLE_WEB_CLIENT_ID, JARVIS_AUTH_SECRET, SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, RAZORPAY_KEY_ID and RAZORPAY_KEY_SECRET.
5. Run the updated backend/SUPABASE_SCHEMA.sql in the Supabase SQL Editor. This adds the private jarvis_users account table alongside the Premium payment tables.
6. Deploy the backend. In J.A.R.V.I.S open Settings → AI Connection, save the Render HTTPS backend URL and the existing JARVIS backend access token, then open Settings → Google Account and choose Continue with Google.

### Account and payment behaviour

- Users may continue exploring non-Premium screens without signing in. Gmail login is required before buying or restoring Premium and before opening Premium-protected features.
- Google ID tokens are verified by the backend. The server uses the verified Google sub, not the email address or a client-supplied user ID, as the account key.
- Razorpay order creation and verification require the signed JARVIS account session. Premium is unlocked only after the backend confirms that the matching Razorpay payment is captured.
- A payment made on the previous installation can be linked to the Gmail account when the user first signs in on that same installation. After that, the same Gmail account restores it on other devices. Existing subscriptions that were never linked from their original device cannot be safely claimed from a different device.
- JARVIS stores the session token encrypted with Android Keystore on the device. Sessions expire after 30 days; sign in again with Google when prompted.


## J.A.R.V.I.S 2.35.6 — Safer direct-download build

- Voice Core startup asks for Microphone and (on supported Android versions) notification permission. Camera permission is no longer requested at startup; it is requested separately for the flashlight feature.
- Accessibility-based Screen Control and spoken app-notification reading are not included in the direct-download edition. One-shot Screen Understanding remains available only after the user taps CAPTURE & UNDERSTAND and grants Android's screen-capture consent.
- The APK uses a non-debuggable Release build variant and keeps the existing signing certificate so it can update the 2.35.5 installation without deleting app data. The certificate is still the project's existing CI debug key, not a dedicated production release key.
- Version 2.35.6 was an intermediate hardening build and still declared Accessibility and Notification Listener services. Do not treat that version as the Play Protect-safe direct-download build. Install 2.35.7 instead.
- Privacy policy: https://wowkeetharsh-ux.github.io/Native-JARVIS/privacy-policy.html


## J.A.R.V.I.S 2.35.7 — Safe direct-download edition

- The Android manifest and APK no longer declare or implement an Accessibility service or Notification Listener service. The app does not request either sensitive system access.
- Accessibility-based Screen Control, screen clicking/typing and spoken reading of other apps' notifications are unavailable in this edition. Per-app notification audio is also unavailable because it depends on Notification Listener access.
- One-shot Screen Understanding remains available: open the feature, tap **CAPTURE & UNDERSTAND**, approve Android's screen-capture dialog, and the temporary frame is sent to the configured Gemini/backend endpoint for analysis. It is not saved as a file.
- Voice Core, offline wake word, alarms, timers, voice recordings, music library, memory, expenses, Google sign-in, AI chat, emergency WhatsApp draft, and normal JARVIS alarm/timer notifications remain available.
- Version 2.35.7 uses a non-debuggable Release build with the existing CI signing certificate so it can update the prior installation without uninstalling or clearing local data. This certificate is not a dedicated production release key.
- Play Protect must remain enabled. Removing the two sensitive services addresses the documented sideload block triggers, but Google may still scan the APK or show other warnings; only Google can confirm final safety status.
- Privacy policy: https://wowkeetharsh-ux.github.io/Native-JARVIS/privacy-policy.html
