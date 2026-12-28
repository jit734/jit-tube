package com.jittube.app.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.jittube.app.WatchActivity
import com.jittube.app.data.MediaStreamOption
import com.jittube.app.data.OkHttpDownloader
import com.jittube.app.data.VideoCard
import com.jittube.app.data.VideoDetails
import com.jittube.app.data.YouTubeRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.random.Random

object PlayerStore {
    @Volatile var currentDetails: VideoDetails? = null
    @Volatile var currentCard: VideoCard? = null
    @Volatile var audioOnly: Boolean = false
    @Volatile var selectedVideoHeight: Int = 720
    @Volatile var selectedAudioIndex: Int = 0
    @Volatile var isPlaying: Boolean = false
    @Volatile var autoplay: Boolean = true
    @Volatile var shuffle: Boolean = false
    @Volatile var repeatMode: Int = 0 // 0=off, 1=all, 2=one

    val queue: MutableList<VideoCard> = mutableListOf()
    @Volatile var queueIndex: Int = -1

    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(listener: () -> Unit) { listeners.add(listener) }
    fun removeListener(listener: () -> Unit) { listeners.remove(listener) }
    fun notifyChanged() { listeners.forEach { it() } }

    @Synchronized
    fun setQueueWithCurrent(current: VideoCard, upcoming: List<VideoCard>) {
        val existingIdx = queue.indexOfFirst { it.url == current.url }
        if (existingIdx >= 0) {
            queueIndex = existingIdx
            // Append fresh upcoming tracks not yet in queue
            val urls = queue.map { it.url }.toHashSet()
            for (u in upcoming) {
                if (urls.add(u.url)) queue.add(u)
            }
            return
        }
        queue.clear()
        queue.add(current)
        val urls = hashSetOf(current.url)
        for (u in upcoming) {
            if (urls.add(u.url)) queue.add(u)
        }
        queueIndex = 0
    }

    @Synchronized
    fun nextCard(): VideoCard? {
        if (queue.isEmpty()) return null
        if (shuffle && queue.size > 1) {
            var next = Random.nextInt(queue.size)
            if (next == queueIndex) next = (next + 1) % queue.size
            queueIndex = next
            return queue[queueIndex]
        }
        if (queueIndex + 1 < queue.size) {
            queueIndex += 1
            return queue[queueIndex]
        }
        if (repeatMode == 1) {
            queueIndex = 0
            return queue[0]
        }
        return null
    }

    @Synchronized
    fun prevCard(): VideoCard? {
        if (queue.isEmpty()) return null
        if (queueIndex > 0) {
            queueIndex -= 1
            return queue[queueIndex]
        }
        return queue.firstOrNull()
    }
}

