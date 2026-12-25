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


J.A.R.V.I.S 2.29.0 — UI और hands-free updates:
- Home, Tools, Assistant, Memory, Apps Notification, Settings — 6 आसान bottom tabs.
- Alarm Center में केवल चुना हुआ System / Voice / Audio form दिखेगा.
- Tasks & Timers में Timer, Task और Countdown modes हैं.
- AI Connection का backend URL APK में hard-coded या prefilled नहीं है; खुद HTTPS URL दर्ज करें.
- Hands-free contact call एक बार permissions और direct-call toggle देने पर unique contact match के लिए दोबारा confirmation नहीं माँगता.
- WhatsApp Emergency Code अब केवल pre-filled draft खोलता है। Recipient और message जाँचकर Send आप खुद दबाएँगे; JARVIS auto-send नहीं करता। इसके लिए Accessibility जरूरी नहीं है।
- Accessibility-based screen click/scroll/type और दूसरे apps के spoken notifications इस direct-download build में शामिल नहीं हैं। One-shot Screen Understanding Android के हर बार दिए गए screen-capture consent से चलता है.
J.A.R.V.I.S 2.30.1 — Direct Gemini API और key security:
- Settings > AI Connection में अब सीधे Google Gemini API Key डालें.
- GOOGLE AI STUDIO खोलें दबाएँ; Get API key / Create API key से key बनाएँ और Copy करें.
- वापस JARVIS में paste करके SAVE & VERIFY GEMINI API KEY दबाएँ. JARVIS supported Gemini model जाँचकर चुन लेगा.
- Main voice AI सीधे Gemini API इस्तेमाल करेगा; सामान्य voice chat के लिए Render URL/token जरूरी नहीं.
- API key Android Keystore AES-GCM से encrypt होकर private app storage में रहती है. Key APK, GitHub, BuildConfig, logs या Android backup में नहीं रखी जाती और URL में नहीं भेजी जाती; केवल secure HTTPS header में जाती है.
- API key screen पर screenshot और screen recording रोकी जाती है. Save होते ही input field खाली हो जाती है; clipboard में वही key बची हो तो उसे भी clear किया जाता है. App में saved key दिखाने या share करने का option नहीं है.
- PDF/Document import, Plugins/OAuth और cloud sync जैसी backend features के लिए नीचे Optional Backend Connection अलग से सेट कर सकते हैं. Screen Understanding direct Gemini Key से चलेगा.
- कोई भी on-device secret 100% hack-proof नहीं होता, खासकर rooted/tampered device पर. Google Cloud में Generative Language API restriction और usage limits लगाएँ; key leak हो तो Google AI Studio से revoke करें.

J.A.R.V.I.S 2.31.0 — Alarm crash और native background fixes:
- असली कारण: Android 14+ में background alarm receiver से नया microphone foreground service शुरू नहीं किया जा सकता. Exact alarm permission microphone की while-in-use restriction नहीं हटाती. अब alarm receiver background से नया JarvisService start नहीं करता. Alarm playback अलग चलेगा; पहले से foreground Voice Core हो तभी उसे alarm context भेजा जाएगा.
- Voice Core बंद होने पर alarm notification में VOICE REPLY दबाएँ. JARVIS visible screen पर खुलेगा, फिर Android microphone permission/foreground service के जरिए voice reply शुरू करेगा.
- Process restart के बाद पुराना PREF_RUNNING flag भरोसेमंद नहीं माना जाएगा. अब process-local service status इस्तेमाल होता है और Android mic start रोक दे तो app crash नहीं होगा.
- Saved TTS engine uninstall/disable या fail होने पर Android default TTS engine try होगा; वह भी न चले तो Android का default alarm ringtone fallback बजेगा.
- Missing/corrupt attached audio पर भी voice/ringtone fallback है.
- Saved alarms schedule से पहले disk पर commit होते हैं. Exact permission हो तो Android AlarmClockInfo exact alarm; permission न हो तो best-effort inexact alarm लगाया जाता है, जिसमें Android delay कर सकता है. Daily alarm अगली तारीख, reboot, time change और permission restore पर re-schedule होगा.
- Task Timer में TTS या foreground startup failure पर fallback notification आता है.
- Xiaomi setup: Settings > Apps > Permissions > Background autostart में JARVIS ON करें; Settings > Apps > Manage apps > JARVIS > Battery saver > No restrictions चुनें; Alarms & reminders permission Allow करें; Recent apps में JARVIS lock रखें और Force stop न करें.
- Android/Xiaomi force-stop और background restrictions को कोई app bypass नहीं कर सकता. Alarm अपने आप बज सकता है; Voice Core बंद हो तो voice interaction के लिए VOICE REPLY notification tap करना जरूरी है.


J.A.R.V.I.S 2.35.6 — सुरक्षित Direct Download Build:
- Voice Core शुरू करते समय केवल Microphone और Android notifications की permission माँगी जाती है। Camera/Torch की permission अलग से तभी माँगी जाती है जब flashlight feature enable करना हो।
- Accessibility service केवल window-state changes सुनती है। Screen read, temporary screenshot और screen actions केवल user के स्पष्ट tap या voice command पर चलते हैं।
- WhatsApp Emergency Code recipient और location के साथ message draft खोलता है। Send button आप खुद दबाएँगे; JARVIS auto-send नहीं करता। इस draft flow के लिए Accessibility जरूरी नहीं है।
- APK non-debuggable Release build है और पुराने 2.35.5 app का data बचाने के लिए मौजूदा signing certificate रखा गया है। यह अभी dedicated production release key नहीं है।
- GitHub से direct APK install होने पर Google Play Protect जाँच या block कर सकता है, खासकर optional sensitive permissions के कारण। Play Protect बंद न करें; exact warning देखकर Google से review/appeal करें।
- Privacy Policy: https://wowkeetharsh-ux.github.io/Native-JARVIS/privacy-policy.html


J.A.R.V.I.S 2.35.7 — Safe Direct Download Edition:
- APK के Android Manifest और code से Accessibility Service और Notification Listener Service दोनों हटाए गए हैं। यह version इन दोनों sensitive system accesses को माँगता नहीं है।
- Screen Control के click/scroll/type और दूसरे apps के notifications पढ़ना इस edition में उपलब्ध नहीं है। Per-app notification audio भी उपलब्ध नहीं है।
- One-shot Screen Understanding उपलब्ध है: Tools में CAPTURE & UNDERSTAND दबाएँ, Android का screen-capture consent दें; frame file के रूप में save नहीं होगा और configured Gemini/backend analysis को भेजा जाएगा।
- Voice Core, offline wake word, alarms, timers, voice recording, music library, memory, expenses, Google login, AI chat, emergency WhatsApp draft और JARVIS की अपनी alarm/timer notifications काम करते रहेंगे।
- Version 2.35.7 non-debuggable Release APK है और पुराने app का data बचाने के लिए मौजूदा signing certificate ही रखा गया है। यह dedicated production release key नहीं है।
- Play Protect बंद न करें। दो sensitive services हटाने से Google की documented sideload auto-block conditions address होती हैं, लेकिन अंतिम safety status Google ही तय करेगा।
- Version 2.35.6 को safe direct-download version न मानें; उसमें दोनों services घोषित थीं। 2.35.7 इस्तेमाल करें।
- Privacy Policy: https://wowkeetharsh-ux.github.io/Native-JARVIS/privacy-policy.html
