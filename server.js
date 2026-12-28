import express from 'express';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { Innertube, Log } from 'youtubei.js';
import QRCode from 'qrcode';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PORT = Number(process.env.PORT) || 3000;
const HOST = process.env.HOST || '0.0.0.0';

Log.setLevel(Log.Level.ERROR);

const app = express();
app.disable('x-powered-by');

// ---------------------------------------------------------------------------
// YouTube InnerTube client & caches
// ---------------------------------------------------------------------------
let ytPromise = null;
async function getYT() {
  if (!ytPromise) {
    ytPromise = Innertube.create({
      retrieve_player: false,
      lang: 'en',
      location: 'IN',
    }).catch((err) => {
      ytPromise = null;
      throw err;
    });
  }
  return ytPromise;
}

const STREAM_CACHE_TTL_MS = 2 * 60 * 60 * 1000; // 2 hours
const FEED_CACHE_TTL_MS = 10 * 60 * 1000; // 10 minutes
const VIDEO_META_TTL_MS = 15 * 60 * 1000; // 15 minutes
const streamCache = new Map(); // videoId -> { expiresAt, formats: Map<itag, formatObj>, meta }
const feedCache = new Map();   // key -> { expiresAt, data }
const videoMetaCache = new Map(); // videoId -> { expiresAt, data }

const VIDEO_ID_RE = /^[a-zA-Z0-9_-]{11}$/;

function isValidVideoId(id) {
  return typeof id === 'string' && VIDEO_ID_RE.test(id);
}

function getLocalIPs() {
  const nets = os.networkInterfaces();
  const ips = [];
  for (const name of Object.keys(nets)) {
    for (const net of nets[name] || []) {
      const family = typeof net.family === 'string' ? net.family : `IPv${net.family}`;
      if (family === 'IPv4' && !net.internal) {
        ips.push({ name, address: net.address });
      }
    }
  }
  return ips;
}

function bestThumb(thumbs, fallbackId) {
  if (Array.isArray(thumbs) && thumbs.length > 0) {
    const sorted = [...thumbs].filter((t) => t?.url).sort((a, b) => (b.width || 0) - (a.width || 0));
    if (sorted[0]?.url) {
      return sorted[0].url.startsWith('//') ? `https:${sorted[0].url}` : sorted[0].url;
    }
  }
  if (fallbackId) {
    return `https://i.ytimg.com/vi/${fallbackId}/hqdefault.jpg`;
  }
  return '';
}

function textOf(val) {
  if (!val) return '';
  if (typeof val === 'string') return val;
  if (typeof val.text === 'string') return val.text;
  if (typeof val.toString === 'function') {
    const s = val.toString();
    return s === '[object Object]' ? '' : s;
  }
  return '';
}

function formatCompactCount(n) {
  const num = Number(n);
  if (!Number.isFinite(num) || num <= 0) return '';
  if (num >= 1_000_000_000) return `${(num / 1_000_000_000).toFixed(1).replace(/\.0$/, '')}B`;
  if (num >= 1_000_000) return `${(num / 1_000_000).toFixed(1).replace(/\.0$/, '')}M`;
  if (num >= 1_000) return `${(num / 1_000).toFixed(1).replace(/\.0$/, '')}K`;
  return String(num);
}

function formatDurationSec(sec) {
  const s = Math.max(0, Math.floor(Number(sec) || 0));
  if (!s) return '';
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const r = s % 60;
  if (h > 0) return `${h}:${String(m).padStart(2, '0')}:${String(r).padStart(2, '0')}`;
  return `${m}:${String(r).padStart(2, '0')}`;
}

