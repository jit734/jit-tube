import SwiftUI
import AVKit

struct VideoLayerView: UIViewControllerRepresentable {
    let player: AVPlayer

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let vc = AVPlayerViewController()
        vc.player = player
        vc.showsPlaybackControls = false
        vc.videoGravity = .resizeAspect
        vc.view.backgroundColor = .black
        return vc
    }

    func updateUIViewController(_ uiViewController: AVPlayerViewController, context: Context) {
        if uiViewController.player !== player {
            uiViewController.player = player
        }
    }
}

struct WatchView: View {
    @EnvironmentObject var player: PlayerManager
    @EnvironmentObject var library: LibraryStore
    @Environment(\.dismiss) var dismiss
    @State private var showQualityMenu = false
    @State private var expandDesc = false
    @State private var isDragging = false
    @State private var dragValue: Double = 0

    private func formatTime(_ s: Double) -> String {
        guard s.isFinite && s >= 0 else { return "0:00" }
        let total = Int(s)
        let h = total / 3600
        let m = (total % 3600) / 60
        let sec = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, sec) : String(format: "%d:%02d", m, sec)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    // Player Stage
                    ZStack {
                        Color.black
                        if player.isAudioOnly {
                            audioStage
                        } else {
                            VideoLayerView(player: (player.currentDetail?.hlsURL?.isEmpty == false && player.videoPlayer.currentItem == nil) ? player.audioPlayer : player.videoPlayer)
                        }

                        if player.isLoading {
                            ProgressView().tint(.red).scaleEffect(1.3)
                        }
                    }
                    .aspectRatio(16/9, contentMode: .fit)
                    .frame(maxWidth: .infinity)
                    .clipShape(RoundedRectangle(cornerRadius: 12))

                    // Playback Controls
                    VStack(spacing: 8) {
                        Slider(
                            value: Binding(
                                get: { isDragging ? dragValue : min(player.currentTime, max(1, player.duration)) },
                                set: { dragValue = $0 }
                            ),
                            in: 0...max(1, player.duration),
                            onEditingChanged: { editing in
                                isDragging = editing
                                if !editing {
                                    player.seek(to: dragValue)
                                }
                            }
                        )
                        .tint(Color(red: 1, green: 0, blue: 0.2))

                        HStack {
                            Text(formatTime(player.currentTime))
                            Spacer()
                            Button { player.playPrevious() } label: {
                                Image(systemName: "backward.end.fill").font(.title3)
                            }
                            Spacer()
                            Button { player.togglePlayPause() } label: {
                                Image(systemName: player.isPlaying ? "pause.circle.fill" : "play.circle.fill")
                                    .font(.system(size: 44))
                                    .foregroundStyle(.white)
                            }
                            Spacer()
                            Button { player.playNext() } label: {
                                Image(systemName: "forward.end.fill").font(.title3)
                            }
                            Spacer()
                            Text(formatTime(player.duration))
                        }
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal)

                    if let err = player.errorMessage {
                        Text(err)
                            .font(.caption)
                            .foregroundStyle(.red)
                            .padding(.horizontal)
                    }

                    // Title & Author
                    VStack(alignment: .leading, spacing: 4) {
                        Text(player.currentDetail?.title ?? player.currentItem?.title ?? "")
                            .font(.headline)
                            .foregroundStyle(.white)
                        Text([player.currentDetail?.author ?? player.currentItem?.author ?? "", player.currentDetail?.viewsText ?? ""]
                            .filter { !$0.isEmpty }
                            .joined(separator: " • "))
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.horizontal)

