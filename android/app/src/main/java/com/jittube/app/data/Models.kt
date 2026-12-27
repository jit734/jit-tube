package com.jittube.app.data

data class VideoCard(
    val url: String,
    val title: String,
    val uploader: String,
    val thumbnailUrl: String,
    val avatarUrl: String,
    val durationSec: Long,
    val views: Long,
    val publishedText: String,
    val isLive: Boolean = false
)

data class MediaStreamOption(
    val label: String,
    val url: String,
    val height: Int = 0,
    val bitrateKbps: Int = 0,
    val mimeType: String = "",
    val isVideoOnly: Boolean = false,
    val isAudioOnly: Boolean = false
)

data class VideoDetails(
    val url: String,
    val title: String,
    val uploader: String,
    val uploaderAvatar: String,
    val thumbnailUrl: String,
    val description: String,
    val views: Long,
    val likes: Long,
    val durationSec: Long,
    val publishedText: String,
    val isLive: Boolean,
    val hlsUrl: String,
    val audioStreams: List<MediaStreamOption>,
    val videoOnlyStreams: List<MediaStreamOption>,
    val muxedStreams: List<MediaStreamOption>,
    val related: List<VideoCard>
)

object Formatters {
    fun duration(seconds: Long): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) {
            String.format("%d:%02d:%02d", h, m, s)
        } else {
            String.format("%d:%02d", m, s)
        }
    }

    fun compactCount(n: Long): String {
        if (n <= 0) return ""
        return when {
            n >= 1_000_000_000L -> String.format("%.1fB", n / 1_000_000_000.0).replace(".0", "")
            n >= 1_000_000L -> String.format("%.1fM", n / 1_000_000.0).replace(".0", "")
            n >= 1_000L -> String.format("%.1fK", n / 1_000.0).replace(".0", "")
            else -> n.toString()
        }
    }

    fun videoSubtitle(uploader: String, views: Long, published: String, isLive: Boolean): String {
        val parts = mutableListOf<String>()
        if (uploader.isNotBlank()) parts.add(uploader)
        if (isLive) {
            parts.add("LIVE")
        } else {
            val v = compactCount(views)
            if (v.isNotBlank()) parts.add("$v views")
            if (published.isNotBlank()) parts.add(published)
        }
        return parts.joinToString(" • ")
    }
}