function normalizeVideoItem(item) {
  if (!item) return null;

  // Classic Video / CompactVideo node
  if (item.id && (item.type === 'Video' || item.type === 'CompactVideo' || item.type === 'PlaylistVideo' || item.type === 'GridVideo')) {
    const id = item.id;
    if (!isValidVideoId(id)) return null;
    const isLive = Boolean(item.is_live || item.badges?.some?.((b) => /live/i.test(textOf(b?.label || b))));
    return {
      id,
      title: textOf(item.title),
      author: textOf(item.author?.name || item.author),
      authorId: item.author?.id || '',
      avatar: bestThumb(item.author?.thumbnails),
      duration: isLive ? 'LIVE' : textOf(item.duration?.text || item.duration) || formatDurationSec(item.duration?.seconds),
      durationSec: Number(item.duration?.seconds) || 0,
      views: textOf(item.short_view_count || item.view_count),
      published: textOf(item.published),
      thumbnail: bestThumb(item.thumbnails, id),
      isLive,
    };
  }

  // Newer LockupView node (used heavily in watch_next_feed)
  if (item.type === 'LockupView' && item.content_id && isValidVideoId(item.content_id)) {
    const id = item.content_id;
    const rows = item.metadata?.metadata?.metadata_rows || [];
    const authorParts = rows[0]?.metadata_parts?.map((p) => textOf(p?.text)).filter(Boolean) || [];
    const metaParts = rows[1]?.metadata_parts?.map((p) => textOf(p?.text)).filter(Boolean) || [];
    const thumbs = item.content_image?.image || item.content_image?.primary_thumbnail?.image || [];
    const avatarThumbs = item.metadata?.image?.avatar?.image || [];
    let duration = '';
    const overlays = item.content_image?.overlays || [];
    for (const ov of overlays) {
      const badges = ov?.badges || [];
      for (const b of badges) {
        const t = textOf(b?.text);
        if (t && (/^\d+:\d+/.test(t) || /live/i.test(t))) {
          duration = t;
          break;
        }
      }
      if (duration) break;
    }
    const isLive = /live/i.test(duration);
    return {
      id,
      title: textOf(item.metadata?.title),
      author: authorParts.join(' '),
      authorId: '',
      avatar: bestThumb(avatarThumbs),
      duration,
      durationSec: 0,
      views: metaParts[0] ? (metaParts[0].toLowerCase().includes('view') ? metaParts[0] : `${metaParts[0]} views`) : '',
      published: metaParts[1] || '',
      thumbnail: bestThumb(thumbs, id),
      isLive,
    };
  }

  return null;
}

function isAllowedStreamUrl(rawUrl) {
  try {
    const u = new URL(rawUrl);
    return u.protocol === 'https:' && u.hostname.endsWith('.googlevideo.com');
  } catch {
    return false;
  }
}