                    // Action Chips
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            Button {
                                player.setAudioOnly(!player.isAudioOnly)
                            } label: {
                                Label(player.isAudioOnly ? "Video Mode" : "Audio Only", systemImage: player.isAudioOnly ? "video.fill" : "music.note")
                                    .font(.subheadline.bold())
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 8)
                                    .background(player.isAudioOnly ? Color(red: 1, green: 0, blue: 0.2) : Color(.systemGray5))
                                    .foregroundStyle(.white)
                                    .clipShape(Capsule())
                            }

                            Button {
                                showQualityMenu = true
                            } label: {
                                Label(player.isAudioOnly
                                      ? "Audio \(player.selectedAudioOption?.bitrateKbps ?? 128)k"
                                      : (player.selectedVideoOption?.label ?? "Quality"),
                                      systemImage: "gearshape.fill")
                                    .font(.subheadline.bold())
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 8)
                                    .background(Color(.systemGray5))
                                    .foregroundStyle(.white)
                                    .clipShape(Capsule())
                            }

                            if let item = player.currentItem {
                                let liked = library.isLiked(item.id)
                                Button {
                                    library.toggleLike(item)
                                } label: {
                                    Label(liked ? "Liked" : "Like", systemImage: liked ? "hand.thumbsup.fill" : "hand.thumbsup")
                                        .font(.subheadline.bold())
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 8)
                                        .background(liked ? Color(red: 1, green: 0, blue: 0.2) : Color(.systemGray5))
                                        .foregroundStyle(.white)
                                        .clipShape(Capsule())
                                }
                            }

                            Button {
                                player.cycleSpeed()
                            } label: {
                                Text("\(String(format: "%.2g", player.playbackRate))x")
                                    .font(.subheadline.bold())
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 8)
                                    .background(Color(.systemGray5))
                                    .foregroundStyle(.white)
                                    .clipShape(Capsule())
                            }

                            if let item = player.currentItem,
                               let shareURL = URL(string: "https://youtu.be/\(item.id)") {
                                ShareLink(item: shareURL) {
                                    Label("Share", systemImage: "square.and.arrow.up")
                                        .font(.subheadline.bold())
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 8)
                                        .background(Color(.systemGray5))
                                        .foregroundStyle(.white)
                                        .clipShape(Capsule())
                                }
                            }
                        }
                        .padding(.horizontal)
                    }

                    // Description
                    if let desc = player.currentDetail?.description, !desc.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            Text(desc)
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .lineLimit(expandDesc ? nil : 4)
                            Button(expandDesc ? "Show less" : "Show more") {
                                expandDesc.toggle()
                            }
                            .font(.caption.bold())
                        }
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .background(Color(white: 0.13))
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .padding(.horizontal)
                    }

                    // Up Next Queue (Continuous Playlist)
                    let upcoming = player.queue.filter { $0.id != player.currentItem?.id }
                    if !upcoming.isEmpty {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack {
                                Text("Up Next")
                                    .font(.headline)
                                    .foregroundStyle(.white)
                                Spacer()
                                Toggle("Autoplay", isOn: $player.autoplay)
                                    .labelsHidden()
                                    .tint(Color(red: 1, green: 0, blue: 0.2))
                                Text("Autoplay")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                            .padding(.horizontal)

                            LazyVStack(spacing: 12) {
                                ForEach(upcoming.prefix(15)) { item in
                                    Button {
                                        library.addHistory(item)
                                        player.play(item: item)
                                    } label: {
                                        HStack(spacing: 10) {
                                            AsyncImage(url: URL(string: item.thumbnailURL)) { img in
                                                img.resizable().scaledToFill()
                                            } placeholder: {
                                                Color(white: 0.16)
                                            }
                                            .frame(width: 124, height: 70)
                                            .clipShape(RoundedRectangle(cornerRadius: 8))

                                            VStack(alignment: .leading, spacing: 3) {
                                                Text(item.title)
                                                    .font(.subheadline.weight(.semibold))
                                                    .foregroundStyle(.white)
                                                    .lineLimit(2)
                                                    .multilineTextAlignment(.leading)
                                                Text(item.subtitle)
                                                    .font(.caption)
                                                    .foregroundStyle(.secondary)
                                                    .lineLimit(1)
                                            }
                                            Spacer()
                                        }
                                        .padding(.horizontal)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                        .padding(.top, 6)
                    }
                }
                .padding(.vertical)
            }
            .background(Color(red: 0.06, green: 0.06, blue: 0.06).ignoresSafeArea())
            .navigationTitle("JIT TUBE")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { dismiss() } label: {
                        Image(systemName: "chevron.down")
                    }
                }
            }
            .confirmationDialog("Select Quality", isPresented: $showQualityMenu, titleVisibility: .visible) {
                if let detail = player.currentDetail {
                    ForEach(detail.videoOptions) { opt in
                        Button("Video • \(opt.label)") {
                            player.selectVideoOption(opt)
                        }
                    }
                    ForEach(detail.audioOptions) { opt in
                        Button("Audio Only • \(opt.label)") {
                            player.selectAudioOption(opt)
                        }
                    }
                }
                Button("Cancel", role: .cancel) {}
            }
        }
    }

    private var audioStage: some View {
        HStack(spacing: 14) {
            AsyncImage(url: URL(string: player.currentItem?.thumbnailURL ?? "")) { img in
                img.resizable().scaledToFill()
            } placeholder: {
                Color.gray.opacity(0.3)
            }
            .frame(width: 96, height: 96)
            .clipShape(RoundedRectangle(cornerRadius: 12))

            VStack(alignment: .leading, spacing: 6) {
                Text("AUDIO ONLY • BACKGROUND ON")
                    .font(.system(size: 10, weight: .bold))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(Color(red: 1, green: 0, blue: 0.2).opacity(0.3))
                    .clipShape(Capsule())
                Text(player.currentDetail?.title ?? player.currentItem?.title ?? "")
                    .font(.subheadline.bold())
                    .lineLimit(2)
                Text(player.currentDetail?.author ?? player.currentItem?.author ?? "")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .foregroundStyle(.white)
            Spacer()
        }
        .padding()
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(Color(red: 0.08, green: 0.08, blue: 0.12))
    }
}
