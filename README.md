# FF VOICE LOCAL

এটি **১০০% অফলাইন**, পরিষ্কার এবং নিজস্ব নিয়ন্ত্রণে থাকা একটি Android ফ্লোটিং ভয়েস সাউন্ডবোর্ড অ্যাপ।

## কী কী রাখা হয়েছে
- **ফ্লোটিং ওভারলে বাবল ও প্যানেল** (`SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`) — যেকোনো গেম বা অ্যাপের ওপর থেকে ভয়েস চালানো যায়।
- **Root ও Shizuku পারমিশন ও ইনজেকশন** (`moe.shizuku.manager.permission.API_V23` + অফিসিয়াল Shizuku `UserService` + `su` সাপোর্ট) — পরীক্ষামূলক `AudioPolicy` লুপব্যাক মাইক ইনজেকশন।
- **Non-Root স্পিকার মোড** — রুট বা Shizuku না থাকলেও `AudioTrack` দিয়ে সাউন্ড গেইনসহ (`25%`–`250%`) প্লেব্যাক।
- **কাস্টম অডিও ম্যানেজমেন্ট** — ফোনের যেকোনো অডিও বা ভিডিও ফাইল (`MediaExtractor` + `MediaCodec`) ইমপোর্ট করে `16-bit PCM`-এ সেভ, রিনেম, ক্যাটাগরি, সার্চ ও ডিলিট।
- **ব্যাকআপ ইমপোর্ট / এক্সপোর্ট (`.zip`)** — `manifest.json` + `.pcm` ফরম্যাটে সব ভয়েস ক্লিপ শেয়ার ও রিস্টোর করা যায়।
- **বাংলা UI** — ডার্ক গেমিং থিম।

## কী কী বাদ দেওয়া হয়েছে
- Cartesia AI / TTS ইন্টিগ্রেশন
- লগইন ও অ্যাক্সেস-কি গেট
- থার্ড-পার্টি সার্ভার ও `INTERNET` পারমিশন
- Firebase / পুশ নোটিফিকেশন / ট্র্যাকিং
- অটো-আপডেট (`REQUEST_INSTALL_PACKAGES`)

## ভবিষ্যতে অ্যাডমিন প্যানেল যুক্ত করার প্রস্তুতি
অ্যাপের ডেটা লেয়ার আলাদা করে সাজানো হয়েছে:
- [`VoiceRepository.kt`](app/src/main/java/com/ffvoice/local/data/VoiceRepository.kt) ইন্টারফেস
- [`VoiceClip.kt`](app/src/main/java/com/ffvoice/local/model/VoiceClip.kt) ডেটা মডেল ও JSON ফরম্যাট
- [`VoiceStore.kt`](app/src/main/java/com/ffvoice/local/data/VoiceStore.kt) লোকাল ইমপ্লিমেন্টেশন

পরবর্তীতে সহজেই আলাদা অ্যাডমিন প্যানেল (REST API / Supabase / Cloudflare Workers) ও রিমোট ভয়েস প্যাক সিঙ্ক যুক্ত করা যাবে—মূল `MainActivity` বা `OverlayService` নতুন করে লিখতে হবে না।

## কীভাবে APK বিল্ড করবেন

### পদ্ধতি ১: GitHub Actions (সবচেয়ে সহজ)
1. এই ফোল্ডারটি GitHub-এ একটি নতুন রিপোজিটরিতে পুশ করুন।
2. রিপোজিটরির **Actions** ট্যাবে যান।
3. **Build Android APK** সম্পন্ন হলে **Artifacts** থেকে `FF-VOICE-LOCAL-debug-apk` ডাউনলোড করে ফোনে ইনস্টল করুন।

### পদ্ধতি ২: Android Studio
1. এই ফোল্ডারটি Android Studio দিয়ে Open করুন।
2. Gradle sync শেষে `Build → Build Bundle(s) / APK(s) → Build APK(s)` চাপুন।

## প্রজেক্ট কাঠামো
```
ff-voice-clean/
├── .github/workflows/build.yml
├── app/
│   ├── build.gradle.kts
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── aidl/com/ffvoice/local/IShellService.aidl
│       ├── java/com/ffvoice/local/
│       │   ├── MainActivity.kt
│       │   ├── OverlayService.kt
│       │   ├── audio/AudioPlayer.kt
│       │   ├── data/VoiceRepository.kt
│       │   ├── data/VoiceStore.kt
│       │   ├── inject/Injector.kt
│       │   ├── inject/InjectorManager.kt
│       │   ├── inject/ShellUserService.kt
│       │   ├── model/VoiceClip.kt
│       │   └── ui/UiHelpers.kt
│       └── res/
└── settings.gradle.kts
```
