# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.13.0** is a native Android Hindi/English voice assistant with local wake-word detection, Gemini AI, alarms, timers, once-only notifications, custom notification audio per app, and an animated voice-reactive Energy Core.

## 2.13.0 — Reactive Energy Core

- Home screen uses a larger amber energy core inspired by the supplied reference: rotating tilted orbit rings, radial rays, orbiting sparks, and a bright nucleus.
- During listening, the core changes its pulse and shake in response to microphone RMS input.
- During JARVIS speech, synthesized Android TTS PCM energy drives the core pulse; different rotation and motion styles distinguish listening, speaking, thinking, and standby.
- The core is drawn natively with Android Canvas; it is not a static screenshot or video.

## 2.11.0 — App Store and separate TTS control

- Settings now contains one **App Store** entry; the full installed-app audio list is moved to its own screen.
- Open Settings > App Store to manage custom notification audio for installed launcher apps.
- Attach, preview, replace, or remove each app's ElevenLabs-generated MP3/WAV/M4A audio.
- Each app has its own checkbox: **“Custom audio के बाद JARVIS की TTS voice भी बोले”**.
- The TTS-after-audio option is ON by default to preserve the previous behavior. Turn it OFF for an app to play only its custom audio, without the extra spoken JARVIS announcement.
- The setting is stored separately per app and remains saved across app restarts.
- If no custom audio is attached to an app, the normal JARVIS spoken notification behavior remains in use.

## Once-only notifications retained

- Active notifications are baselined when the listener connects and are not announced as new.
- Historic MessagingStyle messages and group-summary notifications are ignored.
- Hashed event fingerprints persist in private preferences to suppress duplicate callbacks and repeat announcements after restart.
- Events older than 24 hours are skipped.
- Sender + app announcement is the default. Reading notification message text is a separate opt-in.

## Other features retained

- Permission & Background Setup Center with 18 permissions/capabilities.
- Fourteen Android settings shortcuts and nine voice-routed settings commands.
- Hindi/English TTS, local wake-word, Gemini AI, alarms and timers.

## Downloads

Latest APK and complete install ZIP:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

## Gemini backend

Backend: `https://jarvis-ai-backend-us.onrender.com`. Keep `GEMINI_API_KEY` private in the Render environment. Never put provider API keys in the app, GitHub or chat.

## Android and privacy notes

Android requires user approval for Notification Access and other special settings. Selected audio files remain on-device and are read only to play the matching app's custom notification sound. Android/Xiaomi background and force-stop policies remain in effect.
