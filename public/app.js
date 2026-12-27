/* =========================================================================
   JIT TUBE — Frontend SPA + Synced HD Video & Background Master Audio Engine
   ========================================================================= */

const STORE_KEY = 'jit_tube_store_v1';

const DEFAULT_STORE = {
  theme: 'dark',
  defaultMode: 'video',      // 'video' | 'audio'
  defaultQuality: 'auto',    // 'auto' | '1080' | '720' | '480' | '360' | '2160' | '1440'
  autoplay: true,
  autoBgAudio: true,
  wakeLock: false,
  volume: 1,
  playbackRate: 1,
  loopMode: 'off',           // 'off' | 'all' | 'one'
  history: [],
  liked: [],
  subscriptions: [],
  playlists: [
    { id: 'watch-later', name: 'Watch Later', items: [] },
    { id: 'favorites', name: 'My Favorites', items: [] },
  ],
  recentSearches: [],
};

function loadStore() {
  try {
    const raw = localStorage.getItem(STORE_KEY);
    if (!raw) return structuredClone(DEFAULT_STORE);
    const parsed = JSON.parse(raw);
    return {
      ...structuredClone(DEFAULT_STORE),
      ...parsed,
      playlists: Array.isArray(parsed.playlists) && parsed.playlists.length
        ? parsed.playlists
        : structuredClone(DEFAULT_STORE.playlists),
    };
  } catch {
    return structuredClone(DEFAULT_STORE);
  }
}

function saveStore() {
  try {
    localStorage.setItem(STORE_KEY, JSON.stringify(store));
  } catch { /* ignore quota */ }
}

const store = loadStore();

// Global App State
const state = {
  view: 'home',
  categories: ['All', 'Music', 'Bengali', 'Arijit Singh', 'Hindi Hits', 'Lo-Fi', 'DJ Remix', 'Gaming', 'Podcasts', 'Tech', 'Comedy', 'Sports'],
  activeCategory: 'All',
  currentSearch: '',
  currentVideo: null,
  currentAudioTrack: null,
  currentVideoTrack: null,
  selectedQuality: store.defaultQuality,
  audioOnly: store.defaultMode === 'audio',
  embedMode: false,
  queue: [],
  queueIndex: -1,
  related: [],
  isLoadingVideo: false,
  isSeeking: false,
  sleepTimerId: null,
  sleepEndAt: 0,
  sleepEndOfTrack: false,
  wakeLockSentinel: null,
  deferredInstallPrompt: null,
  controlsTimer: null,
  syncTimer: null,
  lastTap: { time: 0, side: '' },
};

// DOM References
const $ = (id) => document.getElementById(id);
const audio = $('masterAudio');
const video = $('videoEl');
const embedFrame = $('embedFrame');
const playerBox = $('playerBox');
const audioStage = $('audioStage');
const playerSpinner = $('playerSpinner');
const progressWrap = $('progressWrap');
const progressFilled = $('progressFilled');
const progressBuffered = $('progressBuffered');
const progressThumb = $('progressThumb');
const progressTooltip = $('progressTooltip');
const timeDisplay = $('timeDisplay');
const qualityPopover = $('qualityPopover');
const toastEl = $('toast');

// SVG Icons
const ICON_PLAY = '<path d="M8 5v14l11-7z"/>';
const ICON_PAUSE = '<path d="M6 19h4V5H6v14zm8-14v14h4V5h-4z"/>';
const ICON_VOL_ON = '<path d="M3 9v6h4l5 5V4L7 9H3zm13.5 3c0-1.77-1.02-3.29-2.5-4.03v8.05c1.48-.73 2.5-2.25 2.5-4.02zM14 3.23v2.06c2.89.86 5 3.54 5 6.71s-2.11 5.85-5 6.71v2.06c4.01-.91 7-4.49 7-8.77s-2.99-7.86-7-8.77z"/>';
const ICON_VOL_OFF = '<path d="M16.5 12c0-1.77-1.02-3.29-2.5-4.03v2.21l2.45 2.45c.03-.2.05-.41.05-.63zm2.5 0c0 .94-.2 1.82-.54 2.64l1.51 1.51C20.63 14.91 21 13.5 21 12c0-4.28-2.99-7.86-7-8.77v2.06c2.89.86 5 3.54 5 6.71zM4.27 3L3 4.27 7.73 9H3v6h4l5 5v-6.73l4.25 4.25c-.67.52-1.42.93-2.25 1.18v2.06c1.38-.31 2.63-.95 3.69-1.81L19.73 21 21 19.73l-9-9L4.27 3zM12 4L9.91 6.09 12 8.18V4z"/>';
const ICON_MUSIC = '<path d="M12 3v10.55c-.59-.34-1.27-.55-2-.55-2.21 0-4 1.79-4 4s1.79 4 4 4 4-1.79 4-4V7h4V3h-6z"/>';
const ICON_VIDEO = '<path d="M17 10.5V7c0-.55-.45-1-1-1H4c-.55 0-1 .45-1 1v10c0 .55.45 1 1 1h12c.55 0 1-.45 1-1v-3.5l4 4v-11l-4 4z"/>';
const ICON_SUN = '<path d="M6.76 4.84l-1.8-1.79-1.41 1.41 1.79 1.79 1.42-1.41zM4 10.5H1v2h3v-2zm9-9.95h-2V3.5h2V.55zm7.45 3.91l-1.41-1.41-1.79 1.79 1.41 1.41 1.79-1.79zm-3.21 13.7l1.79 1.8 1.41-1.41-1.8-1.79-1.4 1.4zM20 10.5v2h3v-2h-3zm-8-5c-3.31 0-6 2.69-6 6s2.69 6 6 6 6-2.69 6-6-2.69-6-6-6zm-1 16.95h2V19.5h-2v2.95zm-7.45-3.91l1.41 1.41 1.79-1.8-1.41-1.41-1.79 1.8z"/>';
const ICON_MOON = '<path d="M12 3a9 9 0 1 0 9 9c0-.46-.04-.92-.1-1.36a5.389 5.389 0 0 1-4.4 2.26 5.403 5.403 0 0 1-3.14-9.8c-.44-.06-.9-.1-1.36-.1z"/>';

// ---------------------------------------------------------------------------
// Utility helpers
// ---------------------------------------------------------------------------
function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function formatTime(sec) {
  const s = Math.max(0, Math.floor(Number(sec) || 0));
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(r).padStart(2, '0')}`;
  return `${m}:${String(r).padStart(2, '0')}`;
}

function isMobileViewport() {
  return window.matchMedia('(max-width: 768px)').matches;
}

let toastTimer = null;
function toast(msg, ms = 2400) {
  toastEl.textContent = msg;
  toastEl.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { toastEl.hidden = true; }, ms);
}

function avatarFallback(name) {
  const letter = (name || 'J').trim().charAt(0).toUpperCase();
  const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 40 40"><rect width="40" height="40" fill="#2d2d38"/><text x="20" y="26" font-family="sans-serif" font-size="18" font-weight="700" fill="#fff" text-anchor="middle">${letter}</text></svg>`;
  return `data:image/svg+xml,${encodeURIComponent(svg)}`;
}

// ---------------------------------------------------------------------------
// Theme
// ---------------------------------------------------------------------------
function applyTheme(theme) {
  store.theme = theme === 'light' ? 'light' : 'dark';
  document.documentElement.setAttribute('data-theme', store.theme);
  $('metaThemeColor').setAttribute('content', store.theme === 'light' ? '#ffffff' : '#0f0f0f');
  $('themeIcon').innerHTML = store.theme === 'light' ? ICON_MOON : ICON_SUN;
  saveStore();
}

// ---------------------------------------------------------------------------
// Wake Lock (optional keep-screen-on)
// ---------------------------------------------------------------------------
async function syncWakeLock() {
  if (!('wakeLock' in navigator)) return;
  const want = store.wakeLock && !state.audioOnly && !audio.paused && document.visibilityState === 'visible';
  if (want && !state.wakeLockSentinel) {
    try {
      state.wakeLockSentinel = await navigator.wakeLock.request('screen');
      state.wakeLockSentinel.addEventListener('release', () => { state.wakeLockSentinel = null; });
    } catch { /* ignore */ }
  } else if (!want && state.wakeLockSentinel) {
    try { await state.wakeLockSentinel.release(); } catch { /* ignore */ }
    state.wakeLockSentinel = null;
  }
}

// ---------------------------------------------------------------------------
// Mode & Quality UI Sync
// ---------------------------------------------------------------------------
function updateModeUI() {
  const isAudio = state.audioOnly;
  $('headerModeLabel').textContent = isAudio ? 'Audio' : 'Video';
  $('headerModeToggle').classList.toggle('audio-active', isAudio);
  $('ctrlModeText').textContent = isAudio ? 'Video' : 'Audio';
  $('ctrlModeBtn').classList.toggle('active', isAudio);
  $('watchModeToggleLabel').textContent = isAudio ? 'Video Mode' : 'Audio Only';
  $('watchModeToggleBtn').classList.toggle('active', isAudio);
  $('miniModeIcon').innerHTML = isAudio ? ICON_VIDEO : ICON_MUSIC;
  playerBox.classList.toggle('audio-mode', isAudio);
  playerBox.classList.toggle('embed-mode', state.embedMode);
  audioStage.hidden = !isAudio || state.embedMode;
  video.hidden = isAudio || state.embedMode;
  embedFrame.hidden = !state.embedMode;
  $('embedSwitchLabel').textContent = state.embedMode ? 'Direct' : 'Embed';
  $('embedSwitchBtn').classList.toggle('active', state.embedMode);

  let qLabel = 'Auto';
  if (isAudio) {
    qLabel = state.currentAudioTrack ? `${state.currentAudioTrack.kbps}k` : 'Audio';
  } else if (state.currentVideoTrack) {
    qLabel = state.currentVideoTrack.qualityLabel;
  }
  $('ctrlQualityText').textContent = qLabel;
  $('watchQualityChipLabel').textContent = isAudio ? `Audio ${qLabel}` : qLabel;
  $('audioBitrateLabel').textContent = state.currentAudioTrack
    ? `AUDIO ONLY • ${state.currentAudioTrack.kbps} KBPS AAC`
    : 'AUDIO ONLY • HIGH';
}