class PlaybackService : MediaSessionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var fallbackStage: Int = 0
    private var refreshedOnce: Boolean = false

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        instance = this

        val dataSourceFactory = OkHttpDataSource.Factory(OkHttpDownloader.getInstance().client)

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(10_000, 40_000, 400, 1_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        exoPlayer.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                PlayerStore.isPlaying = isPlaying
                PlayerStore.notifyChanged()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    if (PlayerStore.repeatMode == 2) {
                        exoPlayer.seekTo(0L)
                        exoPlayer.playWhenReady = true
                        return
                    }
                    if (PlayerStore.autoplay) {
                        playNextInQueue()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlaybackError(error)
            }
        })

        val sessionActivityIntent = Intent(this, WatchActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(WatchActivity.EXTRA_REOPEN_ONLY, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        player = exoPlayer
        mediaSession = MediaSession.Builder(this, exoPlayer)
            .setSessionActivity(pendingIntent)
            .build()
    }

    private fun handlePlaybackError(error: PlaybackException) {
        val exo = player ?: return
        val details = PlayerStore.currentDetails ?: return
        val pos = exo.currentPosition.coerceAtLeast(0L)

        // Step 1: refresh expired YouTube URL once
        if (!refreshedOnce) {
            refreshedOnce = true
            serviceScope.launch {
                try {
                    YouTubeRepository.invalidateStream(details.url)
                    val fresh = YouTubeRepository.getStreamDetails(details.url, forceRefresh = true)
                    val vOpt = if (PlayerStore.audioOnly) null else fresh.videoOnlyStreams.firstOrNull { it.height <= PlayerStore.selectedVideoHeight }
                        ?: fresh.videoOnlyStreams.lastOrNull()
                    playDetails(fresh, audioOnly = PlayerStore.audioOnly, videoStream = vOpt, startPositionMs = pos, resetFallback = false)
                } catch (_: Throwable) {
                    runStaticFallback(details, pos, error)
                }
            }
            return
        }
        runStaticFallback(details, pos, error)
    }

    private fun runStaticFallback(details: VideoDetails, pos: Long, error: PlaybackException) {
        fallbackStage += 1
        when (fallbackStage) {
            1 -> {
                val muxed = details.muxedStreams.firstOrNull()
                if (muxed != null) {
                    playDetails(details, audioOnly = false, videoStream = muxed, startPositionMs = pos, resetFallback = false)
                    return
                }
                fallbackStage = 2
                val audio = details.audioStreams.firstOrNull()
                if (audio != null) {
                    PlayerStore.audioOnly = true
                    playDetails(details, audioOnly = true, audioStream = audio, startPositionMs = pos, resetFallback = false)
                    onErrorFallbackCallback?.invoke("Switched to Audio-Only for smooth playback")
                } else {
                    onErrorFallbackCallback?.invoke("Stream error: ${error.localizedMessage ?: "Skipping..."}")
                    if (PlayerStore.autoplay) playNextInQueue()
                }
            }
            2 -> {
                val audio = details.audioStreams.firstOrNull()
                if (audio != null) {
                    PlayerStore.audioOnly = true
                    playDetails(details, audioOnly = true, audioStream = audio, startPositionMs = pos, resetFallback = false)
                    onErrorFallbackCallback?.invoke("Switched to Audio-Only (${error.errorCodeName})")
                } else {
                    onErrorFallbackCallback?.invoke("Playback error (${error.errorCodeName}) — skipping")
                    if (PlayerStore.autoplay) playNextInQueue()
                }
            }
            else -> {
                onErrorFallbackCallback?.invoke("Stream failed (${error.errorCodeName}) — skipping to next")
                if (PlayerStore.autoplay) playNextInQueue()
            }
        }
    }

    fun playNextInQueue() {
        val next = PlayerStore.nextCard() ?: run {
            val rel = PlayerStore.currentDetails?.related?.firstOrNull() ?: return
            PlayerStore.setQueueWithCurrent(rel, PlayerStore.currentDetails?.related?.drop(1).orEmpty())
            rel
        }
        playCardInBackground(next)
    }

    fun playPrevInQueue() {
        val exo = player
        if (exo != null && exo.currentPosition > 4000L) {
            exo.seekTo(0L)
            return
        }
        val prev = PlayerStore.prevCard() ?: return
        playCardInBackground(prev)
    }

    fun playCardInBackground(card: VideoCard) {
        PlayerStore.currentCard = card
        PlayerStore.notifyChanged()
        onTrackChangedCallback?.invoke(card)

        serviceScope.launch {
            try {
                val details = YouTubeRepository.getStreamDetails(card.url)
                val updated = card.copy(
                    title = details.title,
                    uploader = details.uploader,
                    thumbnailUrl = details.thumbnailUrl.ifBlank { card.thumbnailUrl },
                    avatarUrl = details.uploaderAvatar.ifBlank { card.avatarUrl },
                    durationSec = details.durationSec,
                    views = details.views,
                    publishedText = details.publishedText
                )
                PlayerStore.currentCard = updated
                PlayerStore.setQueueWithCurrent(updated, details.related)
                val vOpt = if (PlayerStore.audioOnly) null else (
                    details.videoOnlyStreams.firstOrNull { it.height == PlayerStore.selectedVideoHeight }
                        ?: details.videoOnlyStreams.firstOrNull { it.height <= PlayerStore.selectedVideoHeight }
                        ?: details.videoOnlyStreams.lastOrNull()
                        ?: details.muxedStreams.firstOrNull()
                )
                playDetails(details, audioOnly = PlayerStore.audioOnly, videoStream = vOpt, startPositionMs = 0L)
            } catch (e: Throwable) {
                onErrorFallbackCallback?.invoke("Could not load ${card.title}: ${e.message}")
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val p = player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        if (instance === this) instance = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        player = null
        super.onDestroy()
    }

    fun getExoPlayer(): ExoPlayer? = player

    @OptIn(UnstableApi::class)
    fun playDetails(
        details: VideoDetails,
        audioOnly: Boolean,
        videoStream: MediaStreamOption? = null,
        audioStream: MediaStreamOption? = null,
        startPositionMs: Long = 0L,
        resetFallback: Boolean = true
    ) {
        val exo = player ?: return
        if (resetFallback) {
            fallbackStage = 0
            refreshedOnce = false
        }
        PlayerStore.currentDetails = details
        PlayerStore.audioOnly = audioOnly

        val metadata = MediaMetadata.Builder()
            .setTitle(details.title)
            .setArtist(details.uploader)
            .setArtworkUri(if (details.thumbnailUrl.isNotBlank()) Uri.parse(details.thumbnailUrl) else null)
            .build()

        val dsFactory = OkHttpDataSource.Factory(OkHttpDownloader.getInstance().client)

        val chosenAudio = audioStream
            ?: details.audioStreams.getOrNull(PlayerStore.selectedAudioIndex)
            ?: details.audioStreams.firstOrNull()

        val mediaSource: MediaSource = when {
            // In Video Mode (Auto), native HLS manifest plays 100% uncapped with instant adaptive quality & zero 403!
            !audioOnly && details.hlsUrl.isNotBlank() && videoStream == null -> {
                HlsMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(details.hlsUrl).setMediaMetadata(metadata).build())
            }
            details.isLive && details.hlsUrl.isNotBlank() -> {
                HlsMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(details.hlsUrl).setMediaMetadata(metadata).build())
            }
            audioOnly && chosenAudio != null -> {
                ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(chosenAudio.url).setMediaMetadata(metadata).build())
            }
            videoStream != null && videoStream.isVideoOnly && chosenAudio != null -> {
                val vSrc = ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(videoStream.url).setMediaMetadata(metadata).build())
                val aSrc = ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(chosenAudio.url).setMediaMetadata(metadata).build())
                MergingMediaSource(vSrc, aSrc)
            }
            videoStream != null -> {
                ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(videoStream.url).setMediaMetadata(metadata).build())
            }
            details.hlsUrl.isNotBlank() -> {
                HlsMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(details.hlsUrl).setMediaMetadata(metadata).build())
            }
            details.muxedStreams.isNotEmpty() -> {
                ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(details.muxedStreams.first().url).setMediaMetadata(metadata).build())
            }
            chosenAudio != null -> {
                ProgressiveMediaSource.Factory(dsFactory)
                    .createMediaSource(MediaItem.Builder().setUri(chosenAudio.url).setMediaMetadata(metadata).build())
            }
            else -> {
                onErrorFallbackCallback?.invoke("No playable stream found.")
                return
            }
        }

        try {
            exo.setMediaSource(mediaSource)
            if (startPositionMs > 0L) exo.seekTo(startPositionMs)
            exo.prepare()
            exo.playWhenReady = true
            PlayerStore.notifyChanged()
            // Prefetch next song in queue for instant zero-gap transitions!
            val nextIdx = PlayerStore.queueIndex + 1
            PlayerStore.queue.getOrNull(nextIdx)?.let { YouTubeRepository.prefetchStream(it.url) }
        } catch (e: Exception) {
            onErrorFallbackCallback?.invoke("Playback error: ${e.message}")
        }
    }

    companion object {
        @Volatile var instance: PlaybackService? = null
        var onTrackChangedCallback: ((VideoCard) -> Unit)? = null
        var onErrorFallbackCallback: ((String) -> Unit)? = null
    }
}
