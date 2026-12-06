# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.9.0** is a native Android Hindi/English voice assistant with local wake-word detection, foreground microphone service, offline device commands, speech output, Gemini AI conversation, alarms, timers, and smart spoken notifications.

## 2.9.0 notification improvements

- On listener connection, all notifications already active in the shade are recorded as baseline and are not announced.
- Historic MessagingStyle messages are ignored; only the newest message is eligible for speech.
- Notification event fingerprints are hashed and stored in private app preferences, so duplicate callbacks and service restarts do not repeat the same event.
- Group-summary notifications are ignored to avoid reading accumulated chat previews.
- Events whose original notification/message timestamp is older than 24 hours are skipped.
- Default mode says sender name + app only, e.g. “Vikash Kumar के नाम से WhatsApp पर नया मैसेज आया है।”
- An explicit in-app mode lets the user choose to read the message text as well. This is not enabled by default.

## Retained features

- Permission & Background Setup Center with status for 18 permissions/capabilities.
- One-tap core runtime permission requests and direct links to Notification Access, battery-optimisation, exact-alarm, and Xiaomi Autostart settings.
- Fourteen quick Android settings shortcuts.
- Nine voice-routed settings commands: battery, sound, location, notifications, privacy, security, storage, language/input, and installed apps.

## Downloads

The latest APK and complete install ZIP are published in GitHub Releases:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

## Gemini backend

The backend is `https://jarvis-ai-backend-us.onrender.com`. Keep `GEMINI_API_KEY` private in the Render environment. Do not put provider API keys in the app, GitHub, or chat. See [README_AI_BACKEND.md](README_AI_BACKEND.md).

## Build and setup

GitHub Actions validates backend JavaScript, runs Android unit tests, builds the APK, and publishes the installable APK and complete ZIP. After installing, open Settings > Spoken Notifications. Choose sender + app only (default) or opt in to reading the message text.

## Android limits and privacy

Android does not let an app silently grant its own special permissions. Notification Access, battery exemption, exact-alarm access, and Xiaomi Autostart require user approval in system settings. Android/Xiaomi background microphone behaviour remains subject to OS policies. Notification sender/title/body metadata is handled locally by the app; notification text is spoken only when the user explicitly chooses the full-message mode.