function updatePlayButtons() {
  const playing = !audio.paused && !audio.ended;
  const icon = playing ? ICON_PAUSE : ICON_PLAY;
  $('ctrlPlayIcon').innerHTML = icon;
  $('centerPlayIcon').innerHTML = icon;
  $('miniPlayIcon').innerHTML = icon;
  playerBox.classList.toggle('paused', !playing);
  playerBox.classList.toggle('playing', playing);
  if ('mediaSession' in navigator) {
    navigator.mediaSession.playbackState = playing ? 'playing' : 'paused';
  }
  syncWakeLock();
}

// ---------------------------------------------------------------------------
// Stream Selection & Dual-Element Sync Engine
// ---------------------------------------------------------------------------
function pickAudioTrack(tracks, preferDataSaver = false) {
  if (!Array.isArray(tracks) || !tracks.length) return null;
  if (preferDataSaver) {
    return [...tracks].sort((a, b) => a.bitrate - b.bitrate)[0];
  }
  // Prefer AAC mp4 high bitrate for universal phone/background compatibility
  const mp4 = tracks.filter((t) => t.mimeType === 'audio/mp4');
  if (mp4.length) return mp4[0];
  return tracks[0];
}

function pickVideoTrack(tracks, qualityPref) {
  if (!Array.isArray(tracks) || !tracks.length) return null;
  if (qualityPref && qualityPref !== 'auto' && !qualityPref.startsWith('audio')) {
    const targetH = Number(qualityPref);
    const exact = tracks.find((t) => t.height === targetH);
    if (exact) return exact;
    const closest = [...tracks].sort((a, b) => Math.abs(a.height - targetH) - Math.abs(b.height - targetH))[0];
    if (closest) return closest;
  }
  // Smart Auto: 720p on phone (fast & crisp), 1080p on desktop
  const idealH = isMobileViewport() ? 720 : 1080;
  const exact = tracks.find((t) => t.height === idealH);
  if (exact) return exact;
  const below = tracks.find((t) => t.height <= idealH);
  return below || tracks[tracks.length - 1];
}

function attachVideoStream(track, resumeAt = 0) {
  if (!track) {
    detachVideoStream();
    return;
  }
  state.currentVideoTrack = track;
  const targetUrl = new URL(track.streamUrl, window.location.origin).href;
  const alreadyLoaded = video.src === targetUrl;

  if (!alreadyLoaded) {
    video.src = track.streamUrl;
    video.load();
  }
  video.muted = true;
  video.playbackRate = store.playbackRate;

  const seekAndPlay = () => {
    try {
      if (resumeAt > 0 && Math.abs(video.currentTime - resumeAt) > 0.35) {
        video.currentTime = resumeAt;
      }
    } catch { /* ignore */ }
    if (!audio.paused && !state.audioOnly && !state.embedMode && document.visibilityState === 'visible') {
      video.play().catch(() => {});
    }
  };

  if (video.readyState >= 1) {
    seekAndPlay();
  } else {
    video.addEventListener('loadedmetadata', seekAndPlay, { once: true });
  }
  updateModeUI();
}

function detachVideoStream() {
  try {
    video.pause();
    video.removeAttribute('src');
    video.load();
  } catch { /* ignore */ }
}

function setAudioOnlyMode(nextAudioOnly, silent = false) {
  state.audioOnly = Boolean(nextAudioOnly);
  if (state.embedMode && state.currentVideo?.directPlayable) {
    state.embedMode = false;
    embedFrame.src = '';
  }

  if (state.audioOnly) {
    detachVideoStream();
    if (!silent) toast('Audio-Only mode ON — Background ready');
  } else if (state.currentVideo?.directPlayable && !state.embedMode) {
    const track = pickVideoTrack(state.currentVideo.videoTracks, state.selectedQuality);
    attachVideoStream(track, audio.currentTime || 0);
    if (!silent) toast(`Video mode ON (${track?.qualityLabel || 'HD'})`);
  }
  updateModeUI();
  updateMiniPlayer();
  syncWakeLock();
}

// Keep muted <video> tightly synced to master <audio>
function startSyncLoop() {
  stopSyncLoop();
  state.syncTimer = setInterval(() => {
    if (state.audioOnly || state.embedMode || document.visibilityState === 'hidden') return;
    if (!video.src || audio.paused) {
      if (!video.paused) video.pause();
      return;
    }
    if (video.readyState < 2) return;

    const drift = audio.currentTime - video.currentTime;
    const absDrift = Math.abs(drift);

    if (absDrift > 0.45) {
      try { video.currentTime = audio.currentTime; } catch { /* ignore */ }
      video.playbackRate = store.playbackRate;
    } else if (absDrift > 0.1) {
      video.playbackRate = store.playbackRate * (drift > 0 ? 1.05 : 0.95);
    } else if (Math.abs(video.playbackRate - store.playbackRate) > 0.01) {
      video.playbackRate = store.playbackRate;
    }

    if (video.paused && !audio.paused) {
      video.play().catch(() => {});
    }
  }, 400);
}

function stopSyncLoop() {
  if (state.syncTimer) {
    clearInterval(state.syncTimer);
    state.syncTimer = null;
  }
}

// Handle mobile lock-screen / tab switch smoothly!
document.addEventListener('visibilitychange', () => {
  if (!state.currentVideo || state.embedMode) return;
  if (document.visibilityState === 'hidden') {
    if (store.autoBgAudio && !state.audioOnly) {
      // Pause video only to save battery/data; masterAudio keeps playing!
      video.pause();
    }
    syncWakeLock();
  } else {
    if (!state.audioOnly && state.currentVideo.directPlayable) {
      if (!video.src) {
        const track = pickVideoTrack(state.currentVideo.videoTracks, state.selectedQuality);
        attachVideoStream(track, audio.currentTime);
      } else {
        try { video.currentTime = audio.currentTime; } catch { /* ignore */ }
        if (!audio.paused) video.play().catch(() => {});
      }
    }
    syncWakeLock();
  }
});

// Media Session API for Android/iOS Lock Screen & Notification Controls
function updateMediaSession(meta) {
  if (!('mediaSession' in navigator) || !meta) return;
  try {
    navigator.mediaSession.metadata = new MediaMetadata({
      title: meta.title || 'JIT TUBE',
      artist: meta.author || 'JIT TUBE',
      album: state.audioOnly ? 'JIT TUBE Audio' : 'JIT TUBE',
      artwork: meta.thumbnail ? [
        { src: meta.thumbnail, sizes: '512x512', type: 'image/jpeg' },
      ] : [
        { src: '/icons/icon-512.png', sizes: '512x512', type: 'image/png' },
      ],
    });
    navigator.mediaSession.setActionHandler('play', () => audio.play().catch(() => {}));
    navigator.mediaSession.setActionHandler('pause', () => audio.pause());
    navigator.mediaSession.setActionHandler('previoustrack', playPrevious);
    navigator.mediaSession.setActionHandler('nexttrack', playNext);
    navigator.mediaSession.setActionHandler('seekbackward', (d) => seekBy(-(d.seekOffset || 10)));
    navigator.mediaSession.setActionHandler('seekforward', (d) => seekBy(d.seekOffset || 10));
    navigator.mediaSession.setActionHandler('seekto', (d) => {
      if (Number.isFinite(d.seekTime)) seekTo(d.seekTime);
    });
  } catch { /* ignore unsupported */ }
}

function updatePositionState() {
  if (!('mediaSession' in navigator) || !navigator.mediaSession.setPositionState) return;
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  try {
    navigator.mediaSession.setPositionState({
      duration: audio.duration,
      playbackRate: audio.playbackRate || 1,
      position: Math.min(audio.currentTime, audio.duration),
    });
  } catch { /* ignore */ }
}

// ---------------------------------------------------------------------------
// Playback Controls
// ---------------------------------------------------------------------------
function togglePlay() {
  if (state.embedMode) return;
  if (!audio.src) return;
  if (audio.paused) {
    audio.play().catch((err) => toast(`Playback error: ${err.message}`));
  } else {
    audio.pause();
  }
}

function seekTo(sec) {
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  const target = Math.max(0, Math.min(audio.duration, sec));
  audio.currentTime = target;
  if (!state.audioOnly && video.src) {
    try { video.currentTime = target; } catch { /* ignore */ }
  }
  updateProgressUI();
  updatePositionState();
}

