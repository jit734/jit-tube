import Foundation

final class LibraryStore: ObservableObject {
    @Published var liked: [VideoItem] = []
    @Published var history: [VideoItem] = []

    private let likedKey = "jit_tube_ios_liked"
    private let historyKey = "jit_tube_ios_history"

    init() {
        liked = load(key: likedKey)
        history = load(key: historyKey)
    }

    func isLiked(_ id: String) -> Bool {
        liked.contains { $0.id == id }
    }

    func toggleLike(_ item: VideoItem) {
        if let idx = liked.firstIndex(where: { $0.id == item.id }) {
            liked.remove(at: idx)
        } else {
            liked.insert(item, at: 0)
        }
        save(liked, key: likedKey)
    }

    func addHistory(_ item: VideoItem) {
        history.removeAll { $0.id == item.id }
        history.insert(item, at: 0)
        if history.count > 60 { history = Array(history.prefix(60)) }
        save(history, key: historyKey)
    }

    func clearHistory() {
        history = []
        save(history, key: historyKey)
    }

    private func load(key: String) -> [VideoItem] {
        guard let data = UserDefaults.standard.data(forKey: key),
              let items = try? JSONDecoder().decode([VideoItem].self, from: data) else {
            return []
        }
        return items
    }

    private func save(_ items: [VideoItem], key: String) {
        if let data = try? JSONEncoder().encode(items) {
            UserDefaults.standard.set(data, forKey: key)
        }
    }
}