async function resolveIosStreams(videoId, forceRefresh = false) {
  const cached = streamCache.get(videoId);
  if (!forceRefresh && cached && cached.expiresAt > Date.now()) {
    return cached;
  }

  const yt = await getYT();
  const info = await yt.getBasicInfo(videoId, { client: 'VISIONOS' });
  const status = info.playability_status?.status || 'UNKNOWN';
  const reason = info.playability_status?.reason || '';
  const sd = info.streaming_data || {};
  const adaptive = Array.isArray(sd.adaptive_formats) ? sd.adaptive_formats : [];
  const muxed = Array.isArray(sd.formats) ? sd.formats : [];

  const formatsMap = new Map();
  const audioTracks = [];
  const videoTracks = [];
  const muxedTracks = [];

  for (const f of [...adaptive, ...muxed]) {
    if (!f?.url || !Number.isInteger(f.itag)) continue;
    if (!isAllowedStreamUrl(f.url)) continue;

    formatsMap.set(f.itag, {
      itag: f.itag,
      url: f.url,
      mimeType: f.mime_type || 'application/octet-stream',
      contentLength: Number(f.content_length) || 0,
      bitrate: Number(f.bitrate) || 0,
      height: Number(f.height) || 0,
      width: Number(f.width) || 0,
      fps: Number(f.fps) || 0,
      qualityLabel: f.quality_label || '',
      hasAudio: Boolean(f.has_audio),
      hasVideo: Boolean(f.has_video),
    });
  }

  for (const f of formatsMap.values()) {
    const baseMime = f.mimeType.split(';')[0];
    const codecs = (f.mimeType.match(/codecs="([^"]+)"/) || [])[1] || '';

    if (f.hasAudio && !f.hasVideo) {
      audioTracks.push({
        itag: f.itag,
        mimeType: baseMime,
        fullMime: f.mimeType,
        codecs,
        bitrate: f.bitrate,
        kbps: Math.round(f.bitrate / 1000),
        sizeBytes: f.contentLength,
        label: f.bitrate >= 100_000 ? `High (${Math.round(f.bitrate / 1000)} kbps)` : `Data Saver (${Math.round(f.bitrate / 1000)} kbps)`,
        streamUrl: `/api/stream?v=${encodeURIComponent(videoId)}&itag=${f.itag}`,
      });
    } else if (f.hasVideo && !f.hasAudio) {
      const isH264 = codecs.startsWith('avc1');
      const isVP9 = codecs.startsWith('vp9') || codecs.startsWith('vp09');
      const isAV1 = codecs.startsWith('av01');
      videoTracks.push({
        itag: f.itag,
        mimeType: baseMime,
        fullMime: f.mimeType,
        codecs,
        codecRank: isH264 ? 3 : isVP9 ? 2 : isAV1 ? 1 : 0,
        height: f.height,
        width: f.width,
        fps: f.fps,
        bitrate: f.bitrate,
        sizeBytes: f.contentLength,
        qualityLabel: f.qualityLabel || `${f.height}p`,
        streamUrl: `/api/stream?v=${encodeURIComponent(videoId)}&itag=${f.itag}`,
      });
    } else if (f.hasVideo && f.hasAudio) {
      muxedTracks.push({
        itag: f.itag,
        mimeType: baseMime,
        height: f.height,
        qualityLabel: f.qualityLabel || `${f.height}p`,
        streamUrl: `/api/stream?v=${encodeURIComponent(videoId)}&itag=${f.itag}`,
      });
    }
  }

  // Sort audio tracks: highest bitrate first, preferring mp4/aac for universal mobile support
  audioTracks.sort((a, b) => {
    const aMp4 = a.mimeType === 'audio/mp4' ? 1 : 0;
    const bMp4 = b.mimeType === 'audio/mp4' ? 1 : 0;
    if (b.kbps !== a.kbps) return b.kbps - a.kbps;
    return bMp4 - aMp4;
  });

  // Deduplicate video tracks by height (+60fps preference), preferring H.264 for universal phone playback
  const bestByLabel = new Map();
  for (const v of videoTracks) {
    if (!v.height) continue;
    const key = v.qualityLabel;
    const prev = bestByLabel.get(key);
    if (!prev) {
      bestByLabel.set(key, v);
      continue;
    }
    if (v.codecRank > prev.codecRank) {
      bestByLabel.set(key, v);
    } else if (v.codecRank === prev.codecRank && v.bitrate > prev.bitrate) {
      bestByLabel.set(key, v);
    }
  }

  const dedupedVideo = [...bestByLabel.values()].sort((a, b) => {
    if (b.height !== a.height) return b.height - a.height;
    return b.fps - a.fps;
  });

  const entry = {
    expiresAt: Date.now() + STREAM_CACHE_TTL_MS,
    status,
    reason,
    formats: formatsMap,
    audioTracks,
    videoTracks: dedupedVideo,
    muxedTracks,
    isLive: Boolean(info.basic_info?.is_live),
    directPlayable: audioTracks.length > 0,
  };

  // Prevent unbounded cache growth
  if (streamCache.size > 150) {
    const oldestKey = streamCache.keys().next().value;
    streamCache.delete(oldestKey);
  }
  streamCache.set(videoId, entry);
  return entry;
}

// ---------------------------------------------------------------------------
// Category query mapping for rich anonymous home feed
// ---------------------------------------------------------------------------
const CATEGORY_QUERIES = {
  All: 'trending music videos india 2026',
  Music: 'top hindi bengali hit songs official video',
  Bengali: 'best bengali songs latest hits',
  'Arijit Singh': 'arijit singh best songs jukebox official',
  'Hindi Hits': 'bollywood superhit songs 2025 2026',
  'Lo-Fi': 'hindi bengali lofi chill beats playlist',
  'DJ Remix': 'bengali hindi dj remix party songs',
  Gaming: 'gaming india live gameplay highlights',
  Podcasts: 'best indian podcast hindi bengali',
  Tech: 'latest smartphone tech review india',
  Comedy: 'indian comedy standup funny video',
  Sports: 'cricket highlights india match',
};