function seekBy(delta) {
  seekTo((audio.currentTime || 0) + delta);
  const ripple = delta < 0 ? $('seekRippleLeft') : $('seekRippleRight');
  ripple.textContent = delta < 0 ? `${delta}s` : `+${delta}s`;
  ripple.classList.add('show');
  setTimeout(() => ripple.classList.remove('show'), 450);
}

function playNext() {
  if (state.queue.length && state.queueIndex + 1 < state.queue.length) {
    state.queueIndex += 1;
    openVideo(state.queue[state.queueIndex].id, { fromQueue: true });
    return;
  }
  if (store.loopMode === 'all' && state.queue.length > 0) {
    state.queueIndex = 0;
    openVideo(state.queue[0].id, { fromQueue: true });
    return;
  }
  if (state.related.length > 0) {
    const next = state.related[0];
    openVideo(next.id, { pushQueue: true });
  }
}

function playPrevious() {
  if (audio.currentTime > 4) {
    seekTo(0);
    return;
  }
  if (state.queue.length && state.queueIndex > 0) {
    state.queueIndex -= 1;
    openVideo(state.queue[state.queueIndex].id, { fromQueue: true });
  } else {
    seekTo(0);
  }
}

// ---------------------------------------------------------------------------
// Load & Open Video
// ---------------------------------------------------------------------------
async function openVideo(videoId, opts = {}) {
  if (!videoId) return;
  state.isLoadingVideo = true;
  state.embedMode = false;
  embedFrame.src = '';
  playerSpinner.hidden = false;
  $('watchStatusBanner').hidden = true;

  if (!opts.skipHash) {
    location.hash = `#/watch/${videoId}`;
  }
  showView('watch');
  window.scrollTo({ top: 0, behavior: 'instant' });

  // Reset UI placeholders
  $('watchTitle').textContent = 'Loading...';
  $('watchChannel').textContent = '';
  $('watchSubs').textContent = '';
  $('watchDesc').textContent = '';
  $('watchStats').textContent = '';
  $('commentsList').innerHTML = '<div style="color:var(--text-muted);font-size:13px;">Loading comments...</div>';
  $('descCard').classList.remove('expanded');
  $('descToggleBtn').textContent = 'Show more';

  try {
    const res = await fetch(`/api/video/${encodeURIComponent(videoId)}`);
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Could not load video');

    state.currentVideo = data;
    state.related = data.related || [];
    state.isLoadingVideo = false;

    // Manage queue
    if (!opts.fromQueue) {
      const idx = state.queue.findIndex((q) => q.id === data.id);
      if (idx >= 0) {
        state.queueIndex = idx;
      } else {
        state.queue.push({
          id: data.id,
          title: data.title,
          author: data.author,
          thumbnail: data.thumbnail,
          duration: data.duration,
        });
        state.queueIndex = state.queue.length - 1;
      }
    }

    // Add to history
    addToHistory({
      id: data.id,
      title: data.title,
      author: data.author,
      thumbnail: data.thumbnail,
      duration: data.duration,
      views: data.viewsShort,
    });

    // Update Watch metadata UI
    $('watchTitle').textContent = data.title;
    $('watchChannel').textContent = data.author;
    $('watchSubs').textContent = data.subscribers || '';
    $('watchAvatar').src = data.channelAvatar || avatarFallback(data.author);
    $('watchStats').textContent = [data.views, data.duration ? `Duration ${data.duration}` : ''].filter(Boolean).join(' • ');
    $('watchDesc').innerHTML = formatDescriptionWithTimestamps(data.description || 'No description available.');
    $('audioStageTitle').textContent = data.title;
    $('audioStageAuthor').textContent = data.author;
    $('audioCover').src = data.thumbnail;
    $('audioBg').style.backgroundImage = `url("${data.thumbnail}")`;

    updateLikeAndSubUI();
    renderRelated();
    renderQueue();
    updateMiniPlayer();
    updateMediaSession(data);

    // Start playback
    if (data.directPlayable && data.audioTracks?.length) {
      const wantDataSaver = state.selectedQuality === 'audio-low';
      state.currentAudioTrack = pickAudioTrack(data.audioTracks, wantDataSaver);
      audio.src = state.currentAudioTrack.streamUrl;
      audio.volume = store.volume;
      audio.playbackRate = store.playbackRate;
      audio.load();

      if (!state.audioOnly && data.videoTracks?.length) {
        const vTrack = pickVideoTrack(data.videoTracks, state.selectedQuality);
        attachVideoStream(vTrack, 0);
      } else {
        detachVideoStream();
        if (state.audioOnly) {
          $('audioStage').hidden = false;
        }
      }

      audio.play().catch(() => {
        // Autoplay might be blocked on mobile before user gesture
        updatePlayButtons();
      });
      startSyncLoop();
      updateModeUI();
    } else {
      // Fallback to YouTube nocookie embed
      activateEmbedFallback('Direct stream unavailable for this video — playing via embedded player.');
    }

    // Fetch comments in background
    fetchComments(data.id);
    // Keep document title fresh
    document.title = `${data.title} — JIT TUBE`;
  } catch (err) {
    state.isLoadingVideo = false;
    playerSpinner.hidden = true;
    $('watchTitle').textContent = 'Unable to load video';
    const banner = $('watchStatusBanner');
    banner.textContent = err.message;
    banner.hidden = false;
    toast(`Error: ${err.message}`, 3500);
  }
}

function activateEmbedFallback(message) {
  if (!state.currentVideo) return;
  audio.pause();
  audio.removeAttribute('src');
  detachVideoStream();
  stopSyncLoop();
  state.embedMode = true;
  embedFrame.src = state.currentVideo.embedUrl;
  if (message) {
    const banner = $('watchStatusBanner');
    banner.textContent = message;
    banner.hidden = false;
  }
  playerSpinner.hidden = true;
  updateModeUI();
}

function switchBackFromEmbed() {
  if (!state.currentVideo?.directPlayable) {
    toast('Direct stream is unavailable for this video');
    return;
  }
  state.embedMode = false;
  embedFrame.src = '';
  $('watchStatusBanner').hidden = true;
  const wantDataSaver = state.selectedQuality === 'audio-low';
  state.currentAudioTrack = pickAudioTrack(state.currentVideo.audioTracks, wantDataSaver);
  audio.src = state.currentAudioTrack.streamUrl;
  audio.load();
  if (!state.audioOnly) {
    attachVideoStream(pickVideoTrack(state.currentVideo.videoTracks, state.selectedQuality), 0);
  }
  audio.play().catch(() => {});
  startSyncLoop();
  updateModeUI();
}

function formatDescriptionWithTimestamps(text) {
  const escaped = escapeHtml(text);
  return escaped.replace(/\b(\d{1,2}:)?(\d{1,2}):(\d{2})\b/g, (match, h, m, s) => {
    const total = (h ? parseInt(h, 10) * 3600 : 0) + parseInt(m, 10) * 60 + parseInt(s, 10);
    return `<span class="ts-link" data-seek="${total}">${match}</span>`;
  });
}

async function fetchComments(videoId) {
  try {
    const res = await fetch(`/api/comments/${encodeURIComponent(videoId)}`);
    const data = await res.json();
    const list = data.comments || [];
    $('commentsHeading').textContent = list.length ? `Comments (${list.length})` : 'Comments';
    if (!list.length) {
      $('commentsList').innerHTML = '<div style="color:var(--text-muted);font-size:13px;">No comments available.</div>';
      return;
    }
    $('commentsList').innerHTML = list.map((c) => `
      <div class="comment-item">
        <img src="${escapeHtml(c.avatar || avatarFallback(c.author))}" alt="" loading="lazy" />
        <div>
          <div class="comment-head">
            <span class="comment-author">${escapeHtml(c.author)}</span>
            <span class="comment-time">${escapeHtml(c.published)}</span>
          </div>
          <div class="comment-text">${escapeHtml(c.text)}</div>
          ${c.likes ? `<div class="comment-likes">👍 ${escapeHtml(c.likes)}</div>` : ''}
        </div>
      </div>
    `).join('');
  } catch {
    $('commentsList').innerHTML = '';
  }
}

// ---------------------------------------------------------------------------
// Progress & Player Event Listeners
// ---------------------------------------------------------------------------
function updateProgressUI() {
  const dur = Number.isFinite(audio.duration) ? audio.duration : 0;
  const cur = audio.currentTime || 0;
  const pct = dur > 0 ? Math.min(100, (cur / dur) * 100) : 0;

  progressFilled.style.width = `${pct}%`;
  progressThumb.style.left = `${pct}%`;
  $('miniProgress').style.width = `${pct}%`;
  timeDisplay.textContent = `${formatTime(cur)} / ${formatTime(dur)}`;

  if (audio.buffered?.length && dur > 0) {
    const bufEnd = audio.buffered.end(audio.buffered.length - 1);
    progressBuffered.style.width = `${Math.min(100, (bufEnd / dur) * 100)}%`;
  }
}

