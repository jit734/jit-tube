package com.jittube.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream
import java.util.concurrent.ConcurrentHashMap

object YouTubeRepository {

    val categories: List<Pair<String, String>> = listOf(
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

    private const val SEARCH_TTL_MS = 5 * 60 * 1000L
    private const val STREAM_TTL_MS = 25 * 60 * 1000L

    private data class CacheEntry<T>(val data: T, val expiresAt: Long)

    private val searchCache = ConcurrentHashMap<String, CacheEntry<List<VideoCard>>>()
    private val streamCache = ConcurrentHashMap<String, CacheEntry<VideoDetails>>()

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

            val youtube = ServiceList.YouTube
            val qh = youtube.searchQHFactory.fromQuery(query)
            val info = SearchInfo.getInfo(youtube, qh)
            val results = info.relatedItems
                .filterIsInstance<StreamInfoItem>()
                .mapNotNull { it.toCard() }
                .distinctBy { it.url }

            if (results.isNotEmpty()) {
                searchCache[key] = CacheEntry(results, System.currentTimeMillis() + SEARCH_TTL_MS)
            }
            results
        }

    suspend fun getStreamDetails(videoUrl: String, forceRefresh: Boolean = false): VideoDetails =
        withContext(Dispatchers.IO) {
            if (!forceRefresh) {
                val cached = streamCache[videoUrl]
                if (cached != null && cached.expiresAt > System.currentTimeMillis()) {
                    return@withContext cached.data
                }
            }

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
                        // Strictly prefer H.264/avc1 for fast hardware decoding & zero crash on all Android phones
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

            val details = VideoDetails(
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

            if (streamCache.size > 40) streamCache.clear()
            streamCache[videoUrl] = CacheEntry(details, System.currentTimeMillis() + STREAM_TTL_MS)
            details
        }

    fun invalidateStream(videoUrl: String) {
        streamCache.remove(videoUrl)
    }
}
