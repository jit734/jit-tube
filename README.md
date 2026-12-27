# JIT TUBE

A clean, ad-free UI YouTube clone built with Node.js, Express, `youtubei.js`, and a mobile-first responsive web frontend (PWA).

## Features
- **Full YouTube Clone UI**: Dark & Light themes, responsive desktop sidebar + mobile bottom navigation bar, category chips (All, Music, Bengali, Arijit Singh, Hindi Hits, Lo-Fi, DJ Remix, Gaming, Podcasts, Tech, Comedy, Sports), live search autocomplete, voice search, expandable descriptions with clickable timestamps, comments, Up Next & Queue.
- **High-Quality Full Playback**: Streams full songs & videos using a master `<audio>` clock + synced `<video>` element supporting **144p → 360p → 480p → 720p HD → 1080p HD → 1440p 2K → 2160p 4K** (auto-fallback to official `youtube-nocookie.com` embed if a specific video is restricted/live).
- **Audio-Only Mode (Optional)**: Instant one-tap switch between **Video** and **Audio-Only** mode at the exact same timestamp, with a blurred album-art music stage, equalizer animation, and High (AAC ~130 kbps) / Data Saver (~50 kbps) options.
- **Background Playback**: Uses a native `<audio>` element + **Media Session API** for lock-screen & Bluetooth play/pause/next/prev/seek controls. When you minimize the tab or lock your phone, video automatically pauses to save battery/data while audio continues playing.
- **Clean Ad-Free Interface**: Zero banner/popup ads inside the app, plus direct stream playback without pre-roll/mid-roll ads when direct streams are available.
- **Personal Library (Saved Locally)**: Watch History, Liked Videos, Subscriptions, Custom Playlists, Watch Later, Sleep Timer, Playback Speed, Loop modes, and Wake Lock.
- **Phone Connect (QR Code)**: Scan the QR code from the top bar phone icon to open **JIT TUBE** directly on your phone on the same Wi-Fi.

## How to Run (PC)
1. Make sure **Node.js** (v18+) is installed.
2. Double-click **`start.bat`** (or run `npm.cmd start` in PowerShell / `npm start` in CMD).
3. Your browser opens **`http://localhost:3000`**.

## How to Open on Phone
1. Connect your PC and phone to the **same Wi-Fi**.
2. Start **`start.bat`** on your PC.
3. Click the **Phone icon** in JIT TUBE's top bar and scan the **QR code** (or type the `http://192.168.x.x:3000` URL shown in the terminal).
4. In Chrome/Safari on your phone, tap **Menu → Add to Home Screen** for an app-like full-screen experience.

> **Notes:**
> - On Windows PowerShell, `npm.ps1` may be blocked by execution policy — use `npm.cmd start` or simply double-click `start.bat`.
> - For smooth background audio on phone, switch to **Audio Only** mode before locking your screen or switching apps. Some mobile browsers restrict automatic video/audio resume or PWA install prompts over plain `http://` LAN URLs (using the browser tab still plays normally).
> - Videos requiring login, age verification, DRM, or active live streams fall back automatically to the embedded player.

## Project Structure
```
├── package.json
├── start.bat          # One-click Windows launcher
├── server.js          # Express + youtubei.js API & Range-request stream proxy
├── README.md
└── public/
    ├── index.html     # Responsive app shell
    ├── styles.css     # YouTube-grade dark/light mobile + desktop styles
    ├── app.js         # SPA router, dual-element HD video + master audio engine, Media Session
    ├── manifest.json  # PWA manifest
    ├── sw.js          # Service Worker for app shell caching
    └── icons/         # SVG + PNG app icons (192x192 & 512x512)
```
