import SwiftUI

struct ContentView: View {
    @EnvironmentObject var player: PlayerManager
    @EnvironmentObject var library: LibraryStore
    @StateObject private var voice = VoiceSearchHelper()
    @State private var selectedTab = 0
    @State private var videosByTab: [Int: [VideoItem]] = [:]
    @State private var activeCategory = "All"
    @State private var searchText = ""
    @State private var isLoading = false
    @State private var errorMsg: String?

    private var videos: [VideoItem] { videosByTab[selectedTab] ?? [] }

    var body: some View {
        ZStack(alignment: .bottom) {
            TabView(selection: $selectedTab) {
                feedTab(title: "JIT TUBE", initialQuery: InnerTubeService.categories[0].query, showChips: true)
                    .tabItem { Label("Home", systemImage: "house.fill") }
                    .tag(0)

                feedTab(title: "Music", initialQuery: InnerTubeService.categories[1].query, showChips: false)
                    .tabItem { Label("Music", systemImage: "music.note") }
                    .tag(1)

                feedTab(title: "Bengali", initialQuery: InnerTubeService.categories[2].query, showChips: false)
                    .tabItem { Label("Bengali", systemImage: "star.fill") }
                    .tag(2)

                savedTab(title: "Liked", items: library.liked, allowClear: false)
                    .tabItem { Label("Liked", systemImage: "hand.thumbsup.fill") }
                    .tag(3)

                savedTab(title: "History", items: library.history, allowClear: true)
                    .tabItem { Label("History", systemImage: "clock.fill") }
                    .tag(4)
            }
            .tint(Color(red: 1, green: 0, blue: 0.2))

            // Persistent Mini Player
            if let item = player.currentItem {
                miniPlayer(item: item)
                    .padding(.horizontal, 10)
                    .padding(.bottom, 58)
            }
        }
        .preferredColorScheme(.dark)
        .fullScreenCover(isPresented: $player.showWatchSheet) {
            WatchView()
                .environmentObject(player)
                .environmentObject(library)
        }
    }

