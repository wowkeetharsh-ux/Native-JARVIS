# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.4.3** is a native Android Hindi/English voice assistant with local wake-word detection, offline device commands, speech output, local maths, and optional Gemini AI conversation.

## Downloads

The latest APK and source bundle are published in GitHub Releases:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

## Gemini backend

The new Oregon Render service is `https://jarvis-ai-backend-us.onrender.com`. Install 2.4.3 to automatically migrate the saved Singapore URL. The existing encrypted JARVIS client token is preserved.

One-time setup: copy the existing `GEMINI_API_KEY` from the old Render service to the new Oregon service's Environment. Do not put the provider key in the app, GitHub, or chat. See [README_AI_BACKEND.md](README_AI_BACKEND.md).

## Build

GitHub Actions runs backend syntax checks and Android unit tests, builds the APK, and publishes a direct APK release asset and source ZIP. See [.github/workflows/build-apk.yml](.github/workflows/build-apk.yml).

## Limits

Gemini Search grounding depends on Google API plan eligibility and quotas. Android/Xiaomi background microphone behaviour remains subject to OS permissions and battery settings.
