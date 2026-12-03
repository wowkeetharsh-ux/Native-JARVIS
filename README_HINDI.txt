J.A.R.V.I.S 2.4.3 — Oregon Backend Fix

- नया Render service Oregon region में बनाया गया है:
  https://jarvis-ai-backend-us.onrender.com
- नया APK install करने पर पुराना Singapore URL अपने आप बदल जाएगा.
- पुराने Render service से GEMINI_API_KEY कॉपी करके नए service के Environment में add करना आवश्यक है.
- JARVIS_CLIENT_TOKEN पहले जैसा ही रहेगा; app में saved token दोबारा डालने की जरूरत नहीं.
- नए service की health जांचें: https://jarvis-ai-backend-us.onrender.com/health
- aiConfigured true और model gemini-3.5-flash-lite दिखे तो App में TEST AI CONNECTION दबाएँ.
- GEMINI_API_KEY को APK, GitHub या चैट में साझा न करें.

Setup: README_AI_BACKEND.md
Downloads: https://github.com/wowkeetharsh-ux/Native-JARVIS/releases

----------------------------------------