audio.addEventListener('play', updatePlayButtons);
audio.addEventListener('pause', updatePlayButtons);
audio.addEventListener('timeupdate', () => {
  if (!state.isSeeking) updateProgressUI();
  if (Math.floor(audio.currentTime) % 5 === 0) updatePositionState();
});
audio.addEventListener('loadedmetadata', () => {
  updateProgressUI();
  updatePositionState();
});
audio.addEventListener('waiting', () => { playerSpinner.hidden = false; });
audio.addEventListener('playing', () => {
  playerSpinner.hidden = true;
  if (!state.audioOnly && video.src && document.visibilityState === 'visible') {
    video.play().catch(() => {});
  }
});
audio.addEventListener('canplay', () => { playerSpinner.hidden = true; });
audio.addEventListener('error', () => {
  playerSpinner.hidden = true;
  if (state.currentVideo && !state.embedMode) {
    activateEmbedFallback('Stream hiccup — switched to embedded player automatically.');
  }
});
audio.addEventListener('ended', () => {
  if (state.sleepEndOfTrack) {
    cancelSleepTimer();
    toast('Sleep timer finished — playback stopped');
    return;
  }
  if (store.loopMode === 'one') {
    seekTo(0);
    audio.play().catch(() => {});
    return;
  }
  if (store.autoplay) {
    playNext();
  }
});

// Seek bar drag/click
function seekFromPointer(e) {
  const rect = progressWrap.getBoundingClientRect();
  const clientX = e.touches ? e.touches[0].clientX : e.clientX;
  const pct = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
  return pct;
}
progressWrap.addEventListener('pointerdown', (e) => {
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  state.isSeeking = true;
  progressWrap.setPointerCapture?.(e.pointerId);
  const pct = seekFromPointer(e);
  progressFilled.style.width = `${pct * 100}%`;
  progressThumb.style.left = `${pct * 100}%`;
  progressTooltip.textContent = formatTime(pct * audio.duration);
  progressTooltip.style.left = `${pct * 100}%`;
  progressTooltip.hidden = false;
});
progressWrap.addEventListener('pointermove', (e) => {
  if (!Number.isFinite(audio.duration) || audio.duration <= 0) return;
  const pct = seekFromPointer(e);
  progressTooltip.textContent = formatTime(pct * audio.duration);
  progressTooltip.style.left = `${pct * 100}%`;
  if (state.isSeeking) {
    progressFilled.style.width = `${pct * 100}%`;
    progressThumb.style.left = `${pct * 100}%`;
  }
});
progressWrap.addEventListener('pointerup', (e) => {
  if (!state.isSeeking) return;
  state.isSeeking = false;
  progressTooltip.hidden = true;
  if (Number.isFinite(audio.duration) && audio.duration > 0) {
    seekTo(seekFromPointer(e) * audio.duration);
  }
});
progressWrap.addEventListener('pointerleave', () => {
  if (!state.isSeeking) progressTooltip.hidden = true;
});

// Auto-hide controls & Double-tap seek on mobile
function flashControls() {
  playerBox.classList.add('show-controls');
  clearTimeout(state.controlsTimer);
  state.controlsTimer = setTimeout(() => {
    if (!audio.paused && qualityPopover.hidden) {
      playerBox.classList.remove('show-controls');
    }
  }, 2800);
}

$('playerTapLayer').addEventListener('click', (e) => {
  if (e.target.closest('#centerPlayBtn')) {
    togglePlay();
    flashControls();
    return;
  }
  const now = Date.now();
  const rect = playerBox.getBoundingClientRect();
  const side = (e.clientX - rect.left) < rect.width / 2 ? 'left' : 'right';
  if (now - state.lastTap.time < 280 && state.lastTap.side === side) {
    seekBy(side === 'left' ? -10 : 10);
    state.lastTap = { time: 0, side: '' };
  } else {
    state.lastTap = { time: now, side };
    if (playerBox.classList.contains('show-controls')) {
      playerBox.classList.remove('show-controls');
    } else {
      flashControls();
    }
  }
});
playerBox.addEventListener('mousemove', flashControls);

// ---------------------------------------------------------------------------
// Quality / Speed / Sleep Popover
// ---------------------------------------------------------------------------
function openQualityMenu() {
  if (!state.currentVideo) return;
  if (!qualityPopover.hidden && qualityPopover.dataset.kind === 'quality') {
    qualityPopover.hidden = true;
    return;
  }
  qualityPopover.dataset.kind = 'quality';
  const vTracks = state.currentVideo.videoTracks || [];
  const aTracks = state.currentVideo.audioTracks || [];

  let html = '<button class="pop-item" data-q="auto"><span>Auto (Smart HD)</span><span>' + (!state.audioOnly && state.selectedQuality === 'auto' ? '✓' : '') + '</span></button>';
  for (const t of vTracks) {
    const active = !state.audioOnly && String(t.height) === String(state.selectedQuality);
    const badge = t.height >= 2160 ? '4K' : t.height >= 1440 ? '2K' : t.height >= 720 ? 'HD' : '';
    html += `<button class="pop-item ${active ? 'active' : ''}" data-q="${t.height}"><span>${escapeHtml(t.qualityLabel)} ${badge ? `<small style="opacity:.7">${badge}</small>` : ''}</span><span>${active ? '✓' : ''}</span></button>`;
  }
  if (aTracks.length) {
    const best = aTracks[0];
    const low = aTracks[aTracks.length - 1];
    html += `<button class="pop-item ${state.audioOnly && state.selectedQuality !== 'audio-low' ? 'active' : ''}" data-q="audio-high"><span>🎵 Audio Only (High ${best.kbps}k)</span><span>${state.audioOnly && state.selectedQuality !== 'audio-low' ? '✓' : ''}</span></button>`;
    if (low && low.itag !== best.itag) {
      html += `<button class="pop-item ${state.audioOnly && state.selectedQuality === 'audio-low' ? 'active' : ''}" data-q="audio-low"><span>🎵 Audio Saver (${low.kbps}k)</span><span>${state.audioOnly && state.selectedQuality === 'audio-low' ? '✓' : ''}</span></button>`;
    }
  }
  qualityPopover.innerHTML = html;
  qualityPopover.hidden = false;
  qualityPopover.querySelectorAll('.pop-item').forEach((btn) => {
    btn.addEventListener('click', () => {
      const q = btn.dataset.q;
      applyQualityChoice(q);
      qualityPopover.hidden = true;
    });
  });
}

function applyQualityChoice(q) {
  state.selectedQuality = q;
  if (!state.currentVideo) return;

  if (q === 'audio-high' || q === 'audio-low') {
    const wantLow = q === 'audio-low';
    const nextAudio = pickAudioTrack(state.currentVideo.audioTracks, wantLow);
    if (nextAudio && (!state.currentAudioTrack || nextAudio.itag !== state.currentAudioTrack.itag)) {
      const t = audio.currentTime || 0;
      const wasPlaying = !audio.paused;
      state.currentAudioTrack = nextAudio;
      audio.src = nextAudio.streamUrl;
      audio.load();
      audio.addEventListener('loadedmetadata', () => {
        try { audio.currentTime = t; } catch { /* ignore */ }
        if (wasPlaying) audio.play().catch(() => {});
      }, { once: true });
    }
    setAudioOnlyMode(true, true);
    toast(wantLow ? `Audio Data Saver (${nextAudio?.kbps || ''} kbps)` : `Audio High (${nextAudio?.kbps || ''} kbps)`);
    return;
  }

  // Video quality
  if (state.audioOnly) {
    state.audioOnly = false;
  }
  if (state.embedMode) {
    switchBackFromEmbed();
  } else {
    const track = pickVideoTrack(state.currentVideo.videoTracks, q);
    if (track) {
      attachVideoStream(track, audio.currentTime || 0);
      toast(`Quality set to ${track.qualityLabel}`);
    }
  }
}

// ---------------------------------------------------------------------------
// Sleep Timer
// ---------------------------------------------------------------------------
function cancelSleepTimer() {
  clearTimeout(state.sleepTimerId);
  state.sleepTimerId = null;
  state.sleepEndAt = 0;
  state.sleepEndOfTrack = false;
  $('sleepTimerLabel').textContent = 'Sleep';
  $('sleepTimerBtn').classList.remove('active');
}

function openSleepTimerModal() {
  const opts = [
    { label: 'Off', val: 0 },
    { label: '10 minutes', val: 10 },
    { label: '15 minutes', val: 15 },
    { label: '30 minutes', val: 30 },
    { label: '45 minutes', val: 45 },
    { label: '60 minutes', val: 60 },
    { label: 'End of current track', val: -1 },
  ];
  openModal('Sleep Timer', `
    <p style="font-size:13px;color:var(--text-muted);">Automatically pause playback after a set time (great for night listening!).</p>
    <div style="display:flex;flex-direction:column;gap:8px;">
      ${opts.map((o) => `<button class="pill-btn" data-sleep="${o.val}" style="justify-content:center;">${o.label}</button>`).join('')}
    </div>
  `);
  $('modalBody').querySelectorAll('[data-sleep]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const val = Number(btn.dataset.sleep);
      cancelSleepTimer();
      if (val === -1) {
        state.sleepEndOfTrack = true;
        $('sleepTimerLabel').textContent = 'End';
        $('sleepTimerBtn').classList.add('active');
        toast('Sleep timer: end of current track');
      } else if (val > 0) {
        state.sleepEndAt = Date.now() + val * 60000;
        state.sleepTimerId = setTimeout(() => {
          audio.pause();
          cancelSleepTimer();
          toast('Sleep timer finished — Good night!');
        }, val * 60000);
        $('sleepTimerLabel').textContent = `${val}m`;
        $('sleepTimerBtn').classList.add('active');
        toast(`Sleep timer set for ${val} minutes`);
      } else {
        toast('Sleep timer turned off');
      }
      closeModal();
    });
  });
}