// ---------------------------------------------------------------------------
// API Routes
// ---------------------------------------------------------------------------
app.get('/api/info', (req, res) => {
  const ips = getLocalIPs();
  const port = PORT;
  const primary = ips[0]?.address || 'localhost';
  res.json({
    name: 'JIT TUBE',
    version: '1.0.0',
    port,
    primaryUrl: `http://${primary}:${port}`,
    urls: ips.map((i) => ({ name: i.name, url: `http://${i.address}:${port}` })),
    categories: Object.keys(CATEGORY_QUERIES),
  });
});

app.get('/api/qr', async (req, res) => {
  try {
    const ips = getLocalIPs();
    const target = typeof req.query.url === 'string' && req.query.url.startsWith('http://')
      ? req.query.url
      : `http://${ips[0]?.address || 'localhost'}:${PORT}`;
    const svg = await QRCode.toString(target, {
      type: 'svg',
      margin: 1,
      width: 220,
      color: { dark: '#0f0f0f', light: '#ffffff' },
    });
    res.setHeader('Content-Type', 'image/svg+xml');
    res.setHeader('Cache-Control', 'no-store');
    res.send(svg);
  } catch (err) {
    res.status(500).send('QR error');
  }
});

app.get('/api/home', async (req, res) => {
  try {
    const category = typeof req.query.category === 'string' && CATEGORY_QUERIES[req.query.category]
      ? req.query.category
      : 'All';
    const cacheKey = `home:${category}`;
    const cached = feedCache.get(cacheKey);
    if (cached && cached.expiresAt > Date.now()) {
      return res.json(cached.data);
    }

    const yt = await getYT();
    const query = CATEGORY_QUERIES[category];
    const results = await yt.search(query, { type: 'video' });
    const videos = (results.videos || []).map(normalizeVideoItem).filter(Boolean);

    // Deduplicate by id
    const seen = new Set();
    const unique = videos.filter((v) => {
      if (seen.has(v.id)) return false;
      seen.add(v.id);
      return true;
    });

    const data = { category, query, videos: unique };
    feedCache.set(cacheKey, { expiresAt: Date.now() + FEED_CACHE_TTL_MS, data });
    res.json(data);
  } catch (err) {
    console.error('[API /home]', err.message);
    res.status(500).json({ error: 'Failed to load home feed', details: err.message });
  }
});

app.get('/api/search', async (req, res) => {
  try {
    const q = typeof req.query.q === 'string' ? req.query.q.trim() : '';
    if (!q) return res.json({ query: '', videos: [] });

    const yt = await getYT();
    const results = await yt.search(q, { type: 'video' });
    const videos = (results.videos || []).map(normalizeVideoItem).filter(Boolean);

    const seen = new Set();
    const unique = videos.filter((v) => {
      if (seen.has(v.id)) return false;
      seen.add(v.id);
      return true;
    });

    res.json({ query: q, videos: unique });
  } catch (err) {
    console.error('[API /search]', err.message);
    res.status(500).json({ error: 'Search failed', details: err.message });
  }
});

app.get('/api/suggest', async (req, res) => {
  try {
    const q = typeof req.query.q === 'string' ? req.query.q.trim() : '';
    if (!q || q.length < 2) return res.json({ suggestions: [] });
    const yt = await getYT();
    const suggestions = await yt.getSearchSuggestions(q);
    res.json({ suggestions: Array.isArray(suggestions) ? suggestions.slice(0, 8) : [] });
  } catch {
    res.json({ suggestions: [] });
  }
});

