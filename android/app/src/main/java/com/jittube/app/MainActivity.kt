package com.jittube.app

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.google.android.material.chip.Chip
import com.jittube.app.data.LocalLibrary
import com.jittube.app.data.VideoCard
import com.jittube.app.data.YouTubeRepository
import com.jittube.app.databinding.ActivityMainBinding
import com.jittube.app.player.PlaybackService
import com.jittube.app.player.PlayerStore
import com.jittube.app.ui.VideoAdapter
import com.jittube.app.update.UpdateChecker
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var library: LocalLibrary
    private lateinit var adapter: VideoAdapter
    private var currentQuery: String = YouTubeRepository.categories.first().second
    private var currentTab: Int = R.id.nav_home
    private var lastFeedResults: List<VideoCard> = emptyList()

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* optional */ }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchVoiceRecognizer()
        else Toast.makeText(this, "Microphone permission needed for voice search", Toast.LENGTH_SHORT).show()
    }

    private val voiceSearchLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotBlank()) {
                handleVoiceQuery(spoken)
            }
        }
    }

    private val playerStateListener: () -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) updateMiniPlayer()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        library = LocalLibrary(this)
        PlayerStore.audioOnly = library.getDefaultAudioOnly()
        PlayerStore.autoplay = library.getAutoplay()

        // Pre-warm PlaybackService immediately so first song tap starts INSTANTLY!
        try {
            startService(Intent(this, PlaybackService::class.java))
        } catch (_: Exception) { /* ignore */ }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        adapter = VideoAdapter(compact = false) { card ->
            // Build continuous playlist queue from current feed!
            PlayerStore.setQueueWithCurrent(card, lastFeedResults)
            openWatch(card)
        }
        binding.videoRecycler.layoutManager = LinearLayoutManager(this)
        binding.videoRecycler.adapter = adapter

        setupHeaderAndSearch()
        setupCategoryChips()
        setupBottomNav()
        setupMiniPlayer()

        binding.swipeRefresh.setOnRefreshListener {
            when (currentTab) {
                R.id.nav_liked -> showLiked()
                R.id.nav_history -> showHistory()
                else -> loadFeed(currentQuery, forceRefresh = true)
            }
        }

        updateModeChip()
        loadFeed(currentQuery)
        syncRemoteConfig()
        checkUpdateSilently()
    }

    private fun syncRemoteConfig() {
        lifecycleScope.launch {
            val updated = YouTubeRepository.refreshRemoteConfig()
            if (updated && !isFinishing && !isDestroyed) {
                setupCategoryChips()
                val msg = YouTubeRepository.announcement
                if (msg.isNotBlank()) {
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        PlayerStore.addListener(playerStateListener)
        updateModeChip()
        updateMiniPlayer()
    }

    override fun onStop() {
        PlayerStore.removeListener(playerStateListener)
        super.onStop()
    }

    private fun startVoiceSearch() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            launchVoiceRecognizer()
        } else {
            audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun launchVoiceRecognizer() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Say a song name (e.g. 'Play Kesariya')")
        }
        try {
            voiceSearchLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No voice recognition service found on this phone", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleVoiceQuery(raw: String) {
        val lower = raw.lowercase()
        val autoPlayFirst = lower.startsWith("play ") || lower.startsWith("bajao ") || lower.startsWith("chalao ")
        val query = raw
            .replaceFirst(Regex("^(play|bajao|chalao)\\s+", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { raw }

        binding.searchBar.visibility = View.VISIBLE
        binding.searchInput.setText(query)
        binding.sectionHeader.visibility = View.VISIBLE
        binding.sectionTitle.text = "Voice: $query"
        binding.sectionAction.visibility = View.GONE
        currentQuery = query
        loadFeed(query, forceRefresh = false, autoPlayTop = autoPlayFirst)
    }

    private fun checkUpdateSilently() {
        val repo = library.getUpdateRepo()
        if (!repo.contains("/")) return
        lifecycleScope.launch {
            try {
                val latest = UpdateChecker.fetchLatestUpdate(repo)
                if (latest != null && UpdateChecker.isNewerVersion(latest.versionName) && !isFinishing && !isDestroyed) {
                    UpdateChecker.showUpdateDialog(this@MainActivity, latest)
                }
            } catch (_: Throwable) { /* ignore silent failure */ }
        }
    }

    private fun checkUpdateManual(repo: String) {
        Toast.makeText(this, "Checking updates...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val latest = UpdateChecker.fetchLatestUpdate(repo)
                if (isFinishing || isDestroyed) return@launch
                if (latest != null && UpdateChecker.isNewerVersion(latest.versionName)) {
                    UpdateChecker.showUpdateDialog(this@MainActivity, latest)
                } else {
                    Toast.makeText(this@MainActivity, "JIT TUBE v${UpdateChecker.CURRENT_VERSION} is up to date!", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Throwable) {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this@MainActivity, "Update check failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun setupHeaderAndSearch() {
        binding.updateBtn.setOnClickListener {
            UpdateChecker.showConfigDialog(this, library) { slug ->
                checkUpdateManual(slug)
            }
        }

        binding.micBtn.setOnClickListener { startVoiceSearch() }

        binding.modeChip.setOnClickListener {
            val next = !PlayerStore.audioOnly
            PlayerStore.audioOnly = next
            library.setDefaultAudioOnly(next)
            updateModeChip()
            val svc = PlaybackService.instance
            val details = PlayerStore.currentDetails
            val pos = svc?.getExoPlayer()?.currentPosition ?: 0L
            if (svc != null && details != null) {
                val chosenVideo = if (next || details.hlsUrl.isNotBlank()) null else (
                    details.videoOnlyStreams.firstOrNull { it.height <= 720 }
                        ?: details.videoOnlyStreams.lastOrNull()
                        ?: details.muxedStreams.firstOrNull()
                )
                svc.playDetails(details, audioOnly = next, videoStream = chosenVideo, startPositionMs = pos)
            }
            Toast.makeText(
                this,
                if (next) "Audio-Only Mode ON (Background ready)" else "Video Mode ON",
                Toast.LENGTH_SHORT
            ).show()
        }

        binding.searchToggleBtn.setOnClickListener {
            val show = binding.searchBar.visibility != View.VISIBLE
            binding.searchBar.visibility = if (show) View.VISIBLE else View.GONE
            if (show) {
                binding.searchInput.requestFocus()
                val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                imm.showSoftInput(binding.searchInput, InputMethodManager.SHOW_IMPLICIT)
            }
        }

        binding.searchClearBtn.setOnClickListener {
            binding.searchInput.setText("")
            binding.searchBar.visibility = View.GONE
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
        }

        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = binding.searchInput.text?.toString()?.trim().orEmpty()
                if (q.isNotBlank()) {
                    val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
                    imm.hideSoftInputFromWindow(binding.searchInput.windowToken, 0)
                    currentQuery = q
                    binding.chipsScroll.visibility = View.VISIBLE
                    binding.sectionHeader.visibility = View.VISIBLE
                    binding.sectionTitle.text = "Results: $q"
                    binding.sectionAction.visibility = View.GONE
                    loadFeed(q)
                }
                true
            } else {
                false
            }
        }
    }

    private fun setupCategoryChips() {
        binding.chipGroup.removeAllViews()
        YouTubeRepository.categories.forEachIndexed { idx, (label, query) ->
            val chip = Chip(this).apply {
                text = label
                isCheckable = true
                isChecked = idx == 0
                setOnClickListener {
                    currentQuery = query
                    binding.sectionHeader.visibility = View.GONE
                    loadFeed(query)
                }
            }
            binding.chipGroup.addView(chip)
        }
    }

    private fun setupBottomNav() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            currentTab = item.itemId
            when (item.itemId) {
                R.id.nav_home -> {
                    binding.chipsScroll.visibility = View.VISIBLE
                    binding.sectionHeader.visibility = View.GONE
                    currentQuery = YouTubeRepository.categories[0].second
                    loadFeed(currentQuery)
                    true
                }
                R.id.nav_music -> {
                    binding.chipsScroll.visibility = View.VISIBLE
                    binding.sectionHeader.visibility = View.VISIBLE
                    binding.sectionTitle.text = "Music Hits"
                    binding.sectionAction.visibility = View.GONE
                    currentQuery = YouTubeRepository.categories[1].second
                    loadFeed(currentQuery)
                    true
                }
                R.id.nav_bengali -> {
                    binding.chipsScroll.visibility = View.VISIBLE
                    binding.sectionHeader.visibility = View.VISIBLE
                    binding.sectionTitle.text = "Bengali Hits"
                    binding.sectionAction.visibility = View.GONE
                    currentQuery = YouTubeRepository.categories[2].second
                    loadFeed(currentQuery)
                    true
                }
                R.id.nav_liked -> {
                    showLiked()
                    true
                }
                R.id.nav_history -> {
                    showHistory()
                    true
                }
                else -> false
            }
        }
    }

    private fun setupMiniPlayer() {
        binding.miniPlayer.setOnClickListener {
            val card = PlayerStore.currentCard ?: return@setOnClickListener
            val intent = Intent(this, WatchActivity::class.java).apply {
                putExtra(WatchActivity.EXTRA_URL, card.url)
                putExtra(WatchActivity.EXTRA_TITLE, card.title)
                putExtra(WatchActivity.EXTRA_UPLOADER, card.uploader)
                putExtra(WatchActivity.EXTRA_THUMB, card.thumbnailUrl)
                putExtra(WatchActivity.EXTRA_REOPEN_ONLY, true)
            }
            startActivity(intent)
        }
        binding.miniPlayBtn.setOnClickListener {
            val exo = PlaybackService.instance?.getExoPlayer() ?: return@setOnClickListener
            if (exo.isPlaying) exo.pause() else exo.play()
        }
        binding.miniNextBtn.setOnClickListener {
            PlaybackService.instance?.playNextInQueue()
        }
        binding.miniCloseBtn.setOnClickListener {
            val exo = PlaybackService.instance?.getExoPlayer()
            exo?.stop()
            exo?.clearMediaItems()
            PlayerStore.currentDetails = null
            PlayerStore.currentCard = null
            PlayerStore.isPlaying = false
            updateMiniPlayer()
        }
    }

    private fun updateModeChip() {
        binding.modeChip.text = if (PlayerStore.audioOnly) "Audio Only" else "Video"
    }

    private fun updateMiniPlayer() {
        val card = PlayerStore.currentCard
        if (card == null) {
            binding.miniPlayer.visibility = View.GONE
            return
        }
        binding.miniPlayer.visibility = View.VISIBLE
        binding.miniTitle.text = card.title
        val prefix = if (PlayerStore.audioOnly) "Audio • " else ""
        binding.miniSub.text = "$prefix${card.uploader}"
        if (card.thumbnailUrl.isNotBlank()) binding.miniThumb.load(card.thumbnailUrl) { crossfade(150) }
        binding.miniPlayBtn.setImageResource(
            if (PlayerStore.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
    }

    private fun showLiked() {
        binding.chipsScroll.visibility = View.GONE
        binding.sectionHeader.visibility = View.VISIBLE
        binding.sectionTitle.text = "Liked Videos"
        binding.sectionAction.visibility = View.GONE
        binding.swipeRefresh.isRefreshing = false
        val list = library.getLiked()
        lastFeedResults = list
        adapter.submitList(list)
        binding.emptyText.text = "No liked videos yet."
        binding.emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun showHistory() {
        binding.chipsScroll.visibility = View.GONE
        binding.sectionHeader.visibility = View.VISIBLE
        binding.sectionTitle.text = "Watch History"
        binding.sectionAction.visibility = View.VISIBLE
        binding.sectionAction.text = "Clear"
        binding.sectionAction.setOnClickListener {
            library.clearHistory()
            showHistory()
        }
        binding.swipeRefresh.isRefreshing = false
        val list = library.getHistory()
        lastFeedResults = list
        adapter.submitList(list)
        binding.emptyText.text = "No watch history yet."
        binding.emptyText.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun loadFeed(query: String, forceRefresh: Boolean = false, autoPlayTop: Boolean = false) {
        binding.feedProgress.visibility = if (adapter.itemCount == 0) View.VISIBLE else View.GONE
        binding.emptyText.visibility = View.GONE
        lifecycleScope.launch {
            try {
                val results = YouTubeRepository.search(query, forceRefresh = forceRefresh)
                if (isFinishing || isDestroyed) return@launch
                lastFeedResults = results
                adapter.submitList(results)
                // Prefetch top 2 songs so tapping them plays INSTANTLY!
                results.take(2).forEach { YouTubeRepository.prefetchStream(it.url) }
                binding.emptyText.text = "No videos found."
                binding.emptyText.visibility = if (results.isEmpty()) View.VISIBLE else View.GONE
                if (autoPlayTop && results.isNotEmpty()) {
                    val first = results.first()
                    PlayerStore.setQueueWithCurrent(first, results)
                    openWatch(first)
                }
            } catch (e: Throwable) {
                if (isFinishing || isDestroyed) return@launch
                Toast.makeText(this@MainActivity, "Error: ${e.message}", Toast.LENGTH_LONG).show()
                if (adapter.itemCount == 0) {
                    binding.emptyText.text = "Check internet & pull down to retry."
                    binding.emptyText.visibility = View.VISIBLE
                }
            } finally {
                if (!isFinishing && !isDestroyed) {
                    binding.feedProgress.visibility = View.GONE
                    binding.swipeRefresh.isRefreshing = false
                }
            }
        }
    }

    private fun openWatch(card: VideoCard) {
        val intent = Intent(this, WatchActivity::class.java).apply {
            putExtra(WatchActivity.EXTRA_URL, card.url)
            putExtra(WatchActivity.EXTRA_TITLE, card.title)
            putExtra(WatchActivity.EXTRA_UPLOADER, card.uploader)
            putExtra(WatchActivity.EXTRA_THUMB, card.thumbnailUrl)
            putExtra(WatchActivity.EXTRA_AVATAR, card.avatarUrl)
            putExtra(WatchActivity.EXTRA_DURATION, card.durationSec)
            putExtra(WatchActivity.EXTRA_VIEWS, card.views)
            putExtra(WatchActivity.EXTRA_PUBLISHED, card.publishedText)
        }
        startActivity(intent)
    }
}