// ---------------------------------------------------------------------------
// Feeds, Search & Collections
// ---------------------------------------------------------------------------
function showSkeletons(count = 12) {
  $('videoGrid').innerHTML = Array.from({ length: count }).map(() => `
    <div class="skeleton-card">
      <div class="sk-thumb"></div>
      <div class="sk-row">
        <div class="sk-dot"></div>
        <div class="sk-lines">
          <div class="sk-line"></div>
          <div class="sk-line short"></div>
        </div>
      </div>
    </div>
  `).join('');
}

function renderChips() {
  $('chipsBar').innerHTML = state.categories.map((cat) => `
    <button class="chip ${cat === state.activeCategory && !state.currentSearch ? 'active' : ''}" data-cat="${escapeHtml(cat)}">${escapeHtml(cat)}</button>
  `).join('');
  $('chipsBar').querySelectorAll('.chip').forEach((chip) => {
    chip.addEventListener('click', () => {
      state.currentSearch = '';
      state.activeCategory = chip.dataset.cat;
      $('feedHeader').hidden = true;
      loadHomeFeed(state.activeCategory);
    });
  });
}

async function loadHomeFeed(category = 'All') {
  state.activeCategory = category;
  state.currentSearch = '';
  renderChips();
  $('feedHeader').hidden = true;
  $('feedEmpty').hidden = true;
  showSkeletons();

  try {
    const res = await fetch(`/api/home?category=${encodeURIComponent(category)}`);
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Failed to load');
    renderVideoGrid(data.videos || []);
  } catch (err) {
    $('videoGrid').innerHTML = '';
    $('feedEmptyText').textContent = `Could not load feed: ${err.message}`;
    $('feedEmpty').hidden = false;
  }
}

async function runSearch(query) {
  const q = (query || '').trim();
  if (!q) return;
  state.currentSearch = q;
  $('searchInput').value = q;
  $('searchClearBtn').hidden = false;
  $('suggestionsBox').hidden = true;
  $('topbar').classList.remove('search-open');

  // Save recent search
  store.recentSearches = [q, ...store.recentSearches.filter((x) => x.toLowerCase() !== q.toLowerCase())].slice(0, 8);
  saveStore();

  location.hash = `#/search/${encodeURIComponent(q)}`;
  showView('feed');
  renderChips();
  $('feedHeader').hidden = false;
  $('feedTitle').textContent = `Results for "${q}"`;
  $('feedEmpty').hidden = true;
  showSkeletons();

  try {
    const res = await fetch(`/api/search?q=${encodeURIComponent(q)}`);
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || 'Search failed');
    renderVideoGrid(data.videos || []);
  } catch (err) {
    $('videoGrid').innerHTML = '';
    $('feedEmptyText').textContent = `Search failed: ${err.message}`;
    $('feedEmpty').hidden = false;
  }
}

function renderVideoGrid(videos, targetEl = $('videoGrid')) {
  if (!videos.length) {
    targetEl.innerHTML = '';
    if (targetEl === $('videoGrid')) {
      $('feedEmptyText').textContent = 'No videos found.';
      $('feedEmpty').hidden = false;
    }
    return;
  }
  if (targetEl === $('videoGrid')) $('feedEmpty').hidden = true;

  targetEl.innerHTML = videos.map((v) => `
    <article class="video-card" data-id="${escapeHtml(v.id)}">
      <div class="thumb-wrap">
        <img src="${escapeHtml(v.thumbnail)}" alt="${escapeHtml(v.title)}" loading="lazy" />
        ${v.duration ? `<span class="duration-badge ${v.isLive ? 'live' : ''}">${escapeHtml(v.duration)}</span>` : ''}
        <button class="card-quick-play" data-audio-play="${escapeHtml(v.id)}" title="Play Audio Only">
          <svg viewBox="0 0 24 24">${ICON_MUSIC}</svg> Audio
        </button>
      </div>
      <div class="card-body">
        <img class="card-avatar" src="${escapeHtml(v.avatar || avatarFallback(v.author))}" alt="" loading="lazy" />
        <div class="card-meta">
          <div class="card-title">${escapeHtml(v.title)}</div>
          <div class="card-author">${escapeHtml(v.author)}</div>
          <div class="card-stats">${escapeHtml([v.views, v.published].filter(Boolean).join(' • '))}</div>
        </div>
        <button class="card-menu-btn" data-queue-add="${escapeHtml(v.id)}" title="Add to Queue">
          <svg viewBox="0 0 24 24"><path d="M14 10H2v2h12v-2zm0-4H2v2h12V6zm4 8v-4h-2v4h-4v2h4v4h2v-4h4v-2h-4zM2 16h8v-2H2v2z"/></svg>
        </button>
      </div>
    </article>
  `).join('');

  targetEl.querySelectorAll('.video-card').forEach((card) => {
    const id = card.dataset.id;
    const item = videos.find((x) => x.id === id);
    card.addEventListener('click', (e) => {
      if (e.target.closest('[data-audio-play]')) {
        e.stopPropagation();
        state.audioOnly = true;
        openVideo(id);
        return;
      }
      if (e.target.closest('[data-queue-add]')) {
        e.stopPropagation();
        if (item && !state.queue.some((q) => q.id === item.id)) {
          state.queue.push(item);
          renderQueue();
          toast('Added to Queue');
        } else {
          toast('Already in Queue');
        }
        return;
      }
      openVideo(id);
    });
  });
}

function renderRelated() {
  $('relatedList').innerHTML = state.related.map((v) => `
    <div class="related-item" data-id="${escapeHtml(v.id)}">
      <div class="rel-thumb">
        <img src="${escapeHtml(v.thumbnail)}" alt="" loading="lazy" />
        ${v.duration ? `<span class="duration-badge ${v.isLive ? 'live' : ''}">${escapeHtml(v.duration)}</span>` : ''}
      </div>
      <div class="rel-info">
        <div class="rel-title">${escapeHtml(v.title)}</div>
        <div class="rel-sub">${escapeHtml(v.author)}</div>
        <div class="rel-sub">${escapeHtml([v.views, v.published].filter(Boolean).join(' • '))}</div>
      </div>
    </div>
  `).join('');
  $('relatedList').querySelectorAll('.related-item').forEach((el) => {
    el.addEventListener('click', () => openVideo(el.dataset.id));
  });
}

function renderQueue() {
  $('queueCount').textContent = state.queue.length;
  if (!state.queue.length) {
    $('queueList').innerHTML = '<div class="empty-state" style="padding:20px 0;"><p>Queue is empty.</p></div>';
    return;
  }
  $('queueList').innerHTML = state.queue.map((v, i) => `
    <div class="related-item ${i === state.queueIndex ? 'active-queue' : ''}" data-idx="${i}">
      <div class="rel-thumb">
        <img src="${escapeHtml(v.thumbnail)}" alt="" loading="lazy" />
        ${v.duration ? `<span class="duration-badge">${escapeHtml(v.duration)}</span>` : ''}
      </div>
      <div class="rel-info">
        <div class="rel-title">${escapeHtml(v.title)}</div>
        <div class="rel-sub">${escapeHtml(v.author)}</div>
      </div>
      <button class="icon-btn" data-remove="${i}" title="Remove">×</button>
    </div>
  `).join('');
  $('queueList').querySelectorAll('.related-item').forEach((el) => {
    el.addEventListener('click', (e) => {
      if (e.target.closest('[data-remove]')) {
        e.stopPropagation();
        const r = Number(e.target.closest('[data-remove]').dataset.remove);
        state.queue.splice(r, 1);
        if (state.queueIndex >= r) state.queueIndex = Math.max(-1, state.queueIndex - 1);
        renderQueue();
        return;
      }
      state.queueIndex = Number(el.dataset.idx);
      openVideo(state.queue[state.queueIndex].id, { fromQueue: true });
    });
  });
}

// Mini Player
function updateMiniPlayer() {
  const show = Boolean(state.currentVideo) && state.view !== 'watch';
  $('miniPlayer').hidden = !show;
  document.body.classList.toggle('has-mini', show);
  if (!show || !state.currentVideo) return;
  $('miniThumb').src = state.currentVideo.thumbnail;
  $('miniTitle').textContent = state.currentVideo.title;
  $('miniSub').textContent = `${state.audioOnly ? 'Audio • ' : ''}${state.currentVideo.author}`;
  updateModeUI();
  updatePlayButtons();
}

// ---------------------------------------------------------------------------
// History, Likes, Subscriptions, Playlists
// ---------------------------------------------------------------------------
function addToHistory(item) {
  store.history = [item, ...store.history.filter((x) => x.id !== item.id)].slice(0, 60);
  saveStore();
}

function updateLikeAndSubUI() {
  if (!state.currentVideo) return;
  const liked = store.liked.some((x) => x.id === state.currentVideo.id);
  $('likeBtn').classList.toggle('active', liked);
  $('likeBtnLabel').textContent = liked ? 'Liked' : (state.currentVideo.likesShort || 'Like');

  const subbed = store.subscriptions.some((x) => x.name === state.currentVideo.author);
  const subBtn = $('subscribeBtn');
  subBtn.textContent = subbed ? 'Subscribed' : 'Subscribe';
  subBtn.classList.toggle('subscribed', subbed);
}

