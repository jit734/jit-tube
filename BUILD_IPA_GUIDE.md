# JIT TUBE — iPhone `.ipa` Build & Sideload Guide

> **Important:** Apple's iOS compiler (`Xcode`) only runs on **macOS**, so a real `.ipa` binary **cannot** be compiled directly on Windows. This folder includes a **complete native SwiftUI iOS project** (`ios/`) and a **free GitHub Actions cloud Mac workflow** (`.github/workflows/build-ios-ipa.yml`) that builds your real unsigned **`JIT-TUBE.ipa`** automatically!

## Step 1: Build `JIT-TUBE.ipa` (Free, No Mac Required)
1. Create a free repository on [github.com](https://github.com/new) (e.g. `jit-tube`).
2. Upload the `ios/` folder and `.github/workflows/build-ios-ipa.yml` (keep the exact path).
3. Go to your repo → **Actions** tab → **Build JIT TUBE iOS IPA** → **Run workflow**.
4. Once it turns green (~3–5 min), download **`JIT-TUBE-IPA`** and unzip to get **`JIT-TUBE.ipa`**.

## Step 2: Install `JIT-TUBE.ipa` on Your iPhone
Because it is an unsigned `.ipa`, install it using one of these standard sideloaders:
- **Sideloadly** (Windows / Mac — easiest with free Apple ID, refresh every 7 days)
- **AltStore** (Windows / Mac — auto-refreshes over Wi-Fi)
- **TrollStore** (on supported iOS versions — permanent install, no expiry)

## Instant Alternative (Zero Sideload / Never Expires!)
If you don't want to refresh a sideloaded `.ipa` every 7 days, just run `start.bat` on PC, open the Phone URL in **iPhone Safari**, and tap **Share → Add to Home Screen**.

## iOS App Features (`ios/`)
- **100% Standalone SwiftUI App** — uses YouTube InnerTube (`IOS 20.11.6` client verified live!) directly via `URLSession`. No PC server needed.
- **High-Quality Full Playback (`144p → 4K`):** Synced dual `AVPlayer` (`videoPlayer` muted + `audioPlayer` master clock) with H.264 preference for smooth iPhone hardware decoding.
- **Optional Audio-Only Mode:** Instant toggle right on the Watch screen saves mobile data & battery.
- **True Background Audio:** `UIBackgroundModes: audio` + `AVAudioSession(.playback)` + `MPNowPlayingInfoCenter` / `MPRemoteCommandCenter` lock-screen & Dynamic Island controls.
- **Clean Ad-Free Dark UI:** Categories (`All`, `Music`, `Bengali`, `Arijit Singh`, `Hindi Hits`, `Lo-Fi`, `DJ Remix`, `Gaming`, `Podcasts`, `Tech`, `Comedy`, `Sports`), Search, Liked, History, Share, Speed (`0.75x–2x`), and persistent Mini Player.
