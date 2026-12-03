J.A.R.V.I.S Native Android Assistant
Version 1.1 — PocketSphinx edition

बदलाव:
- Picovoice और AccessKey पूरी तरह हटाए गए।
- PocketSphinx का on-device English wake-word engine जोड़ा गया।
- Wake word: Jarvis
- Wake-word detection के लिए Gmail, कंपनी ईमेल, API Key, subscription या internet की जरूरत नहीं।
- आवाज़ सुनने के लिए microphone foreground service और persistent notification।

इस्तेमाल:
1. APK install करें और JARVIS खोलें।
2. Microphone और notification permissions दें।
3. START LISTENING दबाएँ।
4. ऐप चालू रहते हुए "Jarvis" बोलें।
5. JARVIS "जी सर?" बोलेगा। फिर अपना आदेश बोलें।

जरूरी सीमाएँ:
- Offline engine केवल wake word "Jarvis" पहचानता है; इसका bundled acoustic model US English है।
- हिंदी आदेश पहचानने के लिए Android SpeechRecognizer इस्तेमाल होता है। Hindi offline voice pack उपलब्ध होने पर offline चल सकता है; अन्यथा इंटरनेट या Google speech service लग सकती है।
- Android/Xiaomi battery management foreground service को रोक सकता है। Settings में JARVIS के लिए battery restriction हटाना मदद कर सकता है, लेकिन 24/7 की गारंटी नहीं है।
- Restart के बाद Android microphone restrictions के कारण ऐप को खोलकर START LISTENING दोबारा दबाना पड़ सकता है।
- यह debug/test build है; Xiaomi Pad 6 पर वास्तविक परीक्षण आवश्यक है।

Third-party notices: THIRD_PARTY_NOTICES.txt