function renderCollectionView(kind) {
  const titleEl = $('collectionTitle');
  const actionsEl = $('collectionActions');
  const bodyEl = $('collectionBody');
  actionsEl.innerHTML = '';

  if (kind === 'history') {
    titleEl.textContent = 'Watch History';
    if (store.history.length) {
      actionsEl.innerHTML = '<button class="pill-btn subtle" id="clearHistoryBtn">Clear History</button>';
      $('clearHistoryBtn').onclick = () => {
        store.history = [];
        saveStore();
        renderCollectionView('history');
        toast('History cleared');
      };
    }
    if (!store.history.length) {
      bodyEl.innerHTML = '<div class="empty-state"><p>No videos watched yet.</p></div>';
      return;
    }
    bodyEl.innerHTML = '<div class="video-grid" id="colGrid"></div>';
    renderVideoGrid(store.history, $('colGrid'));
    return;
  }

  if (kind === 'liked') {
    titleEl.textContent = 'Liked Videos';
    if (!store.liked.length) {
      bodyEl.innerHTML = '<div class="empty-state"><p>Tap Like on any song or video to save it here.</p></div>';
      return;
    }
    bodyEl.innerHTML = '<div class="video-grid" id="colGrid"></div>';
    renderVideoGrid(store.liked, $('colGrid'));
    return;
  }

  if (kind === 'subscriptions') {
    titleEl.textContent = 'Subscriptions';
    if (!store.subscriptions.length) {
      bodyEl.innerHTML = '<div class="empty-state"><p>No subscribed channels yet.</p></div>';
      return;
    }
    bodyEl.innerHTML = `<div class="sub-list">${store.subscriptions.map((s) => `
      <div class="sub-card" data-q="${escapeHtml(s.name)}">
        <img src="${escapeHtml(s.avatar || avatarFallback(s.name))}" alt="" />
        <div>
          <div style="font-weight:700;font-size:14.5px;">${escapeHtml(s.name)}</div>
          <div style="font-size:12px;color:var(--text-muted);">Tap to search videos</div>
        </div>
      </div>
    `).join('')}</div>`;
    bodyEl.querySelectorAll('.sub-card').forEach((c) => {
      c.addEventListener('click', () => runSearch(c.dataset.q));
    });
    return;
  }

  // Library / Playlists
  titleEl.textContent = 'Library & Playlists';
  actionsEl.innerHTML = '<button class="pill-btn primary" id="newPlaylistBtn">+ New Playlist</button>';
  $('newPlaylistBtn').onclick = () => {
    const name = prompt('Playlist name:');
    if (!name || !name.trim()) return;
    store.playlists.push({ id: `pl-${Date.now()}`, name: name.trim(), items: [] });
    saveStore();
    renderCollectionView('library');
  };

  bodyEl.innerHTML = `<div class="playlist-grid">${store.playlists.map((p) => `
    <div class="playlist-card" data-pl="${escapeHtml(p.id)}">
      <div class="pl-cover">
        ${p.items[0]?.thumbnail ? `<img src="${escapeHtml(p.items[0].thumbnail)}" alt="" />` : '<svg viewBox="0 0 24 24" style="width:40px;height:40px;"><path d="M14 10H2v2h12v-2zm0-4H2v2h12V6zm4 8v-4h-2v4h-4v2h4v4h2v-4h4v-2h-4zM2 16h8v-2H2v2z"/></svg>'}
      </div>
      <div style="font-weight:700;font-size:15px;">${escapeHtml(p.name)}</div>
      <div style="font-size:12.5px;color:var(--text-muted);">${p.items.length} videos</div>
    </div>
  `).join('')}</div>`;

  bodyEl.querySelectorAll('.playlist-card').forEach((card) => {
    card.addEventListener('click', () => {
      const pl = store.playlists.find((x) => x.id === card.dataset.pl);
      if (!pl) return;
      titleEl.textContent = pl.name;
      actionsEl.innerHTML = `
        <button class="pill-btn subtle" id="backLibBtn">← Back</button>
        ${pl.items.length ? '<button class="pill-btn primary" id="playAllBtn">Play All</button>' : ''}
      `;
      $('backLibBtn').onclick = () => renderCollectionView('library');
      if (pl.items.length) {
        $('playAllBtn').onclick = () => {
          state.queue = [...pl.items];
          state.queueIndex = 0;
          openVideo(pl.items[0].id, { fromQueue: true });
        };
        bodyEl.innerHTML = '<div class="video-grid" id="colGrid"></div>';
        renderVideoGrid(pl.items, $('colGrid'));
      } else {
        bodyEl.innerHTML = '<div class="empty-state"><p>This playlist is empty.</p></div>';
      }
    });
  });
}

function openSavePlaylistModal() {
  if (!state.currentVideo) return;
  const v = {
    id: state.currentVideo.id,
    title: state.currentVideo.title,
    author: state.currentVideo.author,
    thumbnail: state.currentVideo.thumbnail,
    duration: state.currentVideo.duration,
  };
  openModal('Save to Playlist', `
    <div style="display:flex;flex-direction:column;gap:8px;">
      ${store.playlists.map((p) => {
        const has = p.items.some((x) => x.id === v.id);
        return `<button class="pill-btn ${has ? 'active' : ''}" data-pl-id="${escapeHtml(p.id)}" style="justify-content:space-between;">
          <span>${escapeHtml(p.name)}</span><span>${has ? '✓ Saved' : '+ Add'}</span>
        </button>`;
      }).join('')}
    </div>
    <div style="display:flex;gap:8px;margin-top:8px;">
      <input class="modal-input" id="newPlInput" placeholder="Create new playlist..." />
      <button class="pill-btn primary" id="createPlConfirm">Add</button>
    </div>
  `);
  $('modalBody').querySelectorAll('[data-pl-id]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const pl = store.playlists.find((x) => x.id === btn.dataset.plId);
      if (!pl) return;
      const idx = pl.items.findIndex((x) => x.id === v.id);
      if (idx >= 0) {
        pl.items.splice(idx, 1);
        toast(`Removed from ${pl.name}`);
      } else {
        pl.items.unshift(v);
        toast(`Saved to ${pl.name}`);
      }
      saveStore();
      openSavePlaylistModal();
    });
  });
  $('createPlConfirm').onclick = () => {
    const name = $('newPlInput').value.trim();
    if (!name) return;
    store.playlists.push({ id: `pl-${Date.now()}`, name, items: [v] });
    saveStore();
    toast(`Created & saved to ${name}`);
    openSavePlaylistModal();
  };
}

// ---------------------------------------------------------------------------
// Modals: Phone QR Connect & Settings
// ---------------------------------------------------------------------------
function openModal(title, html) {
  $('modalTitle').textContent = title;
  $('modalBody').innerHTML = html;
  $('modalBackdrop').hidden = false;
}
function closeModal() {
  $('modalBackdrop').hidden = true;
}

async function openPhoneConnectModal() {
  openModal('Open JIT TUBE on Phone', '<p style="font-size:13px;color:var(--text-muted);">Loading your Wi-Fi link...</p>');
  try {
    const res = await fetch('/api/info');
    const info = await res.json();
    const primaryUrl = info.primaryUrl;
    $('modalBody').innerHTML = `
      <p style="font-size:13.5px;line-height:1.45;">
        Connect your phone to the <b>same Wi-Fi</b> and scan this QR code or open the link below in Chrome/Safari.
        Then tap <b>Add to Home Screen</b> to install <b>JIT TUBE</b> like an app!
      </p>
      <div class="qr-wrap">
        <img src="/api/qr?url=${encodeURIComponent(primaryUrl)}" alt="QR Code" width="210" height="210" />
      </div>
      <div class="url-row">
        <code>${escapeHtml(primaryUrl)}</code>
        <button class="pill-btn primary subtle" id="copyPhoneUrlBtn">Copy</button>
      </div>
      <div style="font-size:12px;color:var(--text-muted);line-height:1.5;">
        <b>Tip for Background Audio on Phone:</b> Switch to <b>Audio Only</b> mode before locking your screen or switching apps so music keeps playing smoothly with lock-screen controls.
      </div>
    `;
    $('copyPhoneUrlBtn').onclick = () => {
      navigator.clipboard?.writeText(primaryUrl).then(() => toast('Phone URL copied!'));
    };
  } catch (err) {
    $('modalBody').innerHTML = `<p>Could not load server info: ${escapeHtml(err.message)}</p>`;
  }
}

