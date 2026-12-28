package com.jittube.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object YouTubeRepository {

    private const val REMOTE_CONFIG_URL =
        "https://raw.githubusercontent.com/jit734/jit-tube/main/app-config.json"

    @Volatile
    var categories: List<Pair<String, String>> = listOf(
        "All" to "trending music videos india 2026",
        "Music" to "top hindi bengali hit songs official video",
        "Bengali" to "best bengali songs latest hits",
        "Arijit Singh" to "arijit singh best songs jukebox official",
        "Hindi Hits" to "bollywood superhit songs 2025 2026",
        "Lo-Fi" to "hindi bengali lofi chill beats playlist",
        "DJ Remix" to "bengali hindi dj remix party songs",
        "Gaming" to "gaming india gameplay highlights",
        "Podcasts" to "best indian podcast hindi bengali",
        "Tech" to "latest smartphone tech review india",
        "Comedy" to "indian comedy standup funny video",
        "Sports" to "cricket highlights india match"
    )

    @Volatile var announcement: String = ""
    @Volatile var clientName: String = "VISIONOS"
    @Volatile var clientVersion: String = "1.02"
    @Volatile var clientUserAgent: String = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    @Volatile var clientDeviceModel: String = "RealityDevice17,1"
    @Volatile var clientOsName: String = "visionOS"
    @Volatile var clientOsVersion: String = "26.5.23O471"
    @Volatile private var cachedVisitorData: String = ""
    @Volatile private var visitorDataExpiresAt: Long = 0L

    private const val SEARCH_TTL_MS = 8 * 60 * 1000L
    private const val STREAM_TTL_MS = 25 * 60 * 1000L

    private data class CacheEntry<T>(val data: T, val expiresAt: Long)

    private val searchCache = ConcurrentHashMap<String, CacheEntry<List<VideoCard>>>()
    private val streamCache = ConcurrentHashMap<String, CacheEntry<VideoDetails>>()
    private val inFlight = ConcurrentHashMap<String, Deferred<VideoDetails>>()
    private val prefetchScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val VIDEO_ID_PATTERN = Pattern.compile("(?:v=|youtu\\.be/|shorts/|embed/)([a-zA-Z0-9_-]{11})")

    fun extractVideoId(url: String): String? {
        val m = VIDEO_ID_PATTERN.matcher(url)
        return if (m.find()) m.group(1) else null
    }

    /**
     * Fetches live app-config.json from GitHub so categories, feed queries,
     * announcement banner, and InnerTube client versions update ONLINE
     * WITHOUT reinstalling a new APK!
     */
    suspend fun refreshRemoteConfig(): Boolean = withContext(Dispatchers.IO) {
        try {
            val req = Request.Builder()
                .url("$REMOTE_CONFIG_URL?t=${System.currentTimeMillis() / 60000}")
                .header("Cache-Control", "no-cache")
                .build()
            OkHttpDownloader.getInstance().client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@withContext false
                val text = res.body?.string() ?: return@withContext false
                val json = JSONObject(text)

                announcement = json.optString("announcement", "")

                json.optJSONObject("innertube")?.let { it ->
                    it.optString("clientName").takeIf { s -> s.isNotBlank() }?.let { clientName = it }
                    it.optString("clientVersion").takeIf { s -> s.isNotBlank() }?.let { clientVersion = it }
                    it.optString("userAgent").takeIf { s -> s.isNotBlank() }?.let { clientUserAgent = it }
                    it.optString("deviceModel").takeIf { s -> s.isNotBlank() }?.let { clientDeviceModel = it }
                    it.optString("osName").takeIf { s -> s.isNotBlank() }?.let { clientOsName = it }
                    it.optString("osVersion").takeIf { s -> s.isNotBlank() }?.let { clientOsVersion = it }
                }

                json.optJSONArray("categories")?.let { arr ->
                    val loaded = mutableListOf<Pair<String, String>>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val label = obj.optString("label").trim()
                        val query = obj.optString("query").trim()
                        if (label.isNotBlank() && query.isNotBlank()) {
                            loaded.add(label to query)
                        }
                    }
                    if (loaded.isNotEmpty()) categories = loaded
                }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun bestThumb(images: List<Image>?): String {
        if (images.isNullOrEmpty()) return ""
        return images.maxByOrNull { it.width }?.url
            ?: images.lastOrNull()?.url
            ?: ""
    }

    private fun StreamInfoItem.toCard(): VideoCard? {
        val itemUrl = this.url ?: return null
        if (itemUrl.isBlank()) return null
        return VideoCard(
            url = itemUrl,
            title = this.name?.ifBlank { "Untitled" } ?: "Untitled",
            uploader = this.uploaderName ?: "",
            thumbnailUrl = bestThumb(this.thumbnails),
            avatarUrl = bestThumb(this.uploaderAvatars),
            durationSec = this.duration.coerceAtLeast(0L),
            views = this.viewCount.coerceAtLeast(0L),
            publishedText = this.textualUploadDate ?: "",
            isLive = this.streamType == StreamType.LIVE_STREAM
        )
    }

    @Suppress("DEPRECATION")
    private fun VideoStream.safeLabel(): String {
        return try {
            this.getResolution()?.takeIf { it.isNotBlank() } ?: "${this.height}p"
        } catch (_: Exception) {
            "${this.height}p"
        }
    }

    private fun AudioStream.safeFormatName(): String {
        return try {
            this.format?.name ?: "AAC"
        } catch (_: Exception) {
            "AAC"
        }
    }

    private fun isH264Codec(v: VideoStream): Boolean {
        val codec = v.codec.orEmpty().lowercase()
        val mime = v.format?.mimeType.orEmpty().lowercase()
        return codec.startsWith("avc") || (mime.contains("mp4") && codec.isEmpty())
    }

    suspend fun search(query: String, forceRefresh: Boolean = false): List<VideoCard> =
        withContext(Dispatchers.IO) {
            val key = query.trim().lowercase()
            if (!forceRefresh) {
                val cached = searchCache[key]
                if (cached != null && cached.expiresAt > System.currentTimeMillis()) {
                    return@withContext cached.data
                }
            }

            // Fast InnerTube direct search FIRST (~300ms), fallback to NewPipeExtractor
            val fast = try {
                searchViaInnerTube(query)
            } catch (_: Throwable) {
                emptyList()
            }
            if (fast.isNotEmpty()) {
                searchCache[key] = CacheEntry(fast, System.currentTimeMillis() + SEARCH_TTL_MS)
                return@withContext fast
            }

            var lastErr: Throwable? = null
            for (attempt in 0 until 2) {
                try {
                    val youtube = ServiceList.YouTube
                    val qh = youtube.searchQHFactory.fromQuery(query)
                    val info = SearchInfo.getInfo(youtube, qh)
                    val results = info.relatedItems
                        .filterIsInstance<StreamInfoItem>()
                        .mapNotNull { it.toCard() }
                        .distinctBy { it.url }
                    if (results.isNotEmpty()) {
                        searchCache[key] = CacheEntry(results, System.currentTimeMillis() + SEARCH_TTL_MS)
                        return@withContext results
                    }
                } catch (e: Throwable) {
                    lastErr = e
                    delay(400L * (attempt + 1))
                }
            }
            if (lastErr != null) throw lastErr
            emptyList()
        }

    private fun searchViaInnerTube(query: String): List<VideoCard> {
        val body = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB")
                    put("clientVersion", "2.20250301.00.00")
                    put("hl", "en")
                    put("gl", "IN")
                })
            })
            put("query", query)
        }.toString().toRequestBody("application/json".toMediaType())

        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(body)
            .header("Content-Type", "application/json")
            .build()

        OkHttpDownloader.getInstance().client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return emptyList()
            val root = JSONObject(res.body?.string() ?: return emptyList())
            val sections = root.optJSONObject("contents")
                ?.optJSONObject("twoColumnSearchResultsRenderer")
                ?.optJSONObject("primaryContents")
                ?.optJSONObject("sectionListRenderer")
                ?.optJSONArray("contents") ?: return emptyList()

            val out = mutableListOf<VideoCard>()
            val seen = HashSet<String>()
            for (s in 0 until sections.length()) {
                val items = sections.optJSONObject(s)
                    ?.optJSONObject("itemSectionRenderer")
                    ?.optJSONArray("contents") ?: continue
                for (i in 0 until items.length()) {
                    val v = items.optJSONObject(i)?.optJSONObject("videoRenderer") ?: continue
                    val id = v.optString("videoId")
                    if (id.length != 11 || !seen.add(id)) continue

                    val title = v.optJSONObject("title")?.optJSONArray("runs")
                        ?.optJSONObject(0)?.optString("text") ?: "Untitled"
                    val author = v.optJSONObject("ownerText")?.optJSONArray("runs")
                        ?.optJSONObject(0)?.optString("text") ?: ""
                    val durText = v.optJSONObject("lengthText")?.optString("simpleText") ?: ""
                    val durSec = parseDuration(durText)
                    val viewsText = v.optJSONObject("shortViewCountText")?.optString("simpleText") ?: ""
                    val views = parseCompactViews(viewsText)
                    val published = v.optJSONObject("publishedTimeText")?.optString("simpleText") ?: ""
                    val thumbs = v.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
                    var thumb = if (thumbs != null && thumbs.length() > 0) {
                        thumbs.optJSONObject(thumbs.length() - 1)?.optString("url") ?: ""
                    } else ""
                    if (thumb.startsWith("//")) thumb = "https:$thumb"
                    if (thumb.isBlank()) thumb = "https://i.ytimg.com/vi/$id/hqdefault.jpg"

                    val avatarArr = v.optJSONObject("channelThumbnailSupportedRenderers")
                        ?.optJSONObject("channelThumbnailWithLinkRenderer")
                        ?.optJSONObject("thumbnail")
                        ?.optJSONArray("thumbnails")
                    val avatar = if (avatarArr != null && avatarArr.length() > 0) {
                        avatarArr.optJSONObject(0)?.optString("url") ?: ""
                    } else ""

                    out.add(
                        VideoCard(
                            url = "https://www.youtube.com/watch?v=$id",
                            title = title,
                            uploader = author,
                            thumbnailUrl = thumb,
                            avatarUrl = avatar,
                            durationSec = durSec,
                            views = views,
                            publishedText = published,
                            isLive = durText.isBlank() && viewsText.contains("watching", ignoreCase = true)
                        )
                    )
                }
            }
            return out
        }
    }

    private fun parseDuration(text: String): Long {
        if (text.isBlank()) return 0L
        val parts = text.split(":").mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            1 -> parts[0]
            else -> 0L
        }
    }

    private fun parseCompactViews(text: String): Long {
        val clean = text.lowercase().replace("views", "").replace("view", "").replace(",", "").trim()
        val m = Pattern.compile("([0-9]+(?:\\.[0-9]+)?)([kmb]?)").matcher(clean)
        if (!m.find()) return 0L
        val num = m.group(1)?.toDoubleOrNull() ?: return 0L
        return when (m.group(2)) {
            "b" -> (num * 1_000_000_000).toLong()
            "m" -> (num * 1_000_000).toLong()
            "k" -> (num * 1_000).toLong()
            else -> num.toLong()
        }
    }

    /**
     * Silently prefetches stream URLs in background so tapping or auto-playing
     * starts almost INSTANTLY!
     */
    fun prefetchStream(videoUrl: String) {
        if (videoUrl.isBlank()) return
        val cached = streamCache[videoUrl]
        if (cached != null && cached.expiresAt > System.currentTimeMillis()) return
        if (inFlight.containsKey(videoUrl)) return
        prefetchScope.launch {
            try { getStreamDetails(videoUrl) } catch (_: Throwable) {}
        }
    }

    suspend fun getStreamDetails(videoUrl: String, forceRefresh: Boolean = false): VideoDetails {
        if (!forceRefresh) {
            val cached = streamCache[videoUrl]
            if (cached != null && cached.expiresAt > System.currentTimeMillis()) {
                return cached.data
            }
            inFlight[videoUrl]?.let { return it.await() }
        }

        val deferred = prefetchScope.async {
            // 1) ULTRA-FAST direct InnerTube IOS player API (~300ms!)
            val vidId = extractVideoId(videoUrl)
            if (vidId != null) {
                val fast = try {
                    fetchFastInnerTubePlayer(vidId, videoUrl)
                } catch (_: Throwable) {
                    null
                }
                if (fast != null && (fast.audioStreams.isNotEmpty() || fast.hlsUrl.isNotBlank())) {
                    cacheDetails(videoUrl, fast)
                    return@async fast
                }
            }

            // 2) Fallback: NewPipeExtractor (handles restricted/ciphered videos)
            val fallback = fetchViaNewPipe(videoUrl)
            cacheDetails(videoUrl, fallback)
            fallback
        }

        inFlight[videoUrl] = deferred
        return try {
            deferred.await()
        } finally {
            inFlight.remove(videoUrl, deferred)
        }
    }

    private fun cacheDetails(url: String, details: VideoDetails) {
        if (streamCache.size > 50) streamCache.clear()
        streamCache[url] = CacheEntry(details, System.currentTimeMillis() + STREAM_TTL_MS)
    }

    private fun fetchVisitorData(forceRefresh: Boolean = false): String {
        if (!forceRefresh && cachedVisitorData.length > 100 && visitorDataExpiresAt > System.currentTimeMillis()) {
            return cachedVisitorData
        }
        return try {
            val body = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", clientName)
                        put("clientVersion", clientVersion)
                        put("deviceMake", "Apple")
                        put("deviceModel", clientDeviceModel)
                        put("osName", clientOsName)
                        put("osVersion", clientOsVersion)
                        put("hl", "en")
                        put("gl", "IN")
                    })
                })
            }.toString().toRequestBody("application/json".toMediaType())

            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false")
                .post(body)
                .header("Content-Type", "application/json")
                .header("User-Agent", clientUserAgent)
                .build()

            OkHttpDownloader.getInstance().client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return ""
                val json = JSONObject(res.body?.string() ?: return "")
                val vd = json.optJSONObject("responseContext")?.optString("visitorData") ?: ""
                if (vd.length > 100) {
                    cachedVisitorData = vd
                    visitorDataExpiresAt = System.currentTimeMillis() + 30 * 60 * 1000L
                }
                vd
            }
        } catch (_: Throwable) {
            cachedVisitorData
        }
    }

    private fun fetchFastInnerTubePlayer(videoId: String, videoUrl: String): VideoDetails? {
        val visitorData = fetchVisitorData()
        val body = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", clientName)
                    put("clientVersion", clientVersion)
                    put("deviceMake", "Apple")
                    put("deviceModel", clientDeviceModel)
                    put("osName", clientOsName)
                    put("osVersion", clientOsVersion)
                    put("hl", "en")
                    put("gl", "IN")
                    if (visitorData.isNotBlank()) put("visitorData", visitorData)
                })
            })
            put("videoId", videoId)
        }.toString().toRequestBody("application/json".toMediaType())

        val reqBuilder = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(body)
            .header("Content-Type", "application/json")
            .header("User-Agent", clientUserAgent)
        if (visitorData.isNotBlank()) {
            reqBuilder.header("X-Goog-Visitor-Id", visitorData)
        }

        OkHttpDownloader.getInstance().client.newCall(reqBuilder.build()).execute().use { res ->
            if (!res.isSuccessful) return null
            val json = JSONObject(res.body?.string() ?: return null)
            val status = json.optJSONObject("playabilityStatus")?.optString("status") ?: ""
            if (status != "OK") return null

            val vd = json.optJSONObject("videoDetails") ?: return null
            val sd = json.optJSONObject("streamingData") ?: return null
            val adaptive = sd.optJSONArray("adaptiveFormats")
            val muxed = sd.optJSONArray("formats")
            val hlsUrl = sd.optString("hlsManifestUrl", "")

            val audioList = mutableListOf<MediaStreamOption>()
            val videoList = mutableListOf<MediaStreamOption>()
            val muxedList = mutableListOf<MediaStreamOption>()

            fun processFormat(f: JSONObject, isMuxed: Boolean) {
                val url = f.optString("url")
                val mime = f.optString("mimeType")
                if (url.isBlank() || mime.isBlank()) return
                val bitrate = f.optInt("bitrate", 0)
                val kbps = bitrate / 1000
                val height = f.optInt("height", 0)
                if (isMuxed) {
                    muxedList.add(
                        MediaStreamOption(
                            label = "${height}p (Muxed)",
                            url = url,
                            height = height,
                            bitrateKbps = kbps,
                            mimeType = mime,
                            isVideoOnly = false
                        )
                    )
                } else if (mime.startsWith("audio/mp4")) {
                    val label = if (kbps >= 100) "High ($kbps kbps AAC)" else "Data Saver ($kbps kbps)"
                    audioList.add(
                        MediaStreamOption(
                            label = label,
                            url = url,
                            bitrateKbps = kbps,
                            mimeType = mime,
                            isAudioOnly = true
                        )
                    )
                } else if (mime.startsWith("video/mp4") && height > 0) {
                    val badge = when {
                        height >= 2160 -> " 4K"
                        height >= 1440 -> " 2K"
                        height >= 720 -> " HD"
                        else -> ""
                    }
                    videoList.add(
                        MediaStreamOption(
                            label = "${height}p$badge",
                            url = url,
                            height = height,
                            bitrateKbps = kbps,
                            mimeType = mime,
                            isVideoOnly = true
                        )
                    )
                }
            }

            if (adaptive != null) {
                for (i in 0 until adaptive.length()) adaptive.optJSONObject(i)?.let { processFormat(it, false) }
            }
            if (muxed != null) {
                for (i in 0 until muxed.length()) muxed.optJSONObject(i)?.let { processFormat(it, true) }
            }

            audioList.sortWith(
                compareByDescending<MediaStreamOption> { it.mimeType.contains("mp4a.40.2", ignoreCase = true) }
                    .thenByDescending { it.bitrateKbps }
            )
            // Prefer H.264 (avc1) strictly for guaranteed hardware decoding on all Android phones
            val h264Only = videoList.filter { it.mimeType.contains("avc1", ignoreCase = true) }
            val videoPool = if (h264Only.isNotEmpty()) h264Only else videoList.filterNot { it.mimeType.contains("av01", ignoreCase = true) }.ifEmpty { videoList }
            val dedupedVideo = videoPool
                .sortedWith(
                    compareByDescending<MediaStreamOption> { it.height }
                        .thenByDescending { it.bitrateKbps }
                )
                .distinctBy { it.height }

            val thumbs = vd.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val thumb = if (thumbs != null && thumbs.length() > 0) {
                thumbs.optJSONObject(thumbs.length() - 1)?.optString("url") ?: ""
            } else "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

            return VideoDetails(
                url = videoUrl,
                title = vd.optString("title", "Untitled Video"),
                uploader = vd.optString("author", ""),
                uploaderAvatar = "",
                thumbnailUrl = thumb,
                description = vd.optString("shortDescription", ""),
                views = vd.optString("viewCount").toLongOrNull() ?: 0L,
                likes = 0L,
                durationSec = vd.optString("lengthSeconds").toLongOrNull() ?: 0L,
                publishedText = "",
                isLive = vd.optBoolean("isLiveContent", false) && hlsUrl.isNotBlank(),
                hlsUrl = hlsUrl,
                audioStreams = audioList,
                videoOnlyStreams = dedupedVideo,
                muxedStreams = muxedList.sortedByDescending { it.height },
                related = emptyList()
            )
        }
    }

    private fun fetchViaNewPipe(videoUrl: String): VideoDetails {
        val info = StreamInfo.getInfo(ServiceList.YouTube, videoUrl)

        val audioOptions = info.audioStreams
            .filter { !it.content.isNullOrBlank() }
            .sortedWith(
                compareByDescending<AudioStream> { it.averageBitrate }
                    .thenByDescending { it.format?.mimeType?.contains("mp4", ignoreCase = true) == true }
            )
            .map { a ->
                val kbps = if (a.averageBitrate > 0) a.averageBitrate else 128
                val fmt = a.safeFormatName()
                val tag = if (kbps >= 100) "High ($kbps kbps $fmt)" else "Data Saver ($kbps kbps $fmt)"
                MediaStreamOption(
                    label = tag,
                    url = a.content,
                    bitrateKbps = kbps,
                    mimeType = a.format?.mimeType ?: "audio/mp4",
                    isAudioOnly = true
                )
            }

        val videoOnlyOptions = info.videoOnlyStreams
            .filter { !it.content.isNullOrBlank() && it.height > 0 }
            .sortedWith(
                compareByDescending<VideoStream> { it.height }
                    .thenByDescending { isH264Codec(it) }
                    .thenByDescending { it.format?.mimeType?.contains("mp4", ignoreCase = true) == true }
                    .thenByDescending { it.fps }
            )
            .distinctBy { it.safeLabel() }
            .map { v ->
                val res = v.safeLabel()
                val badge = when {
                    v.height >= 2160 -> " 4K"
                    v.height >= 1440 -> " 2K"
                    v.height >= 720 -> " HD"
                    else -> ""
                }
                MediaStreamOption(
                    label = "$res$badge",
                    url = v.content,
                    height = v.height,
                    mimeType = v.format?.mimeType ?: "video/mp4",
                    isVideoOnly = true
                )
            }

        val muxedOptions = info.videoStreams
            .filter { !it.content.isNullOrBlank() }
            .sortedByDescending { it.height }
            .map { v ->
                MediaStreamOption(
                    label = "${v.safeLabel()} (Muxed)",
                    url = v.content,
                    height = v.height,
                    mimeType = v.format?.mimeType ?: "video/mp4",
                    isVideoOnly = false
                )
            }

        val related = info.relatedItems
            .filterIsInstance<StreamInfoItem>()
            .mapNotNull { it.toCard() }
            .distinctBy { it.url }

        return VideoDetails(
            url = info.url ?: videoUrl,
            title = info.name ?: "Untitled Video",
            uploader = info.uploaderName ?: "",
            uploaderAvatar = bestThumb(info.uploaderAvatars),
            thumbnailUrl = bestThumb(info.thumbnails),
            description = info.description?.content ?: "",
            views = info.viewCount.coerceAtLeast(0L),
            likes = info.likeCount.coerceAtLeast(0L),
            durationSec = info.duration.coerceAtLeast(0L),
            publishedText = info.textualUploadDate ?: "",
            isLive = info.streamType == StreamType.LIVE_STREAM,
            hlsUrl = info.hlsUrl ?: "",
            audioStreams = audioOptions,
            videoOnlyStreams = videoOnlyOptions,
            muxedStreams = muxedOptions,
            related = related
        )
    }

    fun invalidateStream(videoUrl: String) {
        streamCache.remove(videoUrl)
        visitorDataExpiresAt = 0L
    }
}
