import Foundation
import AVFoundation
import MediaPlayer
import Combine
import UIKit

@MainActor
final class PlayerManager: ObservableObject {
    @Published var currentItem: VideoItem?
    @Published var currentDetail: VideoDetail?
    @Published var selectedVideoOption: StreamOption?
    @Published var selectedAudioOption: StreamOption?
    @Published var isAudioOnly: Bool = false
    @Published var isPlaying: Bool = false
    @Published var isLoading: Bool = false
    @Published var errorMessage: String?
    @Published var currentTime: Double = 0
    @Published var duration: Double = 0
    @Published var playbackRate: Float = 1.0
    @Published var showWatchSheet: Bool = false
    @Published var autoplay: Bool = true
    @Published var shuffle: Bool = false
    @Published var queue: [VideoItem] = []
    @Published var queueIndex: Int = -1

    let videoPlayer = AVPlayer()
    let audioPlayer = AVPlayer()

    private var timeObserver: Any?
    private var endObserver: NSObjectProtocol?
    private var statusCancellable: AnyCancellable?
    private var syncTimer: Timer?

    init() {
        configureAudioSession()
        configureRemoteCommands()
        audioPlayer.volume = 1.0
        audioPlayer.isMuted = false
        audioPlayer.automaticallyWaitsToMinimizeStalling = true
        videoPlayer.volume = 0.0
        videoPlayer.isMuted = true
        videoPlayer.automaticallyWaitsToMinimizeStalling = false

        timeObserver = audioPlayer.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 0.5, preferredTimescale: 600),
            queue: .main
        ) { [weak self] time in
            Task { @MainActor in
                guard let self else { return }
                let secs = time.seconds
                if secs.isFinite && secs >= 0 {
                    self.currentTime = secs
                }
                if let dur = self.audioPlayer.currentItem?.duration.seconds, dur.isFinite, dur > 0 {
                    self.duration = dur
                }
                let actuallyPlaying = self.audioPlayer.timeControlStatus == .playing
                if actuallyPlaying != self.isPlaying && !self.isLoading {
                    self.isPlaying = actuallyPlaying
                }
                self.updateNowPlaying()
            }
        }

        endObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: nil,
            queue: .main
        ) { [weak self] note in
            Task { @MainActor in
                guard let self, let item = note.object as? AVPlayerItem, item == self.audioPlayer.currentItem else { return }
                if self.autoplay {
                    self.playNext()
                } else {
                    self.isPlaying = false
                }
            }
        }

        startSyncTimer()
    }

    private func configureAudioSession() {
        do {
            let session = AVAudioSession.sharedInstance()
            try session.setCategory(.playback, mode: .moviePlayback, options: [])
            try session.setActive(true)
        } catch {
            print("AVAudioSession error:", error.localizedDescription)
        }
    }

    private func configureRemoteCommands() {
        let rc = MPRemoteCommandCenter.shared()
        rc.playCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.resume() }
            return .success
        }
        rc.pauseCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.pause() }
            return .success
        }
        rc.nextTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.playNext() }
            return .success
        }
        rc.previousTrackCommand.addTarget { [weak self] _ in
            Task { @MainActor in self?.playPrevious() }
            return .success
        }
        rc.changePlaybackPositionCommand.addTarget { [weak self] event in
            if let ev = event as? MPChangePlaybackPositionCommandEvent {
                Task { @MainActor in self?.seek(to: ev.positionTime) }
                return .success
            }
            return .commandFailed
        }
    }

    private func startSyncTimer() {
        syncTimer = Timer.scheduledTimer(withTimeInterval: 0.6, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, !self.isAudioOnly, self.audioPlayer.timeControlStatus == .playing else { return }
                let aTime = self.audioPlayer.currentTime().seconds
                let vTime = self.videoPlayer.currentTime().seconds
                guard aTime.isFinite, vTime.isFinite else { return }
                if abs(aTime - vTime) > 0.4 {
                    self.videoPlayer.seek(
                        to: CMTime(seconds: aTime, preferredTimescale: 600),
                        toleranceBefore: .zero,
                        toleranceAfter: .zero
                    )
                }
                if self.videoPlayer.rate == 0 {
                    self.videoPlayer.play()
                    self.videoPlayer.rate = self.playbackRate
                }
            }
        }
    }

    func setQueue(items: [VideoItem], startAt item: VideoItem) {
        queue = items
        if let idx = items.firstIndex(where: { $0.id == item.id }) {
            queueIndex = idx
        } else {
            queue.insert(item, at: 0)
            queueIndex = 0
        }
    }

    func playNext() {
        guard !queue.isEmpty else { return }
        if shuffle && queue.count > 1 {
            var next = Int.random(in: 0..<queue.count)
            if next == queueIndex { next = (next + 1) % queue.count }
            queueIndex = next
        } else if queueIndex + 1 < queue.count {
            queueIndex += 1
        } else {
            queueIndex = 0
        }
        play(item: queue[queueIndex])
    }

    func playPrevious() {
        if currentTime > 4 {
            seek(to: 0)
            return
        }
        guard !queue.isEmpty else { return }
        if queueIndex > 0 {
            queueIndex -= 1
        }
        play(item: queue[queueIndex])
    }

    private func makePlayerItem(urlString: String) -> AVPlayerItem? {
        guard let url = URL(string: urlString) else { return nil }
        // IMPORTANT: Do NOT set custom User-Agent in AVURLAssetHTTPHeaderFieldsKey!
        // iOS AVPlayer blocks/breaks on overridden User-Agent headers, and
        // googlevideo.com streams play cleanly (HTTP 206) without it.
        return AVPlayerItem(url: url)
    }

    func play(item: VideoItem, audioOnly: Bool? = nil) {
        configureAudioSession()
        currentItem = item
        if let audioOnly { isAudioOnly = audioOnly }
        errorMessage = nil
        isLoading = true
        showWatchSheet = true

        Task {
            do {
                let detail = try await InnerTubeService.fetchPlayerDetails(videoId: item.id)
                self.currentDetail = detail
                self.duration = detail.durationSeconds

                // Prefer standard AAC (itag 140) for guaranteed iOS hardware playback
                let bestAudio = detail.audioOptions.first(where: { $0.itag == 140 })
                    ?? detail.audioOptions.first

                // Prefer H.264 (avc1) for guaranteed iOS hardware decoding
                let h264Videos = detail.videoOptions.filter { $0.mimeType.contains("avc1") }
                let videoPool = h264Videos.isEmpty ? detail.videoOptions : h264Videos
                let defaultVideo = videoPool.first(where: { $0.height == 720 })
                    ?? videoPool.first(where: { $0.height <= 720 })
                    ?? videoPool.last

                self.selectedAudioOption = bestAudio
                self.selectedVideoOption = defaultVideo

                // In Video Mode, prefer native Apple HLS manifest (1 single stream, instant start, 100% uncapped, zero sync drift!)
                let useHLS = !self.isAudioOnly && (detail.hlsURL?.isEmpty == false)
                let audioItem: AVPlayerItem?
                if useHLS, let hls = detail.hlsURL {
                    audioItem = makePlayerItem(urlString: hls)
                } else if let audioOpt = bestAudio {
                    audioItem = makePlayerItem(urlString: audioOpt.url)
                } else if let hls = detail.hlsURL {
                    audioItem = makePlayerItem(urlString: hls)
                } else {
                    audioItem = nil
                }

                guard let readyAudio = audioItem else {
                    self.isLoading = false
                    self.errorMessage = "No playable audio stream found for this video."
                    return
                }

                self.statusCancellable?.cancel()
                self.statusCancellable = readyAudio.publisher(for: \.status)
                    .receive(on: DispatchQueue.main)
                    .sink { [weak self] status in
                        guard let self else { return }
                        if status == .readyToPlay {
                            self.isLoading = false
                            self.audioPlayer.play()
                            if self.playbackRate != 1.0 {
                                self.audioPlayer.rate = self.playbackRate
                            }
                            if !self.isAudioOnly {
                                self.videoPlayer.play()
                                if self.playbackRate != 1.0 {
                                    self.videoPlayer.rate = self.playbackRate
                                }
                            }
                            self.isPlaying = true
                            self.updateNowPlaying(loadArtwork: true)
                        } else if status == .failed {
                            self.isLoading = false
                            self.isPlaying = false
                            self.errorMessage = readyAudio.error?.localizedDescription ?? "Playback failed on iOS AVPlayer."
                        }
                    }

                self.audioPlayer.replaceCurrentItem(with: readyAudio)
                self.audioPlayer.volume = 1.0
                self.audioPlayer.isMuted = false

                if useHLS {
                    // HLS carries both video + audio in audioPlayer! Render it cleanly on WatchView.
                    self.videoPlayer.replaceCurrentItem(with: nil)
                } else if !self.isAudioOnly, let vOpt = defaultVideo, let vItem = makePlayerItem(urlString: vOpt.url) {
                    self.videoPlayer.replaceCurrentItem(with: vItem)
                    self.videoPlayer.isMuted = true
                    self.videoPlayer.play()
                } else {
                    self.videoPlayer.replaceCurrentItem(with: nil)
                }

                // Trigger playback immediately (observer ensures rate stays synced once ready)
                self.audioPlayer.play()
                self.isPlaying = true
                self.updateNowPlaying(loadArtwork: true)
            } catch {
                self.isLoading = false
                self.isPlaying = false
                self.errorMessage = error.localizedDescription
            }
        }
    }

    func togglePlayPause() {
        if isPlaying { pause() } else { resume() }
    }

    func resume() {
        configureAudioSession()
        audioPlayer.play()
        if playbackRate != 1.0 {
            audioPlayer.rate = playbackRate
        }
        if !isAudioOnly {
            let t = audioPlayer.currentTime()
            videoPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
            videoPlayer.play()
            if playbackRate != 1.0 {
                videoPlayer.rate = playbackRate
            }
        }
        isPlaying = true
        updateNowPlaying()
    }

    func pause() {
        audioPlayer.pause()
        videoPlayer.pause()
        isPlaying = false
        updateNowPlaying()
    }

    func seek(to seconds: Double) {
        let clamped = max(0, min(duration > 0 ? duration : seconds, seconds))
        let cm = CMTime(seconds: clamped, preferredTimescale: 600)
        audioPlayer.seek(to: cm, toleranceBefore: .zero, toleranceAfter: .zero)
        if !isAudioOnly {
            videoPlayer.seek(to: cm, toleranceBefore: .zero, toleranceAfter: .zero)
        }
        currentTime = clamped
        updateNowPlaying()
    }

    func setAudioOnly(_ enabled: Bool) {
        guard isAudioOnly != enabled else { return }
        isAudioOnly = enabled
        // If playing native HLS, keep audioPlayer streaming uninterrupted (WatchView switches to audioStage!)
        if let hls = currentDetail?.hlsURL, !hls.isEmpty, videoPlayer.currentItem == nil {
            if enabled {
                if let aOpt = selectedAudioOption ?? currentDetail?.audioOptions.first,
                   let aItem = makePlayerItem(urlString: aOpt.url) {
                    let t = audioPlayer.currentTime()
                    audioPlayer.replaceCurrentItem(with: aItem)
                    audioPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
                    if isPlaying { audioPlayer.play() }
                }
            } else if let hItem = makePlayerItem(urlString: hls) {
                let t = audioPlayer.currentTime()
                audioPlayer.replaceCurrentItem(with: hItem)
                audioPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
                if isPlaying { audioPlayer.play() }
            }
            return
        }
        let t = audioPlayer.currentTime()
        if enabled {
            videoPlayer.pause()
            videoPlayer.replaceCurrentItem(with: nil)
        } else {
            let h264 = currentDetail?.videoOptions.filter { $0.mimeType.contains("avc1") } ?? []
            let pool = h264.isEmpty ? (currentDetail?.videoOptions ?? []) : h264
            if let vOpt = selectedVideoOption ?? pool.first(where: { $0.height <= 720 }) ?? pool.last,
               let vItem = makePlayerItem(urlString: vOpt.url) {
                selectedVideoOption = vOpt
                videoPlayer.replaceCurrentItem(with: vItem)
                videoPlayer.isMuted = true
                videoPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
                if isPlaying {
                    videoPlayer.play()
                    if playbackRate != 1.0 { videoPlayer.rate = playbackRate }
                }
            }
        }
    }

    func selectVideoOption(_ opt: StreamOption) {
        isAudioOnly = false
        selectedVideoOption = opt
        let t = audioPlayer.currentTime()
        if let vItem = makePlayerItem(urlString: opt.url) {
            videoPlayer.replaceCurrentItem(with: vItem)
            videoPlayer.isMuted = true
            videoPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
            if isPlaying {
                videoPlayer.play()
                if playbackRate != 1.0 { videoPlayer.rate = playbackRate }
            }
        }
    }

    func selectAudioOption(_ opt: StreamOption) {
        selectedAudioOption = opt
        let t = audioPlayer.currentTime()
        if let aItem = makePlayerItem(urlString: opt.url) {
            audioPlayer.replaceCurrentItem(with: aItem)
            audioPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
            if isPlaying {
                audioPlayer.play()
                if playbackRate != 1.0 { audioPlayer.rate = playbackRate }
            }
        }
        setAudioOnly(true)
    }

    func cycleSpeed() {
        let speeds: [Float] = [0.75, 1.0, 1.25, 1.5, 1.75, 2.0]
        let idx = speeds.firstIndex(of: playbackRate) ?? 1
        playbackRate = speeds[(idx + 1) % speeds.count]
        if isPlaying {
            audioPlayer.rate = playbackRate
            if !isAudioOnly { videoPlayer.rate = playbackRate }
        }
    }

    func stop() {
        statusCancellable?.cancel()
        audioPlayer.pause()
        audioPlayer.replaceCurrentItem(with: nil)
        videoPlayer.pause()
        videoPlayer.replaceCurrentItem(with: nil)
        isPlaying = false
        currentItem = nil
        currentDetail = nil
        showWatchSheet = false
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }

    private func updateNowPlaying(loadArtwork: Bool = false) {
        guard let item = currentItem else { return }
        var info = MPNowPlayingInfoCenter.default().nowPlayingInfo ?? [:]
        info[MPMediaItemPropertyTitle] = currentDetail?.title ?? item.title
        info[MPMediaItemPropertyArtist] = currentDetail?.author ?? item.author
        info[MPNowPlayingInfoPropertyElapsedPlaybackTime] = currentTime
        info[MPMediaItemPropertyPlaybackDuration] = duration
        info[MPNowPlayingInfoPropertyPlaybackRate] = isPlaying ? playbackRate : 0.0
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info

        if loadArtwork, let url = URL(string: item.thumbnailURL) {
            Task.detached {
                if let (data, _) = try? await URLSession.shared.data(from: url),
                   let img = UIImage(data: data) {
                    let artwork = MPMediaItemArtwork(boundsSize: img.size) { _ in img }
                    await MainActor.run {
                        var updated = MPNowPlayingInfoCenter.default().nowPlayingInfo ?? [:]
                        updated[MPMediaItemPropertyArtwork] = artwork
                        MPNowPlayingInfoCenter.default().nowPlayingInfo = updated
                    }
                }
            }
        }
    }
}