function openSettingsModal() {
  openModal('JIT TUBE Settings', `
    <div class="setting-row">
      <div>
        <div style="font-weight:600;font-size:14px;">Default Play Mode</div>
        <div class="setting-desc">Choose Video or Audio-Only on open</div>
      </div>
      <select id="setDefMode">
        <option value="video" ${store.defaultMode === 'video' ? 'selected' : ''}>Video</option>
        <option value="audio" ${store.defaultMode === 'audio' ? 'selected' : ''}>Audio Only</option>
      </select>
    </div>
    <div class="setting-row">
      <div>
        <div style="font-weight:600;font-size:14px;">Default Video Quality</div>
        <div class="setting-desc">Smart Auto picks 720p mobile / 1080p PC</div>
      </div>
      <select id="setDefQuality">
        <option value="auto" ${store.defaultQuality === 'auto' ? 'selected' : ''}>Auto (Smart HD)</option>
        <option value="2160" ${store.defaultQuality === '2160' ? 'selected' : ''}>2160p 4K</option>
        <option value="1440" ${store.defaultQuality === '1440' ? 'selected' : ''}>1440p 2K</option>
        <option value="1080" ${store.defaultQuality === '1080' ? 'selected' : ''}>1080p HD</option>
        <option value="720" ${store.defaultQuality === '720' ? 'selected' : ''}>720p HD</option>
        <option value="480" ${store.defaultQuality === '480' ? 'selected' : ''}>480p</option>
        <option value="360" ${store.defaultQuality === '360' ? 'selected' : ''}>360p</option>
      </select>
    </div>
    <div class="setting-row">
      <div>
        <div style="font-weight:600;font-size:14px;">Background Audio Optimization</div>
        <div class="setting-desc">Pause video when tab is hidden, keep audio playing</div>
      </div>
      <label class="switch-label">
        <input type="checkbox" id="setAutoBg" ${store.autoBgAudio ? 'checked' : ''} />
        <span class="switch-track"></span>
      </label>
    </div>
    <div class="setting-row">
      <div>
        <div style="font-weight:600;font-size:14px;">Keep Screen Awake (Video)</div>
        <div class="setting-desc">Prevents screen turning off while watching</div>
      </div>
      <label class="switch-label">
        <input type="checkbox" id="setWakeLock" ${store.wakeLock ? 'checked' : ''} />
        <span class="switch-track"></span>
      </label>
    </div>
    <div class="setting-row">
      <div>
        <div style="font-weight:600;font-size:14px;">Theme</div>
        <div class="setting-desc">Dark or Light appearance</div>
      </div>
      <select id="setTheme">
        <option value="dark" ${store.theme === 'dark' ? 'selected' : ''}>Dark</option>
        <option value="light" ${store.theme === 'light' ? 'selected' : ''}>Light</option>
      </select>
    </div>
    <button class="pill-btn" id="openPhoneFromSettingsBtn" style="justify-content:center;margin-top:6px;">📱 Open on Phone (QR Code)</button>
  `);
  $('setDefMode').onchange = (e) => {
    store.defaultMode = e.target.value;
    saveStore();
    setAudioOnlyMode(store.defaultMode === 'audio');
  };
  $('setDefQuality').onchange = (e) => {
    store.defaultQuality = e.target.value;
    state.selectedQuality = store.defaultQuality;
    saveStore();
    toast('Default quality saved');
  };
  $('setAutoBg').onchange = (e) => {
    store.autoBgAudio = e.target.checked;
    saveStore();
  };
  $('setWakeLock').onchange = (e) => {
    store.wakeLock = e.target.checked;
    saveStore();
    syncWakeLock();
  };
  $('setTheme').onchange = (e) => applyTheme(e.target.value);
  $('openPhoneFromSettingsBtn').onclick = openPhoneConnectModal;
}

// ---------------------------------------------------------------------------
// View Navigation & Hash Router
// ---------------------------------------------------------------------------
function showView(name) {
  state.view = name;
  document.querySelectorAll('.view').forEach((v) => v.classList.remove('active'));
  if (name === 'watch') $('watchView').classList.add('active');
  else if (['history', 'liked', 'subscriptions', 'library'].includes(name)) $('collectionView').classList.add('active');
  else $('feedView').classList.add('active');

  document.querySelectorAll('[data-view]').forEach((btn) => {
    btn.classList.toggle('active', btn.dataset.view === name);
  });

  if (name !== 'watch') {
    document.title = 'JIT TUBE';
  }
  updateMiniPlayer();
}

function navigateNav(view) {
  if (view === 'home') {
    location.hash = '#/';
    showView('home');
    loadHomeFeed('All');
  } else if (view === 'music') {
    location.hash = '#/music';
    showView('music');
    loadHomeFeed('Music');
  } else if (view === 'bengali') {
    location.hash = '#/bengali';
    showView('bengali');
    loadHomeFeed('Bengali');
  } else if (['history', 'liked', 'subscriptions', 'library'].includes(view)) {
    location.hash = `#/${view}`;
    showView(view);
    renderCollectionView(view);
  }
}

function handleHashRoute() {
  const hash = location.hash || '#/';
  if (hash.startsWith('#/watch/')) {
    const id = hash.slice(8).split('?')[0];
    if (id && state.currentVideo?.id !== id) {
      openVideo(id, { skipHash: true });
    } else if (id) {
      showView('watch');
    }
    return;
  }
  if (hash.startsWith('#/search/')) {
    const q = decodeURIComponent(hash.slice(9));
    if (q) runSearch(q);
    return;
  }
  if (hash === '#/music') {
    showView('music');
    loadHomeFeed('Music');
    return;
  }
  if (hash === '#/bengali') {
    showView('bengali');
    loadHomeFeed('Bengali');
    return;
  }
  if (['#/history', '#/liked', '#/subscriptions', '#/library'].includes(hash)) {
    const v = hash.slice(2);
    showView(v);
    renderCollectionView(v);
    return;
  }
  showView('home');
  if (!$('videoGrid').children.length) {
    loadHomeFeed('All');
  }
}

// ---------------------------------------------------------------------------
// Search Suggestions & Voice Search
// ---------------------------------------------------------------------------
let suggestTimer = null;
async function fetchSuggestions(q) {
  const box = $('suggestionsBox');
  if (!q || q.length < 2) {
    if (store.recentSearches.length) {
      box.innerHTML = store.recentSearches.map((s) => `
        <button class="suggestion-item" data-s="${escapeHtml(s)}">
          <svg viewBox="0 0 24 24"><path d="M13 3a9 9 0 0 0-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42A8.954 8.954 0 0 0 13 21a9 9 0 0 0 0-18z"/></svg>
          <span>${escapeHtml(s)}</span>
        </button>
      `).join('');
      box.hidden = false;
      box.querySelectorAll('.suggestion-item').forEach((b) => {
        b.addEventListener('click', () => runSearch(b.dataset.s));
      });
    } else {
      box.hidden = true;
    }
    return;
  }
  try {
    const res = await fetch(`/api/suggest?q=${encodeURIComponent(q)}`);
    const data = await res.json();
    const list = data.suggestions || [];
    if (!list.length) { box.hidden = true; return; }
    box.innerHTML = list.map((s) => `
      <button class="suggestion-item" data-s="${escapeHtml(s)}">
        <svg viewBox="0 0 24 24"><path d="M15.5 14h-.79l-.28-.27A6.471 6.471 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z"/></svg>
        <span>${escapeHtml(s)}</span>
      </button>
    `).join('');
    box.hidden = false;
    box.querySelectorAll('.suggestion-item').forEach((b) => {
      b.addEventListener('click', () => runSearch(b.dataset.s));
    });
  } catch { box.hidden = true; }
}

