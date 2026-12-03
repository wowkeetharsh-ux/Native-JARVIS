J.A.R.V.I.S Native Android Voice Assistant
Version 1.4 — wake-word, Hindi speech recognition, assistant commands and detailed TTS diagnostics

Version 1.2 fixes:
- Declares Android package-visibility queries for Speech Recognition and Text-to-Speech services.
- Adds INTERNET permission so Android speech services can use network recognition when an offline Hindi model is not installed.
- Does not force EXTRA_PREFER_OFFLINE=true; Hindi commands can use an available online recognizer.
- Adds a Hindi TTS initialization queue so the first response is not lost while Android TTS is starting.
- Waits for the spoken “जी सर?” prompt to finish before opening Hindi command recognition (prevents the microphone from competing with TTS).
- Reports actual model, microphone, speech recognition, and TTS states instead of showing “active” before the wake-word engine is ready.
- Adds a Stop action to the persistent foreground-service notification.
- Uses a partial wake lock while the microphone foreground service is active.
- Adds a background/battery setup button and Xiaomi guidance.
- Adds commands to open YouTube and WhatsApp.
- Adds Android Clock alarm handoff for clearly stated 24-hour times.
- Adds WhatsApp click-to-chat with recipient/message preview; the user must press Send.
- Adds CI checks that required model assets exist and are packaged into the final APK.
- Routes TTS speech to the media stream and queues utterances so prompts are not cancelled by later replies.
- Displays explicit TTS initialization, speech start, completion, and error states.
- Reports muted media volume and missing Hindi/English TTS voice data.
- Adds visible speaker-test diagnostics in the app.

Install and test:
1. Uninstall older J.A.R.V.I.S versions first.
2. Install the new APK.
3. Open the app while it is visible. Allow Microphone and Notifications.
4. Tap TEST SPEAKER. Confirm that the tablet speaks.
5. Tap ALLOW BACKGROUND RUNNING and approve the Android battery prompt.
6. On Xiaomi, set J.A.R.V.I.S > Battery saver > No restrictions, enable Autostart if available, and lock the app in Recents if your software offers that option.
7. Return to J.A.R.V.I.S and tap START LISTENING.
8. Wait until the status reads “JARVIS सक्रिय है — Jarvis बोलें”.
9. Say “Jarvis”. Wait for “जी सर?” then say a Hindi command such as “समय बताओ”, “आज की तारीख बताओ”, or “बैटरी कितनी है”.
10. Use the Stop button in the app or the foreground notification to stop listening.

Important Android limitations:
- Wake-word detection (“Jarvis”) runs locally using the bundled English acoustic model.
- Hindi command recognition uses Android Speech Recognition. It may need internet unless an offline Hindi voice model/service is installed and enabled.
- Hindi speech output requires a Hindi voice in the device's Text-to-Speech engine. If unavailable, the app falls back to short English speech prompts; install Hindi voice data in the Android Text-to-Speech settings for Hindi replies.
- Start the microphone foreground service while the app is visible and Microphone permission is granted. Android 14+ restricts starting microphone foreground services from the background. Android may also stop microphone access after force-stop or device restart; open the app and tap START LISTENING again.
- Xiaomi battery/Autostart controls vary by MIUI/HyperOS version. No app can guarantee continuous microphone access if the OS, user, or battery manager force-stops it. The foreground notification must remain while listening.
- The partial wake lock improves screen-off reliability but increases battery usage while listening.

Voice output troubleshooting (version 1.4):\n- Tap TEST SPEAKER and read the detail line. It shows whether TTS initialized, which language is active, and Media volume.\n- Set tablet Media volume above zero.\n- In Android Settings > Text-to-speech output, select a working engine and install Hindi or English voice data.\n- During a response, the app status should move to “JARVIS बोल रहा है” and then “JARVIS ने जवाब बोल दिया”.\n\nAdditional commands (version 1.3):
- “YouTube खोलो”
- “WhatsApp खोलो”
- “07:30 पर अलार्म लगाओ” — opens Android Clock with a prefilled alarm; confirm/save in Clock.
- “इस नंबर पर WhatsApp message भेजो…” — opens a WhatsApp chat with a prefilled message; review and press Send yourself.

Basic voice commands:
- “समय बताओ” / “time”
- “आज की तारीख बताओ” / “date”
- “बैटरी कितनी है” / “battery”
- “नमस्ते”
- “तुम कौन हो”
- “बंद हो जाओ” / “stop listening”

This is a debug/test build. Real-device testing on Xiaomi Pad 6 is still required.
