# JIT TUBE — Standalone Android APK Build Guide (No PC Needed After Install!)

This folder now contains a **true standalone native Android Kotlin app** inside `android/` (**JIT TUBE**, package `com.jittube.app`) powered by:
- **NewPipeExtractor (`v0.27.1`)** — works directly on your phone (no PC/server required!)
- **AndroidX Media3 (`ExoPlayer 1.5.1`)** — HD video up to **4K (`MergingMediaSource`)** with crystal-clear audio sync
- **Optional Audio-Only Mode** — instant toggle saves data & battery
- **True Background Playback (`MediaSessionService`)** — keeps playing when screen is locked or you switch apps, with full notification & lock-screen controls
- **Ad-Free Interface** — zero banner/popup ads

Since **Java / Android Studio** is not installed on this PC, a **GitHub Actions cloud workflow** is already set up at `.github/workflows/build-apk.yml` so you can get your installable **`JIT-TUBE.apk`** in ~3 minutes for free!

## How to Get `JIT-TUBE.apk` (3 Easy Steps)
1. Create a free repository on [github.com](https://github.com/new) (e.g. `jit-tube`).
2. Upload the contents of this folder (`android/` and `.github/workflows/build-apk.yml`) to that repo (keep the exact `.github/workflows/build-apk.yml` path!).
3. Open your GitHub repo → click the **Actions** tab → click **Build JIT TUBE Android APK** → click **Run workflow** (or it runs automatically on push).
4. Once it turns green (~3–4 min), download **`JIT-TUBE-APK`**, unzip, and install **`JIT-TUBE.apk`** on your Android phone!

## Optional: Build Locally on PC
If you ever install **Android Studio**, open the `android/` folder → wait for Gradle sync → click **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