// ---------------------------------------------------------------------------
// Bind Events & Initialize
// ---------------------------------------------------------------------------
function bindEvents() {
  // Navigation
  document.querySelectorAll('[data-view]').forEach((btn) => {
    btn.addEventListener('click', () => navigateNav(btn.dataset.view));
  });
  $('brandHomeBtn').addEventListener('click', (e) => {
    e.preventDefault();
    navigateNav('home');
  });
  $('menuToggleBtn').addEventListener('click', () => $('sidebar').classList.toggle('collapsed'));
  $('sideSettingsBtn').addEventListener('click', openSettingsModal);
  $('mobileSettingsBtn').addEventListener('click', openSettingsModal);
  $('phoneConnectBtn').addEventListener('click', openPhoneConnectModal);
  $('themeToggleBtn').addEventListener('click', () => applyTheme(store.theme === 'dark' ? 'light' : 'dark'));

  // Header Video / Audio quick toggle
  $('headerModeToggle').addEventListener('click', () => setAudioOnlyMode(!state.audioOnly));

  // Search
  $('searchForm').addEventListener('submit', (e) => {
    e.preventDefault();
    runSearch($('searchInput').value);
  });
  $('searchInput').addEventListener('input', (e) => {
    const val = e.target.value;
    $('searchClearBtn').hidden = !val;
    clearTimeout(suggestTimer);
    suggestTimer = setTimeout(() => fetchSuggestions(val), 180);
  });
  $('searchInput').addEventListener('focus', () => fetchSuggestions($('searchInput').value));
  $('searchClearBtn').addEventListener('click', () => {
    $('searchInput').value = '';
    $('searchClearBtn').hidden = true;
    $('suggestionsBox').hidden = true;
    $('searchInput').focus();
  });
  $('mobileSearchOpenBtn').addEventListener('click', () => {
    $('topbar').classList.add('search-open');
    $('searchInput').focus();
  });
  $('mobileSearchBackBtn').addEventListener('click', () => {
    $('topbar').classList.remove('search-open');
    $('suggestionsBox').hidden = true;
  });
  $('feedClearBtn').addEventListener('click', () => loadHomeFeed('All'));
  $('feedRetryBtn').addEventListener('click', () => {
    if (state.currentSearch) runSearch(state.currentSearch);
    else loadHomeFeed(state.activeCategory);
  });

  // Voice Search
  $('voiceSearchBtn').addEventListener('click', () => {
    const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
    if (!SR) { toast('Voice search not supported on this browser'); return; }
    const rec = new SR();
    rec.lang = 'en-IN';
    toast('Listening... speak song name');
    rec.onresult = (e) => {
      const txt = e.results?.[0]?.[0]?.transcript;
      if (txt) runSearch(txt);
    };
    rec.onerror = () => toast('Voice recognition cancelled');
    rec.start();
  });

  // Player Controls
  $('ctrlPlayBtn').addEventListener('click', togglePlay);
  $('ctrlPrevBtn').addEventListener('click', playPrevious);
  $('ctrlNextBtn').addEventListener('click', playNext);
  $('ctrlModeBtn').addEventListener('click', () => setAudioOnlyMode(!state.audioOnly));
  $('ctrlQualityBtn').addEventListener('click', openQualityMenu);
  $('ctrlLoopBtn').addEventListener('click', () => {
    const order = ['off', 'all', 'one'];
    store.loopMode = order[(order.indexOf(store.loopMode) + 1) % order.length];
    saveStore();
    $('ctrlLoopBtn').classList.toggle('active', store.loopMode !== 'off');
    toast(`Repeat: ${store.loopMode.toUpperCase()}`);
  });
  $('ctrlMuteBtn').addEventListener('click', () => {
    audio.muted = !audio.muted;
    $('ctrlMuteIcon').innerHTML = audio.muted ? ICON_VOL_OFF : ICON_VOL_ON;
  });
  $('volumeSlider').value = store.volume;
  $('volumeSlider').addEventListener('input', (e) => {
    store.volume = Number(e.target.value);
    audio.volume = store.volume;
    audio.muted = store.volume === 0;
    $('ctrlMuteIcon').innerHTML = audio.muted ? ICON_VOL_OFF : ICON_VOL_ON;
    saveStore();
  });
  $('ctrlMinimizeBtn').addEventListener('click', () => {
    location.hash = '#/';
    showView('home');
    if (!$('videoGrid').children.length) loadHomeFeed('All');
  });
  $('ctrlFullscreenBtn').addEventListener('click', () => {
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    else playerBox.requestFullscreen?.().catch(() => {});
  });

  // Watch Action Chips
  $('watchModeToggleBtn').addEventListener('click', () => setAudioOnlyMode(!state.audioOnly));
  $('watchQualityChipBtn').addEventListener('click', openQualityMenu);
  $('likeBtn').addEventListener('click', () => {
    if (!state.currentVideo) return;
    const idx = store.liked.findIndex((x) => x.id === state.currentVideo.id);
    if (idx >= 0) {
      store.liked.splice(idx, 1);
      toast('Removed from Liked');
    } else {
      store.liked.unshift({
        id: state.currentVideo.id,
        title: state.currentVideo.title,
        author: state.currentVideo.author,
        thumbnail: state.currentVideo.thumbnail,
        duration: state.currentVideo.duration,
      });
      toast('Added to Liked Videos');
    }
    saveStore();
    updateLikeAndSubUI();
  });
  $('subscribeBtn').addEventListener('click', () => {
    if (!state.currentVideo) return;
    const idx = store.subscriptions.findIndex((x) => x.name === state.currentVideo.author);
    if (idx >= 0) {
      store.subscriptions.splice(idx, 1);
      toast(`Unsubscribed from ${state.currentVideo.author}`);
    } else {
      store.subscriptions.unshift({
        name: state.currentVideo.author,
        avatar: state.currentVideo.channelAvatar || '',
      });
      toast(`Subscribed to ${state.currentVideo.author}`);
    }
    saveStore();
    updateLikeAndSubUI();
  });
  $('savePlaylistBtn').addEventListener('click', openSavePlaylistModal);
  $('sleepTimerBtn').addEventListener('click', openSleepTimerModal);
  $('speedBtn').addEventListener('click', () => {
    const speeds = [0.75, 1, 1.25, 1.5, 1.75, 2];
    const next = speeds[(speeds.indexOf(store.playbackRate) + 1) % speeds.length];
    store.playbackRate = next;
    audio.playbackRate = next;
    if (video.src) video.playbackRate = next;
    $('speedBtnLabel').textContent = `${next}x`;
    saveStore();
    toast(`Speed: ${next}x`);
  });
  $('shareBtn').addEventListener('click', () => {
    if (!state.currentVideo) return;
    const url = `https://youtu.be/${state.currentVideo.id}`;
    if (navigator.share) {
      navigator.share({ title: state.currentVideo.title, url }).catch(() => {});
    } else {
      navigator.clipboard?.writeText(url).then(() => toast('Video link copied!'));
    }
  });
  $('embedSwitchBtn').addEventListener('click', () => {
    if (state.embedMode) switchBackFromEmbed();
    else activateEmbedFallback('Switched to official YouTube embedded player.');
  });

  // Description toggle & timestamp jumps
  $('descToggleBtn').addEventListener('click', () => {
    const exp = $('descCard').classList.toggle('expanded');
    $('descToggleBtn').textContent = exp ? 'Show less' : 'Show more';
  });
  $('watchDesc').addEventListener('click', (e) => {
    const ts = e.target.closest('[data-seek]');
    if (ts) {
      seekTo(Number(ts.dataset.seek));
      toast(`Jumped to ${ts.textContent}`);
    }
  });

  // Autoplay & Related/Queue tabs
  $('autoplayToggle').checked = store.autoplay;
  $('autoplayToggle').addEventListener('change', (e) => {
    store.autoplay = e.target.checked;
    saveStore();
  });
  $('tabRelatedBtn').addEventListener('click', () => {
    $('tabRelatedBtn').classList.add('active');
    $('tabQueueBtn').classList.remove('active');
    $('relatedList').hidden = false;
    $('queueList').hidden = true;
  });
  $('tabQueueBtn').addEventListener('click', () => {
    $('tabQueueBtn').classList.add('active');
    $('tabRelatedBtn').classList.remove('active');
    $('queueList').hidden = false;
    $('relatedList').hidden = true;
    renderQueue();
  });

  // Mini Player
  $('miniOpenBtn').addEventListener('click', () => {
    if (state.currentVideo) {
      location.hash = `#/watch/${state.currentVideo.id}`;
      showView('watch');
    }
  });
  $('miniModeBtn').addEventListener('click', () => setAudioOnlyMode(!state.audioOnly));
  $('miniPlayBtn').addEventListener('click', togglePlay);
  $('miniNextBtn').addEventListener('click', playNext);
  $('miniCloseBtn').addEventListener('click', () => {
    audio.pause();
    audio.removeAttribute('src');
    detachVideoStream();
    embedFrame.src = '';
    state.currentVideo = null;
    stopSyncLoop();
    updateMiniPlayer();
  });

  // Modal close
  $('modalCloseBtn').addEventListener('click', closeModal);
  $('modalBackdrop').addEventListener('click', (e) => {
    if (e.target === $('modalBackdrop')) closeModal();
  });

  // Hide popovers on outside click
  document.addEventListener('click', (e) => {
    if (!e.target.closest('#searchContainer')) $('suggestionsBox').hidden = true;
    if (!e.target.closest('#qualityPopover') && !e.target.closest('#ctrlQualityBtn') && !e.target.closest('#watchQualityChipBtn')) {
      qualityPopover.hidden = true;
    }
  });

  // Keyboard shortcuts
  document.addEventListener('keydown', (e) => {
    const tag = document.activeElement?.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
    if (e.key === '/') {
      e.preventDefault();
      $('searchInput').focus();
    } else if (e.key === ' ' || e.key.toLowerCase() === 'k') {
      if (state.currentVideo && state.view === 'watch') {
        e.preventDefault();
        togglePlay();
      }
    } else if (e.key.toLowerCase() === 'j') {
      seekBy(-10);
    } else if (e.key.toLowerCase() === 'l') {
      seekBy(10);
    } else if (e.key === 'ArrowLeft' && state.view === 'watch') {
      seekBy(-5);
    } else if (e.key === 'ArrowRight' && state.view === 'watch') {
      seekBy(5);
    } else if (e.key.toLowerCase() === 'm') {
      audio.muted = !audio.muted;
      $('ctrlMuteIcon').innerHTML = audio.muted ? ICON_VOL_OFF : ICON_VOL_ON;
    } else if (e.key.toLowerCase() === 'f' && state.view === 'watch') {
      if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
      else playerBox.requestFullscreen?.().catch(() => {});
    } else if (e.key.toLowerCase() === 'n') {
      playNext();
    } else if (e.key.toLowerCase() === 'p') {
      playPrevious();
    }
  });

  // Hash routing
  window.addEventListener('hashchange', handleHashRoute);

  // PWA Install Prompt
  window.addEventListener('beforeinstallprompt', (e) => {
    e.preventDefault();
    state.deferredInstallPrompt = e;
    $('installAppBtn').hidden = false;
  });
  $('installAppBtn').addEventListener('click', async () => {
    if (!state.deferredInstallPrompt) return;
    state.deferredInstallPrompt.prompt();
    await state.deferredInstallPrompt.userChoice;
    state.deferredInstallPrompt = null;
    $('installAppBtn').hidden = true;
  });
}

// Service Worker registration
if ('serviceWorker' in navigator) {
  window.addEventListener('load', () => {
    navigator.serviceWorker.register('/sw.js').catch(() => {});
  });
}

// Init
applyTheme(store.theme);
$('speedBtnLabel').textContent = `${store.playbackRate}x`;
$('ctrlLoopBtn').classList.toggle('active', store.loopMode !== 'off');
updateModeUI();
bindEvents();
handleHashRoute();
