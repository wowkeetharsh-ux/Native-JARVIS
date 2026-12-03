# Native J.A.R.V.I.S — Android Voice Assistant

**J.A.R.V.I.S 2.4.2** is a native Android Hindi/English voice assistant with local wake-word detection, offline device commands, speech output, local maths, and optional Gemini AI conversation.

## Downloads

The latest APK and source bundle are published in the GitHub Releases section:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

## Gemini backend setup

The Android app pre-fills the Render backend URL. Copy the current private `JARVIS_CLIENT_TOKEN` from Render Environment into the app's **BACKEND ACCESS TOKEN** field and save. Use **TEST AI CONNECTION** to verify URL, token, and Gemini service connectivity. Never put the Google `GEMINI_API_KEY` in the app or GitHub.

Setup details: [README_AI_BACKEND.md](README_AI_BACKEND.md)

## Build

GitHub Actions downloads the PocketSphinx runtime and acoustic-model assets, runs unit tests, builds the APK, and publishes a direct APK release asset and source ZIP. See [.github/workflows/build-apk.yml](.github/workflows/build-apk.yml).

## Important limits

Normal conversations use Gemini's structured-output response. Current/latest/news/weather/price-style requests use a separate Google Search grounding request because Gemini 2.5 does not combine Search grounding and structured JSON output in one request. Search quotas, API limits, and provider availability may change. Microphone background behaviour remains subject to Android/Xiaomi permissions and battery-management rules. Real-device testing is required.
