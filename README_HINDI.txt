J.A.R.V.I.S 2.10.0 — App-wise Notification Audio

नई सुविधा:
- Settings > App-wise Notification Audio खोलें.
- Installed launcher apps की सूची दिखाई देगी.
- हर app के सामने ATTACH AUDIO दबाएँ और ElevenLabs से बनाया MP3/WAV/M4A file चुनें.
- TEST से selected audio सुनें.
- REMOVE से उस app की audio setting हटाएँ.
- उस app का नया notification आने पर पहले selected custom audio बजेगा, फिर JARVIS sender और app का नाम बोलेगा.
- जिस app के लिए custom audio नहीं चुना है, वहाँ पुराना spoken notification behavior रहेगा.
- चुनी हुई audio का access Android document URI permission से save रहता है; app दोबारा खोलने पर भी mapping बनी रहती है.

पुराना Smart Notification system:
- Listener चालू होते समय पहले से मौजूद notifications पुराने मानकर नहीं पढ़े जाते.
- MessagingStyle में पुराने history items और group-summary previews skip होते हैं.
- Hashed event fingerprint private app preferences में save होता है; duplicate callbacks/restarts पर वही event दोबारा नहीं बोला जाता.
- 24 घंटे से पुराने notification events skip होते हैं.
- Default में सिर्फ sender + app का नाम बोला जाता है; full message पढ़ना अलग opt-in mode है.

Setup:
1. GitHub Release से JARVIS-2.10.0.apk install करें.
2. Settings > Spoken Notifications में notifications ON रखें.
3. Settings > App-wise Notification Audio में हर app की audio attach करें.
4. Notification Access ON रहना चाहिए.

Backend: https://jarvis-ai-backend-us.onrender.com
AI setup: README_AI_BACKEND.md
Downloads: https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

Android permissions:
Notification Access system setting में user द्वारा allow करना जरूरी है. Android/Xiaomi background और force-stop restrictions लागू रहती हैं. Selected custom audio files device पर रहती हैं; कोई provider API key उनमें store नहीं होती.
