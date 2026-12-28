package com.jittube.app

import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.PlaybackParameters
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.jittube.app.data.Formatters
import com.jittube.app.data.LocalLibrary
import com.jittube.app.data.MediaStreamOption
import com.jittube.app.data.VideoCard
import com.jittube.app.data.VideoDetails
import com.jittube.app.data.YouTubeRepository
import com.jittube.app.databinding.ActivityWatchBinding
import com.jittube.app.player.PlaybackService
import com.jittube.app.player.PlayerStore
import com.jittube.app.ui.VideoAdapter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class WatchActivity : AppCompatActivity() {

    private lateinit var binding: ActivityWatchBinding
    private lateinit var library: LocalLibrary
    private lateinit var relatedAdapter: VideoAdapter
    private var currentDetails: VideoDetails? = null
    private var currentCard: VideoCard? = null
    private var isFullscreen = false
    private var descExpanded = false
    private var currentSpeed = 1.0f
    private var selectedVideoOption: MediaStreamOption? = null
    private var selectedAudioOption: MediaStreamOption? = null
    private var loadVideoJob: Job? = null

    private val playerStateListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) {
                binding.audioPlayPauseBtn.text = if (PlayerStore.isPlaying) "Pause" else "Play"
                updateModeUI()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityWatchBinding.inflate(layoutInflater)
        setContentView(binding.root)

        library = LocalLibrary(this)
        try {
            startService(Intent(this, PlaybackService::class.java))
        } catch (_: Exception) { /* ignore */ }

        relatedAdapter = VideoAdapter(compact = true) { card ->
            loadVideo(card)
        }
        binding.relatedRecycler.layoutManager = LinearLayoutManager(this)
        binding.relatedRecycler.adapter = relatedAdapter

        setupButtons()

        PlaybackService.onTrackChangedCallback = { card ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    currentCard = card
                    binding.watchTitle.text = card.title
                    binding.audioTitle.text = card.title
                    binding.audioAuthor.text = card.uploader
                    if (card.thumbnailUrl.isNotBlank()) binding.audioCover.load(card.thumbnailUrl) { crossfade(150) }
                    binding.btnLike.text = if (library.isLiked(card.url)) "Liked ✓" else "Like"
                }
            }
        }

        PlaybackService.onErrorFallbackCallback = { msg ->
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    binding.streamLoading.visibility = View.GONE
                    updateModeUI()
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                }
            }
        }

        PlayerStore.addListener(playerStateListener)
        handleIntent(intent)
    }

    override fun onDestroy() {
        loadVideoJob?.cancel()
        PlayerStore.removeListener(playerStateListener)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        attachPlayerIfReady()
        val liveDetails = PlayerStore.currentDetails
        if (liveDetails != null && liveDetails.url != currentDetails?.url) {
            currentDetails = liveDetails
            currentCard = PlayerStore.currentCard
            bindDetailsUI(liveDetails)
        }
    }

    private fun handleIntent(intent: Intent) {
        val reopen = intent.getBooleanExtra(EXTRA_REOPEN_ONLY, false)
        if (reopen && PlayerStore.currentDetails != null) {
            currentDetails = PlayerStore.currentDetails
            currentCard = PlayerStore.currentCard
            bindDetailsUI(currentDetails!!)
            attachPlayerIfReady()
            return
        }

        val url = intent.dataString ?: intent.getStringExtra(EXTRA_URL) ?: return
        val card = VideoCard(
            url = url,
            title = intent.getStringExtra(EXTRA_TITLE) ?: "Loading...",
            uploader = intent.getStringExtra(EXTRA_UPLOADER) ?: "",
            thumbnailUrl = intent.getStringExtra(EXTRA_THUMB) ?: "",
            avatarUrl = intent.getStringExtra(EXTRA_AVATAR) ?: "",
            durationSec = intent.getLongExtra(EXTRA_DURATION, 0L),
            views = intent.getLongExtra(EXTRA_VIEWS, 0L),
            publishedText = intent.getStringExtra(EXTRA_PUBLISHED) ?: ""
        )
        loadVideo(card)
    }

    private fun setupButtons() {
        binding.backBtn.setOnClickListener {
            if (isFullscreen) toggleFullscreen() else finish()
        }
        binding.fullscreenBtn.setOnClickListener { toggleFullscreen() }

        binding.audioPlayPauseBtn.setOnClickListener {
            val exo = PlaybackService.instance?.getExoPlayer() ?: return@setOnClickListener
            if (exo.isPlaying) exo.pause() else exo.play()
        }
        binding.audioPrevBtn.setOnClickListener { PlaybackService.instance?.playPrevInQueue() }
        binding.audioNextBtn.setOnClickListener { PlaybackService.instance?.playNextInQueue() }

        binding.btnPrev.setOnClickListener { PlaybackService.instance?.playPrevInQueue() }
        binding.btnNext.setOnClickListener { PlaybackService.instance?.playNextInQueue() }

        binding.btnShuffle.setOnClickListener {
            PlayerStore.shuffle = !PlayerStore.shuffle
            updateQueueButtons()
            Toast.makeText(this, if (PlayerStore.shuffle) "Shuffle ON" else "Shuffle OFF", Toast.LENGTH_SHORT).show()
        }

        binding.btnRepeat.setOnClickListener {
            PlayerStore.repeatMode = (PlayerStore.repeatMode + 1) % 3
            updateQueueButtons()
            val label = when (PlayerStore.repeatMode) {
                1 -> "Repeat All"
                2 -> "Repeat One"
                else -> "Repeat Off"
            }
            Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
        }

        binding.btnAudioMode.setOnClickListener {
            val details = currentDetails ?: return@setOnClickListener
            val nextAudioOnly = !PlayerStore.audioOnly
            PlayerStore.audioOnly = nextAudioOnly
            library.setDefaultAudioOnly(nextAudioOnly)
            val pos = PlaybackService.instance?.getExoPlayer()?.currentPosition ?: 0L
            startPlayback(details, nextAudioOnly, pos)
            updateModeUI()
            Toast.makeText(
                this,
                if (nextAudioOnly) "Audio-Only ON • Screen off / background ready" else "Video Mode ON",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.btnQuality.setOnClickListener { showQualityDialog() }

        binding.btnLike.setOnClickListener {
            val card = currentCard ?: return@setOnClickListener
            val liked = library.toggleLike(card)
            binding.btnLike.text = if (liked) "Liked ✓" else "Like"
            Toast.makeText(this, if (liked) "Saved to Liked" else "Removed from Liked", Toast.LENGTH_SHORT).show()
        }

        binding.btnSpeed.setOnClickListener {
            val speeds = listOf(0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)
            val idx = speeds.indexOf(currentSpeed)
            currentSpeed = speeds[(idx + 1) % speeds.size]
            PlaybackService.instance?.getExoPlayer()?.playbackParameters = PlaybackParameters(currentSpeed)
            binding.btnSpeed.text = "${currentSpeed}x"
        }

        binding.btnBgPlay.setOnClickListener {
            val hasPip = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
            if (!PlayerStore.audioOnly && hasPip && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                try {
                    val params = PictureInPictureParams.Builder()
                        .setAspectRatio(Rational(16, 9))
                        .build()
                    enterPictureInPictureMode(params)
                } catch (_: Exception) {
                    moveTaskToBack(true)
                }
            } else {
                Toast.makeText(this, "Playing in background! Control from notification.", Toast.LENGTH_SHORT).show()
                moveTaskToBack(true)
            }
        }

        binding.btnShare.setOnClickListener {
            val d = currentDetails ?: return@setOnClickListener
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "${d.title}\n${d.url}")
            }
            startActivity(Intent.createChooser(send, "Share video"))
        }

        binding.descCard.setOnClickListener {
            descExpanded = !descExpanded
            binding.descText.maxLines = if (descExpanded) 200 else 3
        }

        updateQueueButtons()
    }

    private fun updateQueueButtons() {
        binding.btnShuffle.text = if (PlayerStore.shuffle) "Shuffle: On" else "Shuffle: Off"
        binding.btnRepeat.text = when (PlayerStore.repeatMode) {
            1 -> "Repeat: All"
            2 -> "Repeat: 1"
            else -> "Repeat: Off"
        }
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        if (isFullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            binding.watchScroll.visibility = View.GONE
            binding.playerFrame.layoutParams = binding.playerFrame.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
            binding.playerContainer.layoutParams = binding.playerContainer.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.MATCH_PARENT
            }
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            binding.watchScroll.visibility = View.VISIBLE
            binding.playerFrame.layoutParams = binding.playerFrame.layoutParams.apply {
                width = 0
                height = 0
            }
            binding.playerContainer.layoutParams = binding.playerContainer.layoutParams.apply {
                width = ViewGroup.LayoutParams.MATCH_PARENT
                height = ViewGroup.LayoutParams.WRAP_CONTENT
            }
        }
    }

    private fun loadVideo(card: VideoCard) {
        loadVideoJob?.cancel()
        currentCard = card
        PlayerStore.currentCard = card
        binding.watchTitle.text = card.title
        binding.audioTitle.text = card.title
        binding.audioAuthor.text = card.uploader
        if (card.thumbnailUrl.isNotBlank()) binding.audioCover.load(card.thumbnailUrl) { crossfade(150) }
        binding.streamLoading.visibility = View.VISIBLE

        loadVideoJob = lifecycleScope.launch {
            try {
                val details = YouTubeRepository.getStreamDetails(card.url)
                if (isFinishing || isDestroyed) return@launch
                currentDetails = details
                PlayerStore.currentDetails = details

                val updatedCard = card.copy(
                    title = details.title,
                    uploader = details.uploader,
                    thumbnailUrl = details.thumbnailUrl.ifBlank { card.thumbnailUrl },
                    avatarUrl = details.uploaderAvatar.ifBlank { card.avatarUrl },
                    durationSec = details.durationSec,
                    views = details.views,
                    publishedText = details.publishedText
                )
                currentCard = updatedCard
                PlayerStore.currentCard = updatedCard
                PlayerStore.setQueueWithCurrent(updatedCard, details.related)
                library.addHistory(updatedCard)

                selectedAudioOption = details.audioStreams.firstOrNull()
                // Use native HLS (null videoStream) by default when available:
                // instant start, adaptive 144p-4K, ZERO HTTP 403, perfect A/V sync!
                selectedVideoOption = if (details.hlsUrl.isNotBlank()) null else pickBestVideo(details, PlayerStore.selectedVideoHeight)

                bindDetailsUI(details)
                waitAndStartPlayback(details, PlayerStore.audioOnly, 0L)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (!isFinishing && !isDestroyed) {
                    binding.streamLoading.visibility = View.GONE
                    Toast.makeText(this@WatchActivity, "Failed to load: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private suspend fun waitAndStartPlayback(details: VideoDetails, audioOnly: Boolean, posMs: Long) {
        repeat(25) {
            if (PlaybackService.instance != null) {
                startPlayback(details, audioOnly, posMs)
                return
            }
            delay(80)
        }
        binding.streamLoading.visibility = View.GONE
    }

    private fun startPlayback(details: VideoDetails, audioOnly: Boolean, startPosMs: Long) {
        val svc = PlaybackService.instance ?: return
        binding.streamLoading.visibility = View.GONE
        svc.playDetails(
            details = details,
            audioOnly = audioOnly,
            videoStream = if (audioOnly) null else selectedVideoOption,
            audioStream = selectedAudioOption,
            startPositionMs = startPosMs
        )
        attachPlayerIfReady()
        updateModeUI()
    }

    private fun attachPlayerIfReady() {
        val exo = PlaybackService.instance?.getExoPlayer()
        if (exo != null && binding.playerView.player !== exo) {
            binding.playerView.player = exo
        }
    }

    private fun pickBestVideo(details: VideoDetails, targetHeight: Int): MediaStreamOption? {
        val adaptive = details.videoOnlyStreams
        if (adaptive.isNotEmpty()) {
            return adaptive.firstOrNull { it.height == targetHeight }
                ?: adaptive.firstOrNull { it.height <= targetHeight }
                ?: adaptive.last()
        }
        return details.muxedStreams.firstOrNull()
    }

    private fun bindDetailsUI(details: VideoDetails) {
        binding.watchTitle.text = details.title
        binding.watchStats.text = Formatters.videoSubtitle(details.uploader, details.views, details.publishedText, details.isLive)
        binding.descText.text = details.description.ifBlank { "No description available." }
        binding.audioTitle.text = details.title
        binding.audioAuthor.text = details.uploader
        if (details.thumbnailUrl.isNotBlank()) binding.audioCover.load(details.thumbnailUrl) { crossfade(150) }
        binding.btnLike.text = if (library.isLiked(details.url)) "Liked ✓" else "Like"
        val upcoming = if (details.related.isNotEmpty()) {
            details.related
        } else {
            PlayerStore.queue.filter { it.url != details.url }
        }
        relatedAdapter.submitList(upcoming)
        updateModeUI()
        updateQueueButtons()
    }

    private fun updateModeUI() {
        val isAudio = PlayerStore.audioOnly
        binding.audioStage.visibility = if (isAudio) View.VISIBLE else View.GONE
        binding.audioPlayPauseBtn.text = if (PlayerStore.isPlaying) "Pause" else "Play"
        binding.btnAudioMode.text = if (isAudio) "Video Mode" else "Audio Only"
        val qText = if (isAudio) {
            "Audio ${selectedAudioOption?.bitrateKbps ?: 128}k"
        } else {
            selectedVideoOption?.label ?: if (currentDetails?.hlsUrl?.isNotBlank() == true) "Auto HD" else "Auto"
        }
        binding.btnQuality.text = qText
        binding.audioBadge.text = "AUDIO ONLY • ${selectedAudioOption?.bitrateKbps ?: 128} KBPS • BACKGROUND ON"
    }

    private fun showQualityDialog() {
        val details = currentDetails ?: return
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        val videoChoices = if (details.videoOnlyStreams.isNotEmpty()) details.videoOnlyStreams else details.muxedStreams
        for (v in videoChoices) {
            labels.add("Video • ${v.label}")
            actions.add {
                PlayerStore.audioOnly = false
                PlayerStore.selectedVideoHeight = v.height
                selectedVideoOption = v
                val pos = PlaybackService.instance?.getExoPlayer()?.currentPosition ?: 0L
                startPlayback(details, audioOnly = false, startPosMs = pos)
            }
        }
        for (a in details.audioStreams) {
            labels.add("Audio Only • ${a.label}")
            actions.add {
                PlayerStore.audioOnly = true
                selectedAudioOption = a
                val pos = PlaybackService.instance?.getExoPlayer()?.currentPosition ?: 0L
                startPlayback(details, audioOnly = true, startPosMs = pos)
            }
        }

        if (labels.isEmpty()) {
            Toast.makeText(this, "No alternate qualities available", Toast.LENGTH_SHORT).show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("Select Quality")
            .setItems(labels.toTypedArray()) { _, which ->
                actions[which]()
            }
            .show()
    }

    companion object {
        const val EXTRA_URL = "extra_url"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_UPLOADER = "extra_uploader"
        const val EXTRA_THUMB = "extra_thumb"
        const val EXTRA_AVATAR = "extra_avatar"
        const val EXTRA_DURATION = "extra_duration"
        const val EXTRA_VIEWS = "extra_views"
        const val EXTRA_PUBLISHED = "extra_published"
        const val EXTRA_REOPEN_ONLY = "extra_reopen_only"
    }
}
