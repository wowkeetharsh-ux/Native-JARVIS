J.A.R.V.I.S 2.8.0 — Permission Center & Device Controls

मुख्य सुविधाएँ:
- Hindi + English voice assistant, local wake-word detection और foreground microphone service.
- Permission & Background Setup Center: 18 permissions/system capabilities का status.
- One-Tap Core Permissions: Microphone, Torch और Android notifications के runtime prompts.
- Notification Access, Battery optimisation, Exact Alarm और Xiaomi Autostart के लिए direct setup buttons.
- Home screen पर 14 quick Android settings shortcuts.
- 9 नए voice commands: Battery, Sound, Location, Notifications, Privacy, Security, Storage, Language/Input और Apps settings.
- WhatsApp, YouTube और supported apps के notification title/body को पढ़ने का optional विकल्प. यह default OFF है.
- Alarms, timers, local math, app launching, flashlight, contact calling (optional) और Gemini AI.

Installation:
1. GitHub Release से JARVIS-2.8.0.apk install करें.
2. Settings > Permission & Background Setup Center खोलें.
3. ONE-TAP CORE PERMISSIONS दबाकर जरूरी runtime permissions Allow करें.
4. Notification Access खोलकर Android settings में JARVIS को Allow करें.
5. Battery/background और Exact Alarm buttons का उपयोग करें. Xiaomi Autostart विकल्प मिले तो enable करें.
6. Spoken Notifications चालू करें. Message text पढ़ने वाला विकल्प अलग से उपलब्ध है और default OFF है.

महत्वपूर्ण Android सीमाएँ:
- Notification Access, Battery exemption, Exact Alarm और Xiaomi Autostart जैसी special settings ऐप खुद चालू नहीं कर सकता; Android पर आपकी मंजूरी जरूरी है.
- Force-stop, battery restrictions, OS policies या microphone foreground service rules के कारण 24/7 background listening की guarantee नहीं है.
- GEMINI_API_KEY को Render environment में ही रखें. APK, GitHub या chat में provider key न डालें.

Backend:
https://jarvis-ai-backend-us.onrender.com
Health:
https://jarvis-ai-backend-us.onrender.com/health
AI setup:
README_AI_BACKEND.md

Downloads:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases
