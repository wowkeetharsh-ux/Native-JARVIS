J.A.R.V.I.S 2.4.1 — Gemini Backend Release

- Native Android Hindi/English voice assistant.
- Backend URL app में पहले से भरा हुआ है: https://jarvis-ai-backend-cowa.onrender.com
- Gemini model: gemini-2.5-flash.
- Render Environment से वर्तमान JARVIS_CLIENT_TOKEN कॉपी करके App के BACKEND ACCESS TOKEN में paste करें और SAVE AI SETTINGS दबाएँ.
- GEMINI_API_KEY केवल Render Environment में रखें; इसे APK, GitHub या App में paste न करें.
- JARVIS_CLIENT_TOKEN चैट या सार्वजनिक जगह पर साझा हो जाए तो Render में इसे बदलें और App में नया token डालें.
- साधारण बातचीत structured JSON जवाब से चलती है; current/latest/news/weather/price जैसे सवालों पर अलग Google Search grounding path उपयोग होता है.
- स्थानीय wake word, maths और device actions फोन पर ही process होते हैं; calls और WhatsApp messages की पुष्टि यूज़र करता है.

Setup guide: README_AI_BACKEND.md
Latest downloads: https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

----------------------------------------

J.A.R.V.I.S Native Android Voice Assistant
Version 2.4.1 — Gemini API, conditional Google Search grounding, Hindi/English voice commands

See README_AI_BACKEND.md for current backend setup and device limitations.
