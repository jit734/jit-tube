import Foundation

struct VideoItem: Identifiable, Codable, Equatable {
    let id: String
    let title: String
    let author: String
    let duration: String
    let views: String
    let published: String
    let thumbnailURL: String

    var subtitle: String {
        [author, views, published].filter { !$0.isEmpty }.joined(separator: " • ")
    }
}

struct StreamOption: Identifiable, Equatable {
    var id: String { "\(itag)-\(url.prefix(24))" }
    let itag: Int
    let label: String
    let url: String
    let height: Int
    let bitrateKbps: Int
    let mimeType: String
    let isAudio: Bool
}

struct VideoDetail {
    let id: String
    let title: String
    let author: String
    let description: String
    let viewsText: String
    let durationSeconds: Double
    let thumbnailURL: String
    let audioOptions: [StreamOption]
    let videoOptions: [StreamOption]
    let hlsURL: String?
}
