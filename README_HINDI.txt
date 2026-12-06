J.A.R.V.I.S 2.9.0 — Smart Notifications (Once Only)

Notification behavior:
- Notification Access चालू होते ही JARVIS पहले से shade में मौजूद active notifications को baseline में save करता है; उन्हें बोलकर नहीं पढ़ता.
- MessagingStyle notification में केवल सबसे नया message लिया जाता है; historic messages/history items को announce नहीं किया जाता.
- Group-summary notifications skip होते हैं ताकि accumulated unread previews दोबारा न पढ़े जाएँ.
- हर notification event का SHA-256 fingerprint app के private preferences में save होता है. Duplicate callback या app/service restart पर वही event दोबारा नहीं बोला जाता.
- 24 घंटे से पुराने message/notification events skip किए जाते हैं.
- Default mode: सिर्फ sender का नाम + app बोलेगा. उदाहरण: “बॉस, विकास कुमार के नाम से WhatsApp पर नया मैसेज आया है।”
- दूसरा mode: “भेजने वाले का नाम + पूरा Message पढ़ो”. इसे चुनने पर ही notification text आवाज़ में पढ़ा जाएगा.
- Settings > Spoken Notifications में दोनों modes बदले जा सकते हैं.

2.9.0 में पहले से उपलब्ध:
- Permission & Background Setup Center (18 permissions/capabilities).
- Xiaomi Autostart, battery optimisation, Notification Access और Exact Alarm के setup buttons.
- 14 quick Android settings shortcuts.
- 9 voice commands से Battery, Sound, Location, Notifications, Privacy, Security, Storage, Language/Input और Apps settings खोलना.
- Hindi + English voice, local wake-word, Gemini AI, alarms और task timers.

Install:
1. GitHub Release से JARVIS-2.9.0.apk install करें.
2. Settings > Spoken Notifications में notification announcement ON रखें.
3. Default sender-only mode चुना हुआ रहने दें. Message body पढ़वाना हो तभी दूसरा mode चुनें.
4. अगर पहले से unread notifications हैं, listener उन्हें पुराने active notifications के रूप में baseline करेगा और नहीं पढ़ेगा.

महत्वपूर्ण:
- Android Notification Access की अनुमति user को system settings में देनी पड़ती है.
- 24 घंटे से पुराने notification events जानबूझकर skip होते हैं.
- Android/Xiaomi की background, battery और force-stop policies के कारण 24/7 listening की guarantee नहीं है.
- GEMINI_API_KEY सिर्फ Render environment में रखें; APK, GitHub या chat में साझा न करें.

Backend: https://jarvis-ai-backend-us.onrender.com
AI setup: README_AI_BACKEND.md
Downloads: https://github.com/wowkeetharsh-ux/Native-JARVIS/releases