app.get('/api/video/:id', async (req, res) => {
  const { id } = req.params;
  if (!isValidVideoId(id)) {
    return res.status(400).json({ error: 'Invalid YouTube video ID' });
  }

  const cachedMeta = videoMetaCache.get(id);
  if (cachedMeta && cachedMeta.expiresAt > Date.now()) {
    return res.json(cachedMeta.data);
  }

  try {
    const yt = await getYT();
    const [infoResult, streamResult] = await Promise.allSettled([
      yt.getInfo(id),
      resolveIosStreams(id),
    ]);

    if (infoResult.status !== 'fulfilled') {
      throw infoResult.reason;
    }

    const info = infoResult.value;
    const bi = info.basic_info || {};
    const streams = streamResult.status === 'fulfilled'
      ? streamResult.value
      : { audioTracks: [], videoTracks: [], muxedTracks: [], directPlayable: false, status: 'ERROR', reason: streamResult.reason?.message || 'Stream unavailable', isLive: Boolean(bi.is_live) };

    const relatedRaw = info.watch_next_feed || [];
    const seen = new Set([id]);
    const related = [];
    for (const item of relatedRaw) {
      const v = normalizeVideoItem(item);
      if (v && !seen.has(v.id)) {
        seen.add(v.id);
        related.push(v);
      }
      if (related.length >= 20) break;
    }

    // Channel avatar from primary_info / secondary_info when available
    let channelAvatar = '';
    let subscribers = '';
    try {
      const sec = info.secondary_info?.owner?.author;
      if (sec) {
        channelAvatar = bestThumb(sec.thumbnails);
        subscribers = textOf(info.secondary_info?.owner?.subscriber_count);
      }
    } catch { /* ignore */ }

    const viewsCount = Number(bi.view_count) || 0;
    const likesCount = Number(bi.like_count) || 0;

    const payload = {
      id,
      title: bi.title || 'Untitled Video',
      author: bi.author || 'Unknown Channel',
      authorId: bi.channel_id || '',
      channelAvatar,
      subscribers,
      durationSec: Number(bi.duration) || 0,
      duration: formatDurationSec(bi.duration),
      viewsCount,
      views: viewsCount ? `${viewsCount.toLocaleString('en-IN')} views` : '',
      viewsShort: viewsCount ? `${formatCompactCount(viewsCount)} views` : '',
      likesCount,
      likesShort: likesCount ? formatCompactCount(likesCount) : 'Like',
      description: bi.short_description || '',
      thumbnail: bestThumb(bi.thumbnail, id),
      isLive: Boolean(bi.is_live || streams.isLive),
      playability: streams.status,
      playabilityReason: streams.reason,
      directPlayable: streams.directPlayable,
      audioTracks: streams.audioTracks,
      videoTracks: streams.videoTracks,
      embedUrl: `https://www.youtube-nocookie.com/embed/${id}?autoplay=1&rel=0&modestbranding=1`,
      related,
    };
    if (videoMetaCache.size > 100) videoMetaCache.delete(videoMetaCache.keys().next().value);
    videoMetaCache.set(id, { expiresAt: Date.now() + VIDEO_META_TTL_MS, data: payload });
    res.json(payload);
  } catch (err) {
    console.error(`[API /video/${id}]`, err.message);
    res.status(500).json({ error: 'Failed to load video info', details: err.message });
  }
});

app.get('/api/comments/:id', async (req, res) => {
  const { id } = req.params;
  if (!isValidVideoId(id)) {
    return res.status(400).json({ error: 'Invalid video ID' });
  }
  try {
    const yt = await getYT();
    const data = await yt.getComments(id);
    const comments = [];
    for (const thread of data.contents || []) {
      const c = thread?.comment;
      if (!c) continue;
      comments.push({
        id: c.comment_id || '',
        author: textOf(c.author?.name) || 'User',
        avatar: bestThumb(c.author?.thumbnails),
        text: textOf(c.content),
        likes: textOf(c.vote_count) || '',
        published: textOf(c.published_time) || '',
        isPinned: Boolean(c.is_pinned),
      });
      if (comments.length >= 25) break;
    }
    res.json({ comments });
  } catch {
    res.json({ comments: [] });
  }
});

