# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.8.0** is a native Android Hindi/English voice assistant with local wake-word detection, foreground microphone service, offline commands, voice output, local maths, Gemini AI conversation, alarms, timers, and spoken notifications.

## 2.8.0 additions

- Permission & Background Setup Center with status for 18 permissions/capabilities.
- One-tap request for core runtime permissions and direct links to Notification Access, battery-optimisation, exact-alarm, app-notification, and Xiaomi Autostart settings.
- Fourteen quick Android settings shortcuts from the home screen.
- Nine extra voice-routed settings commands: battery, sound, location, notifications, privacy, security, storage, language/input, and installed apps.
- Optional notification title/body readout for WhatsApp, YouTube, and supported apps. It is off by default and must be explicitly enabled.

## Downloads

The latest APK and complete install ZIP are published in GitHub Releases:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

## Gemini backend

The backend is `https://jarvis-ai-backend-us.onrender.com`. Keep `GEMINI_API_KEY` private in the Render environment. Do not put provider API keys in the app, GitHub, or chat. See [README_AI_BACKEND.md](README_AI_BACKEND.md).

## Build and setup

GitHub Actions validates backend JavaScript, runs Android unit tests, builds the APK, and publishes the installable APK and complete ZIP. After installing, open Settings > Permission & Background Setup Center. Grant the core permissions, then enable Notification Access, battery/background allowance, exact alarms, and Xiaomi Autostart as needed.

## Android limits and privacy

Android does not let an app silently grant its own special permissions. Notification Access, battery exemption, exact-alarm access, and Xiaomi Autostart require user approval in system settings. Android 14 and Xiaomi battery-management policies can still stop microphone services; always-on background listening is not guaranteed after force-stop or by the OS. Notification body readout is off by default and is only used when the user explicitly enables it.
