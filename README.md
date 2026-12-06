# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.10.0** is a native Android Hindi/English voice assistant with local wake-word detection, Gemini AI conversation, alarms, timers, once-only spoken notifications, and per-app custom notification audio.

## 2.10.0 — App-wise Notification Audio

- Open **Settings > App-wise Notification Audio**.
- A list of installed launchable apps is shown.
- For each app, select an audio file (e.g. ElevenLabs-generated MP3/WAV/M4A) from local storage or Downloads.
- Use **TEST** to preview and **REMOVE** to clear the app-specific audio.
- On a new event from that app, JARVIS plays the selected custom audio first, then speaks the sender/app announcement.
- If no audio is attached, the existing spoken notification behavior is used.
- Audio read permission is persisted through Android's document-provider URI permission.

## Smart notifications retained

- Existing active notifications are baselined on listener connection and are not announced as new.
- Historic MessagingStyle messages and group summaries are ignored.
- Hashed event fingerprints are stored in private preferences to suppress duplicate callbacks and repeats after restart.
- Events older than 24 hours are skipped.
- Default mode announces sender name + app. Full message readout is separate and off by default.

## Other features retained

- Permission & Background Setup Center, 14 Android settings shortcuts and 9 voice-routed settings commands.
- Hindi/English TTS, local wake-word, Gemini AI, alarms and timers.

## Downloads

Latest APK and complete install ZIP:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

## Gemini backend

Backend: `https://jarvis-ai-backend-us.onrender.com`. Keep `GEMINI_API_KEY` private in the Render environment. Never put provider API keys in the app, GitHub or chat.

## Android and privacy notes

Android requires user approval for Notification Access and other special settings. Selected audio files remain on-device and are read only to play the matching app's custom notification sound. Android/Xiaomi background and force-stop policies remain in effect.