app.get('/api/stream', async (req, res) => {
  const videoId = req.query.v;
  const itag = Number(req.query.itag);

  if (!isValidVideoId(videoId) || !Number.isInteger(itag) || itag <= 0) {
    return res.status(400).send('Invalid stream parameters');
  }

  const abortController = new AbortController();
  let clientClosed = false;
  req.on('close', () => {
    clientClosed = true;
    abortController.abort();
  });

  async function openUpstream(forceRefresh = false) {
    const entry = await resolveIosStreams(videoId, forceRefresh);
    const format = entry.formats.get(itag);
    if (!format || !isAllowedStreamUrl(format.url)) {
      return { error: 404, message: 'Format unavailable' };
    }

    const headers = {
      'User-Agent': 'com.google.ios.youtube/19.45.4 (iPhone16,2; U; CPU iOS 18_1_0 like Mac OS X)',
    };
    if (req.headers.range) {
      headers.Range = req.headers.range;
    } else if (format.contentLength > 0) {
      // Forward full range cleanly; browsers usually send Range themselves
    }

    const upstream = await fetch(format.url, {
      headers,
      signal: abortController.signal,
    });
    return { upstream, format };
  }

  try {
    let attempt = await openUpstream(false);
    if (attempt.error) {
      return res.status(attempt.error).send(attempt.message);
    }

    // Retry once if cached URL expired (403/410)
    if (attempt.upstream.status === 403 || attempt.upstream.status === 410) {
      attempt.upstream.body?.cancel?.().catch(() => {});
      attempt = await openUpstream(true);
      if (attempt.error) {
        return res.status(attempt.error).send(attempt.message);
      }
    }

    const { upstream, format } = attempt;
    if (!upstream.ok && upstream.status !== 206) {
      return res.status(upstream.status).send(`Upstream error ${upstream.status}`);
    }

    const baseMime = format.mimeType.split(';')[0];
    res.status(upstream.status);
    res.setHeader('Content-Type', upstream.headers.get('content-type') || baseMime);
    res.setHeader('Accept-Ranges', 'bytes');
    res.setHeader('Cache-Control', 'no-store');
    const contentLength = upstream.headers.get('content-length');
    const contentRange = upstream.headers.get('content-range');
    if (contentLength) res.setHeader('Content-Length', contentLength);
    if (contentRange) res.setHeader('Content-Range', contentRange);

    if (!upstream.body) {
      return res.end();
    }

    const reader = upstream.body.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done || clientClosed) break;
        const ok = res.write(value);
        if (!ok) {
          await new Promise((resolve) => {
            const onDrain = () => {
              req.off('close', onClose);
              resolve();
            };
            const onClose = () => {
              res.off('drain', onDrain);
              resolve();
            };
            res.once('drain', onDrain);
            req.once('close', onClose);
          });
        }
      }
    } finally {
      reader.releaseLock?.();
    }
    if (!clientClosed) res.end();
  } catch (err) {
    if (clientClosed || err.name === 'AbortError') return;
    console.error('[API /stream]', err.message);
    if (!res.headersSent) {
      res.status(502).send('Stream proxy error');
    } else {
      res.end();
    }
  }
});

// Static frontend files
app.use(express.static(path.join(__dirname, 'public'), {
  extensions: ['html'],
  etag: true,
}));

// SPA fallback for client routes
app.get('*', (req, res) => {
  res.sendFile(path.join(__dirname, 'public', 'index.html'));
});

app.listen(PORT, HOST, () => {
  const ips = getLocalIPs();
  console.log('');
  console.log('=======================================================');
  console.log('   ▶  JIT TUBE Server is Running!');
  console.log('=======================================================');
  console.log(`   PC Browser   :  http://localhost:${PORT}`);
  for (const ip of ips) {
    console.log(`   Phone (${ip.name}) :  http://${ip.address}:${PORT}`);
  }
  console.log('-------------------------------------------------------');
  console.log('   Open the Phone URL on your phone (same Wi-Fi),');
  console.log('   then tap "Add to Home Screen" to install JIT TUBE!');
  console.log('=======================================================');
  console.log('');
});
