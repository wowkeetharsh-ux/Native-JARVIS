J.A.R.V.I.S 2.4 — Gemini Backend Release

- Native Android Hindi/English voice assistant.
- Backend URL app में पहले से भरा हुआ है: https://jarvis-ai-backend-cowa.onrender.com
- Gemini model: gemini-2.5-flash.
- Render Environment से JARVIS_CLIENT_TOKEN कॉपी करके App के BACKEND ACCESS TOKEN में paste करें और SAVE AI SETTINGS दबाएँ.
- GEMINI_API_KEY केवल Render Environment में रखें; इसे APK, GitHub या App में paste न करें.
- JARVIS_CLIENT_TOKEN चैट या सार्वजनिक जगह पर साझा हो जाए तो Render में इसे बदलें और App में नया token डालें.
- Gemini backend में अभी live web search उपलब्ध नहीं है; आज की खबर/मौजूदा जानकारी पर जवाब को live verified न मानें.
- स्थानीय wake word, maths और device actions फोन पर ही process होते हैं; calls और WhatsApp messages की पुष्टि यूज़र करता है.

Setup guide: README_AI_BACKEND.md
Latest downloads: https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

----------------------------------------

J.A.R.V.I.S Native Android Voice Assistant
Version 1.8 — bilingual Hindi/English voice recognition, speech output, math and online research

Version 1.8 changes:
- Uses Hindi + Indian English speech recognition. Android 14+ language switching is enabled for hi-IN and en-IN when the speech provider has compatible models. Older versions retry with English if Hindi produces an empty or unrelated transcript.
- Selects Hindi or English Text-to-Speech voice according to the language of the reply when the matching voice data is installed.
- Adds local arithmetic for spoken addition, subtraction, multiplication and division.
- Searches Wikipedia article summaries for general questions and speaks a short sourced summary; if no summary is found, opens Google search results.
- Uses notification-tap handoff for apps/settings when Android blocks launching an Activity from the background.

Version 1.6 changes:
- Replaces the plain screen with a dark cyan sci-fi voice console, active/standby core display, quick actions, and custom launcher icon.
- Adds quick actions for voice-core start/stop, YouTube, WhatsApp, torch, alarm and airplane settings.
- Adds voice commands for torch on/off (only if the tablet has an LED flash), dialer/number dialing, Camera, Chrome, timer, media volume, Wi-Fi, Bluetooth and airplane settings.
- Fixes timer vs current-time phrase matching and makes torch-off independent from stopping JARVIS.
- Uses a new package ID for a clean side-by-side install.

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

Voice output troubleshooting:
- Tap TEST SPEAKER first. Check the app detail line for TTS INIT, language, Media volume and utterance status.
- During voice command use, check the status sequence: wake word detected → बोलिए… → command received → JARVIS speaking → wake-word model reloaded.\n- Tap TEST SPEAKER and read the detail line. It shows whether TTS initialized, which language is active, and Media volume.\n- Set tablet Media volume above zero.\n- In Android Settings > Text-to-speech output, select a working engine and install Hindi or English voice data.\n- During a response, the app status should move to “JARVIS बोल रहा है” and then “JARVIS ने जवाब बोल दिया”.\n\nAdditional commands (version 1.6):
- “टॉर्च चालू करो” / “टॉर्च बंद करो” — requires a camera LED flash; some tablets have no flash.
- “फोन खोलो” — opens the dialer.\n- “कॉल 9876543210” — opens the dialer with that number; the user must press Call.
- “10 मिनट का timer” — opens Clock with a timer request.
- “आवाज़ बढ़ाओ” / “आवाज़ कम करो” — adjusts media volume.
- “Airplane mode चालू करो” — opens Android airplane-mode settings; the user must toggle the switch.
- “Wi-Fi settings खोलो” / “Bluetooth settings खोलो” — opens system settings; Android keeps final control of these radios.

Additional commands (version 1.8):
- “Open YouTube” / “YouTube खोलो”
- “Turn flashlight off” / “टॉर्च बंद करो”
- “2016 times 2015” / “2016 गुने 2015 बराबर” — calculates locally.
- “भारत का प्रधानमंत्री कौन है?” — searches a Wikipedia summary online and speaks the answer; if no summary is found, opens Google results.

Additional commands (version 1.3):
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

Important capability limits:
- This release is a local command-driven assistant, not a ChatGPT/LLM chat client. Conversational AI requires a separately configured AI provider/backend and network access.
- Ordinary apps cannot silently turn Airplane mode on/off; the settings screen is opened for the user to toggle. Android 13+ also blocks normal apps from directly toggling Bluetooth.
- Calls open the dialer with a number prefilled; the user confirms the call. WhatsApp messages open a prefilled chat; the user confirms Send.
- Microphone foreground service can continue after the screen is locked if started while the app is visible and permissions are granted. Force-stop, reboot, OEM battery policy, or Android restrictions can stop it. Always-on lock-screen microphone access is not guaranteed on every firmware.
- This build needs real-device testing on the Xiaomi Pad 6. GitHub compile success does not prove microphone, TTS, camera flash, or lock-screen behaviour on that device.
