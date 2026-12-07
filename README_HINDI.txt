J.A.R.V.I.S 2.13.0 — Reactive Energy Core + App Store

नई Energy Core सुविधा:
- Home screen पर screenshots जैसा amber गोल core, चमकता nucleus, घूमते orbit rings और बाहर orbit करते sparks दिखेंगे.
- Voice Core सुनते समय microphone की RMS आवाज़ से core की pulse/shake बदलेगी.
- JARVIS TTS बोलते समय synthesized PCM audio level से core react करेगा.
- Listening, Speaking, Processing और Standby के अलग-अलग rotation/animation modes होंगे.
- यह static image नहीं; Android Canvas से native animation है.

पुरानी App Store सुविधा:
- Settings में अब पूरी app list नहीं दिखाई जाएगी. वहाँ सिर्फ APP STORE का एक option होगा.
- APP STORE पर tap करने से अलग screen खुलेगी. यहाँ installed apps की list मिलेगी.
- हर app के सामने ATTACH AUDIO, CHANGE AUDIO, TEST और REMOVE विकल्प होंगे.
- ElevenLabs से बनाया MP3/WAV/M4A audio चुनकर उसी app के notification के लिए attach करें.
- हर app में अलग checkbox: “Custom audio के बाद JARVIS की TTS voice भी बोले”.
- यह checkbox default ON है ताकि पुराना behavior बना रहे.
- इसे OFF करने पर उस app का custom audio बजेगा, लेकिन audio पूरा होने के बाद JARVIS sender/app का नाम आवाज़ में नहीं पढ़ेगा.
- किसी app में custom audio attach नहीं है तो normal JARVIS notification speech चलेगी.
- App-wise TTS setting अलग-अलग save रहती है और restart के बाद भी बनी रहती है.

पुराना Smart Notification:
- Listener connect होते समय existing active notifications baseline में save होते हैं; उन्हें नया notification मानकर नहीं पढ़ता.
- पुराने MessagingStyle history items और group-summary preview skip होते हैं.
- Duplicate notification event एक बार ही announce होता है; event hash private app preferences में save होता है.
- 24 घंटे से पुराने events skip होते हैं.
- Default mode sender + app का नाम बोलता है; message text पढ़ने के लिए अलग opt-in setting है.

Setup:
1. GitHub Release से JARVIS-2.13.0.apk install करें.
2. Settings खोलें और APP STORE पर tap करें.
3. App चुनें, ATTACH AUDIO दबाकर ElevenLabs audio चुनें.
4. TEST से audio जाँचें.
5. “Custom audio के बाद JARVIS की TTS voice भी बोले” को ON/OFF करें.

Downloads:
https://github.com/wowkeetharsh-ux/Native-JARVIS/releases
Backend: https://jarvis-ai-backend-us.onrender.com
AI setup: README_AI_BACKEND.md

Android Notification Access और special permissions user को system settings से Allow करनी होंगी. Android/Xiaomi की background और force-stop restrictions लागू रहती हैं.
