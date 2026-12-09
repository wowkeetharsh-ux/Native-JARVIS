# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.18.0 — Personal Intelligence Feature Pack**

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

- Add a Voice Code using **Emergency WhatsApp + current location**, choose 1–5 trusted contacts, and grant Android background location access.
- Say the saved JARVIS code. JARVIS obtains one current/last-known location pin and sends an approved WhatsApp Business Cloud API template through the JARVIS backend. It stays silent while processing and speaks only after the API accepts or rejects the request.
- Contacts must have agreed to receive WhatsApp emergency alerts. Create and get approval for a Utility template named `emergency_alert` with body text: `Emergency alert: {{1}} needs your help. Current location: {{2}}`.
- Configure these secrets on Render only: `WHATSAPP_ACCESS_TOKEN`, `WHATSAPP_PHONE_NUMBER_ID`, `WHATSAPP_TEMPLATE_NAME`, `WHATSAPP_TEMPLATE_LANGUAGE`, and optional `WHATSAPP_GRAPH_API_VERSION`. The default template language is `en` and API version is `v27.0`.
- The Android app never stores the Meta access token. WhatsApp API acceptance is not a delivery receipt; delivery status requires a configured Meta webhook.
