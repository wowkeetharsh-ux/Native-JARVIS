# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.4** is a native Android Hindi/English voice assistant with local wake-word detection, offline device commands, speech output, local maths, and optional Gemini AI conversation.

## Downloads

The latest APK and source bundle are published in the GitHub Releases section:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

## Gemini backend setup

The Android app pre-fills the Render backend URL. Copy the private `JARVIS_CLIENT_TOKEN` from the Render Environment page into the app's **BACKEND ACCESS TOKEN** field and save. Never put the Google `GEMINI_API_KEY` in the app or GitHub.

Setup details: [README_AI_BACKEND.md](README_AI_BACKEND.md)

## Build

GitHub Actions downloads the PocketSphinx runtime and acoustic-model assets, runs unit tests, and builds the APK. See [.github/workflows/build-apk.yml](.github/workflows/build-apk.yml).

## Important limits

Live web search is not enabled in this Gemini backend build. Microphone background behaviour remains subject to Android/Xiaomi permissions and battery-management rules. Real-device testing is required.