    private func feedTab(title: String, initialQuery: String, showChips: Bool) -> some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 14) {
                    if showChips {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(InnerTubeService.categories, id: \.name) { cat in
                                    Button(cat.name) {
                                        activeCategory = cat.name
                                        Task { await load(query: cat.query) }
                                    }
                                    .font(.subheadline.weight(.semibold))
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(activeCategory == cat.name ? Color.white : Color(white: 0.16))
                                    .foregroundStyle(activeCategory == cat.name ? Color.black : Color.white)
                                    .clipShape(RoundedRectangle(cornerRadius: 8))
                                }
                            }
                            .padding(.horizontal)
                        }
                    }

                    if isLoading && videos.isEmpty {
                        ProgressView().tint(.red).padding(.top, 60)
                    } else if let err = errorMsg, videos.isEmpty {
                        Text(err).foregroundStyle(.secondary).padding()
                    } else {
                        LazyVStack(spacing: 18) {
                            ForEach(videos) { item in
                                videoRow(item: item)
                            }
                        }
                    }
                }
                .padding(.bottom, player.currentItem == nil ? 16 : 86)
            }
            .background(Color(red: 0.06, green: 0.06, blue: 0.06).ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    HStack(spacing: 6) {
                        ZStack {
                            RoundedRectangle(cornerRadius: 5)
                                .fill(Color(red: 1, green: 0, blue: 0.2))
                                .frame(width: 26, height: 18)
                            Image(systemName: "play.fill")
                                .font(.system(size: 9, weight: .bold))
                                .foregroundStyle(.white)
                        }
                        Text(title == "JIT TUBE" ? "JIT TUBE" : title)
                            .font(.headline.weight(.bold))
                            .foregroundStyle(.white)
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    HStack(spacing: 12) {
                        Button {
                            player.setAudioOnly(!player.isAudioOnly)
                        } label: {
                            Text(player.isAudioOnly ? "Audio" : "Video")
                                .font(.caption2.bold())
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(player.isAudioOnly ? Color(red: 1, green: 0, blue: 0.2) : Color(white: 0.2))
                                .foregroundStyle(.white)
                                .clipShape(Capsule())
                        }
                        Button {
                            voice.toggle { spoken in
                                let q = spoken.replacingOccurrences(of: "play ", with: "", options: .caseInsensitive)
                                searchText = q
                                Task {
                                    await load(query: q)
                                    if let first = videos.first {
                                        library.addHistory(first)
                                        player.setQueue(items: videos, startAt: first)
                                        player.play(item: first)
                                    }
                                }
                            }
                        } label: {
                            Image(systemName: voice.isListening ? "mic.fill" : "mic")
                                .foregroundStyle(voice.isListening ? Color.red : Color.white)
                        }
                    }
                }
            }
            .searchable(text: $searchText, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search songs, videos...")
            .onSubmit(of: .search) {
                let q = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
                if !q.isEmpty { Task { await load(query: q) } }
            }
            .refreshable {
                await load(query: searchText.isEmpty ? initialQuery : searchText)
            }
            .task(id: initialQuery) {
                if videos.isEmpty || !showChips {
                    await load(query: initialQuery)
                }
            }
        }
    }

    private func savedTab(title: String, items: [VideoItem], allowClear: Bool) -> some View {
        NavigationStack {
            ScrollView {
                if items.isEmpty {
                    Text("No videos yet.")
                        .foregroundStyle(.secondary)
                        .padding(.top, 60)
                } else {
                    LazyVStack(spacing: 18) {
                        ForEach(items) { item in
                            videoRow(item: item)
                        }
                    }
                    .padding(.bottom, player.currentItem == nil ? 16 : 86)
                }
            }
            .background(Color(red: 0.06, green: 0.06, blue: 0.06).ignoresSafeArea())
            .navigationTitle(title)
            .toolbar {
                if allowClear && !items.isEmpty {
                    Button("Clear") { library.clearHistory() }
                }
            }
        }
    }

    private func videoRow(item: VideoItem) -> some View {
        Button {
            library.addHistory(item)
            player.setQueue(items: videos.isEmpty ? [item] : videos, startAt: item)
            player.play(item: item)
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                ZStack(alignment: .bottomTrailing) {
                    AsyncImage(url: URL(string: item.thumbnailURL)) { img in
                        img.resizable().scaledToFill()
                    } placeholder: {
                        Color(white: 0.14)
                    }
                    .frame(maxWidth: .infinity)
                    .aspectRatio(16/9, contentMode: .fit)
                    .clipped()

                    if !item.duration.isEmpty {
                        Text(item.duration)
                            .font(.caption2.bold())
                            .foregroundStyle(.white)
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color.black.opacity(0.8))
                            .clipShape(RoundedRectangle(cornerRadius: 4))
                            .padding(8)
                    }
                }

                VStack(alignment: .leading, spacing: 3) {
                    Text(item.title)
                        .font(.subheadline.bold())
                        .foregroundStyle(.white)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)
                    Text(item.subtitle)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .padding(.horizontal, 12)
            }
        }
        .buttonStyle(.plain)
    }

    private func miniPlayer(item: VideoItem) -> some View {
        HStack(spacing: 10) {
            AsyncImage(url: URL(string: item.thumbnailURL)) { img in
                img.resizable().scaledToFill()
            } placeholder: { Color.gray.opacity(0.3) }
            .frame(width: 64, height: 40)
            .clipShape(RoundedRectangle(cornerRadius: 6))

            VStack(alignment: .leading, spacing: 2) {
                Text(item.title)
                    .font(.caption.bold())
                    .foregroundStyle(.white)
                    .lineLimit(1)
                Text((player.isAudioOnly ? "Audio • " : "") + item.author)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            Spacer()
            Button { player.togglePlayPause() } label: {
                Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                    .foregroundStyle(.white)
                    .padding(8)
            }
            Button { player.stop() } label: {
                Image(systemName: "xmark")
                    .foregroundStyle(.secondary)
                    .padding(8)
            }
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 6)
        .background(Color(white: 0.14))
        .clipShape(RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(Color(white: 0.25), lineWidth: 1))
        .onTapGesture { player.showWatchSheet = true }
    }

    private func load(query: String) async {
        let tab = selectedTab
        isLoading = true
        errorMsg = nil
        do {
            let results = try await InnerTubeService.search(query: query)
            videosByTab[tab] = results
        } catch {
            errorMsg = error.localizedDescription
        }
        isLoading = false
    }
}
