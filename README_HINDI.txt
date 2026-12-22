J.A.R.V.I.S 2.14.0 — Full-screen Cinematic Energy Core + App Store

नई Energy Core सुविधा:
- Home screen पर energy core छोटा icon नहीं, बल्कि लगभग पूरी चौड़ाई और अधिक ऊँचाई में दिखाई देगा.
- Golden gyroscope rings, fine plasma rays, ज्यादा sparks और चमकता volumetric nucleus रहेंगे.
- तेज spinning और bouncing हटाए गए हैं; microphone या JARVIS TTS की आवाज़ पर केवल बहुत हल्का glow बदलेगा.
- Listening, Speaking और Processing के status अलग रहेंगे.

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
Backend URL: Settings > AI Connection में खुद दर्ज करें; APK में कोई URL prefilled नहीं है.
AI setup: README_AI_BACKEND.md

Android Notification Access और special permissions user को system settings से Allow करनी होंगी. Android/Xiaomi की background और force-stop restrictions लागू रहती हैं.


J.A.R.V.I.S 2.18.0 — सात optional modules:
1. Long-term Memory: local SQLite, edit/delete, sensitive data confirmation, voice commands और reminders.
2. Personality: Default, Formal, Funny, Sarcastic; serious topics पर हमेशा respectful tone.
3. Expenses: Hindi/English voice amount parser, undo, monthly budgets और CSV.
4. Screen Understanding: हर बार Android screen-capture permission और Android 14 foreground capture service; screenshot disk पर save नहीं.
5. Document Q&A: TXT/PDF/notes, local index और Gemini grounded answer.
6. Plugins/Sync: Spotify, Drive, Notion OAuth, encrypted tokens, Watch Later और cloud sync.
7. Focus Mode: Usage Access, daily limits, snooze और hourly nudge cap.
OAuth/Sync चालू करने के लिए backend/.env.example और backend/SUPABASE_SCHEMA.sql follow करें. Secrets APK में न डालें.


J.A.R.V.I.S 2.28.0 — UI और hands-free updates:
- Home, Tools, Assistant, Memory, Apps Notification, Settings — 6 आसान bottom tabs.
- Alarm Center में केवल चुना हुआ System / Voice / Audio form दिखेगा.
- Tasks & Timers में Timer, Task और Countdown modes हैं.
- AI Connection का backend URL APK में hard-coded या prefilled नहीं है; खुद HTTPS URL दर्ज करें.
- Hands-free contact call एक बार permissions और direct-call toggle देने पर unique contact match के लिए दोबारा confirmation नहीं माँगता.
- WhatsApp direct send अलग opt-in है; JARVIS Screen Control Accessibility, unlocked phone और स्पष्ट message-send voice command चाहिए. OTP/PIN/password/CVV auto-send नहीं होंगे.
- Screen read और safe click/scroll/type काम कर सकते हैं; payment/send/submit/delete/permission जैसे sensitive actions पर confirmation बनी रहेगी.
