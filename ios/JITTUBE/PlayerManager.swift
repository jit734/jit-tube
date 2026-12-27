import Foundation
import AVFoundation
import MediaPlayer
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
    private var syncTimer: Timer?

    init() {
        configureAudioSession()
        configureRemoteCommands()
        videoPlayer.isMuted = true
        videoPlayer.automaticallyWaitsToMinimizeStalling = false

        timeObserver = audioPlayer.addPeriodicTimeObserver(
            forInterval: CMTime(seconds: 0.5, preferredTimescale: 600),
            queue: .main
        ) { [weak self] time in
            Task { @MainActor in
                guard let self else { return }
                self.currentTime = time.seconds.isFinite ? time.seconds : 0
                if let dur = self.audioPlayer.currentItem?.duration.seconds, dur.isFinite, dur > 0 {
                    self.duration = dur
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
            try session.setCategory(.playback, mode: .default, options: [.allowAirPlay, .allowBluetoothA2DP])
            try session.setActive(true)
        } catch {
            print("AVAudioSession error:", error)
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
        syncTimer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            Task { @MainActor in
                guard let self, !self.isAudioOnly, self.isPlaying else { return }
                let aTime = self.audioPlayer.currentTime().seconds
                let vTime = self.videoPlayer.currentTime().seconds
                guard aTime.isFinite, vTime.isFinite else { return }
                if abs(aTime - vTime) > 0.35 {
                    self.videoPlayer.seek(to: CMTime(seconds: aTime, preferredTimescale: 600), toleranceBefore: .zero, toleranceAfter: .zero)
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

    func play(item: VideoItem, audioOnly: Bool? = nil) {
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

                let bestAudio = detail.audioOptions.first
                let defaultVideo = detail.videoOptions.first(where: { $0.height == 720 })
                    ?? detail.videoOptions.first(where: { $0.height <= 720 })
                    ?? detail.videoOptions.last

                self.selectedAudioOption = bestAudio
                self.selectedVideoOption = defaultVideo

                if let audioOpt = bestAudio, let aURL = URL(string: audioOpt.url) {
                    let aAsset = AVURLAsset(url: aURL, options: ["AVURLAssetHTTPHeaderFieldsKey": ["User-Agent": InnerTubeService.iosUserAgent]])
                    self.audioPlayer.replaceCurrentItem(with: AVPlayerItem(asset: aAsset))
                } else if let hls = detail.hlsURL, let hURL = URL(string: hls) {
                    self.audioPlayer.replaceCurrentItem(with: AVPlayerItem(url: hURL))
                }

                if !self.isAudioOnly, let vOpt = defaultVideo, let vURL = URL(string: vOpt.url) {
                    let vAsset = AVURLAsset(url: vURL, options: ["AVURLAssetHTTPHeaderFieldsKey": ["User-Agent": InnerTubeService.iosUserAgent]])
                    self.videoPlayer.replaceCurrentItem(with: AVPlayerItem(asset: vAsset))
                } else {
                    self.videoPlayer.replaceCurrentItem(with: nil)
                }

                self.audioPlayer.rate = self.playbackRate
                self.videoPlayer.rate = self.isAudioOnly ? 0 : self.playbackRate
                self.isPlaying = true
                self.isLoading = false
                self.updateNowPlaying(loadArtwork: true)
            } catch {
                self.isLoading = false
                self.errorMessage = error.localizedDescription
            }
        }
    }

    func togglePlayPause() {
        if isPlaying { pause() } else { resume() }
    }

    func resume() {
        audioPlayer.rate = playbackRate
        if !isAudioOnly {
            let t = audioPlayer.currentTime()
            videoPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
            videoPlayer.rate = playbackRate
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
        let t = audioPlayer.currentTime()
        if enabled {
            videoPlayer.pause()
            videoPlayer.replaceCurrentItem(with: nil)
        } else if let vOpt = selectedVideoOption ?? currentDetail?.videoOptions.first(where: { $0.height <= 720 }),
                  let vURL = URL(string: vOpt.url) {
            selectedVideoOption = vOpt
            let vAsset = AVURLAsset(url: vURL, options: ["AVURLAssetHTTPHeaderFieldsKey": ["User-Agent": InnerTubeService.iosUserAgent]])
            videoPlayer.replaceCurrentItem(with: AVPlayerItem(asset: vAsset))
            videoPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
            if isPlaying { videoPlayer.rate = playbackRate }
        }
    }

    func selectVideoOption(_ opt: StreamOption) {
        isAudioOnly = false
        selectedVideoOption = opt
        let t = audioPlayer.currentTime()
        if let url = URL(string: opt.url) {
            let asset = AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": ["User-Agent": InnerTubeService.iosUserAgent]])
            videoPlayer.replaceCurrentItem(with: AVPlayerItem(asset: asset))
            videoPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
            if isPlaying { videoPlayer.rate = playbackRate }
        }
    }

    func selectAudioOption(_ opt: StreamOption) {
        selectedAudioOption = opt
        let t = audioPlayer.currentTime()
        if let url = URL(string: opt.url) {
            let asset = AVURLAsset(url: url, options: ["AVURLAssetHTTPHeaderFieldsKey": ["User-Agent": InnerTubeService.iosUserAgent]])
            audioPlayer.replaceCurrentItem(with: AVPlayerItem(asset: asset))
            audioPlayer.seek(to: t, toleranceBefore: .zero, toleranceAfter: .zero)
            if isPlaying { audioPlayer.rate = playbackRate }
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
