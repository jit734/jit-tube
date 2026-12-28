import Foundation

enum InnerTubeError: Error, LocalizedError {
    case badResponse
    case unplayable(String)

    var errorDescription: String? {
        switch self {
        case .badResponse: return "Invalid response from YouTube."
        case .unplayable(let msg): return msg
        }
    }
}

enum InnerTubeService {
    static let categories: [(name: String, query: String)] = [
        ("All", "trending music videos india 2026"),
        ("Music", "top hindi bengali hit songs official video"),
        ("Bengali", "best bengali songs latest hits"),
        ("Arijit Singh", "arijit singh best songs jukebox official"),
        ("Hindi Hits", "bollywood superhit songs 2025 2026"),
        ("Lo-Fi", "hindi bengali lofi chill beats playlist"),
        ("DJ Remix", "bengali hindi dj remix party songs"),
        ("Gaming", "gaming india gameplay highlights"),
        ("Podcasts", "best indian podcast hindi bengali"),
        ("Tech", "latest smartphone tech review india"),
        ("Comedy", "indian comedy standup funny video"),
        ("Sports", "cricket highlights india match")
    ]

    static let clientName = "VISIONOS"
    static let clientVersion = "1.02"
    static let iosUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    private static var cachedVisitorData: String = ""
    private static var visitorExpires: Date = .distantPast
    private static var searchCache: [String: (items: [VideoItem], expires: Date)] = [:]
    private static var detailCache: [String: (detail: VideoDetail, expires: Date)] = [:]

    private static func fetchVisitorData(force: Bool = false) async -> String {
        if !force && cachedVisitorData.count > 100 && visitorExpires > Date() {
            return cachedVisitorData
        }
        guard let url = URL(string: "https://www.youtube.com/youtubei/v1/visitor_id?prettyPrint=false") else {
            return cachedVisitorData
        }
        var req = URLRequest(url: url, timeoutInterval: 10)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(iosUserAgent, forHTTPHeaderField: "User-Agent")
        let body: [String: Any] = [
            "context": [
                "client": [
                    "clientName": clientName,
                    "clientVersion": clientVersion,
                    "deviceMake": "Apple",
                    "deviceModel": "RealityDevice17,1",
                    "osName": "visionOS",
                    "osVersion": "26.5.23O471",
                    "hl": "en",
                    "gl": "IN"
                ]
            ]
        ]
        req.httpBody = try? JSONSerialization.data(withJSONObject: body)
        if let (data, _) = try? await URLSession.shared.data(for: req),
           let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
           let vd = (json["responseContext"] as? [String: Any])?["visitorData"] as? String,
           vd.count > 100 {
            cachedVisitorData = vd
            visitorExpires = Date().addingTimeInterval(1800)
            return vd
        }
        return cachedVisitorData
    }

    private static func dataWithRetry(for request: URLRequest, retries: Int = 2) async throws -> (Data, URLResponse) {
        var lastError: Error?
        for attempt in 0...retries {
            do {
                let (data, response) = try await URLSession.shared.data(for: request)
                if let http = response as? HTTPURLResponse, (502...504).contains(http.statusCode), attempt < retries {
                    try? await Task.sleep(nanoseconds: UInt64(300_000_000 * (attempt + 1)))
                    continue
                }
                return (data, response)
            } catch {
                lastError = error
                if attempt < retries {
                    try? await Task.sleep(nanoseconds: UInt64(350_000_000 * (attempt + 1)))
                }
            }
        }
        throw lastError ?? InnerTubeError.badResponse
    }

    static func search(query: String) async throws -> [VideoItem] {
        let cacheKey = query.lowercased().trimmingCharacters(in: .whitespacesAndNewlines)
        if let hit = searchCache[cacheKey], hit.expires > Date() {
            return hit.items
        }
        let url = URL(string: "https://www.youtube.com/youtubei/v1/search?prettyPrint=false")!
        var req = URLRequest(url: url, timeoutInterval: 12)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        let body: [String: Any] = [
            "context": [
                "client": [
                    "clientName": "WEB",
                    "clientVersion": "2.20250301.00.00",
                    "hl": "en",
                    "gl": "IN"
                ]
            ],
            "query": query
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, response) = try await dataWithRetry(for: req)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200,
              let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw InnerTubeError.badResponse
        }

        let sections = ((((json["contents"] as? [String: Any])?["twoColumnSearchResultsRenderer"] as? [String: Any])?["primaryContents"] as? [String: Any])?["sectionListRenderer"] as? [String: Any])?["contents"] as? [[String: Any]] ?? []

        var items: [VideoItem] = []
        var seen = Set<String>()

        for section in sections {
            let contents = (section["itemSectionRenderer"] as? [String: Any])?["contents"] as? [[String: Any]] ?? []
            for entry in contents {
                guard let v = entry["videoRenderer"] as? [String: Any],
                      let id = v["videoId"] as? String,
                      !seen.contains(id) else { continue }
                seen.insert(id)

                let titleRuns = (v["title"] as? [String: Any])?["runs"] as? [[String: Any]]
                let title = titleRuns?.first?["text"] as? String ?? "Untitled"

                let ownerRuns = (v["ownerText"] as? [String: Any])?["runs"] as? [[String: Any]]
                let author = ownerRuns?.first?["text"] as? String ?? ""

                let duration = (v["lengthText"] as? [String: Any])?["simpleText"] as? String ?? ""
                let views = (v["shortViewCountText"] as? [String: Any])?["simpleText"] as? String ?? ""
                let published = (v["publishedTimeText"] as? [String: Any])?["simpleText"] as? String ?? ""

                let thumbs = (v["thumbnail"] as? [String: Any])?["thumbnails"] as? [[String: Any]]
                let rawThumb = thumbs?.last?["url"] as? String ?? "https://i.ytimg.com/vi/\(id)/hqdefault.jpg"
                let thumb = rawThumb.hasPrefix("//") ? "https:\(rawThumb)" : rawThumb

                items.append(VideoItem(
                    id: id,
                    title: title,
                    author: author,
                    duration: duration,
                    views: views,
                    published: published,
                    thumbnailURL: thumb
                ))
            }
        }
        if !items.isEmpty {
            searchCache[cacheKey] = (items, Date().addingTimeInterval(300))
        }
        return items
    }

    static func fetchPlayerDetails(videoId: String) async throws -> VideoDetail {
        if let hit = detailCache[videoId], hit.expires > Date() {
            return hit.detail
        }
        let vd = await fetchVisitorData()
        let url = URL(string: "https://www.youtube.com/youtubei/v1/player?prettyPrint=false")!
        var req = URLRequest(url: url, timeoutInterval: 12)
        req.httpMethod = "POST"
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        req.setValue(iosUserAgent, forHTTPHeaderField: "User-Agent")
        if !vd.isEmpty {
            req.setValue(vd, forHTTPHeaderField: "X-Goog-Visitor-Id")
        }

        var clientDict: [String: Any] = [
            "clientName": clientName,
            "clientVersion": clientVersion,
            "deviceMake": "Apple",
            "deviceModel": "RealityDevice17,1",
            "osName": "visionOS",
            "osVersion": "26.5.23O471",
            "hl": "en",
            "gl": "IN"
        ]
        if !vd.isEmpty { clientDict["visitorData"] = vd }
        let body: [String: Any] = [
            "context": ["client": clientDict],
            "videoId": videoId
        ]
        req.httpBody = try JSONSerialization.data(withJSONObject: body)

        let (data, response) = try await dataWithRetry(for: req)
        guard let http = response as? HTTPURLResponse, http.statusCode == 200,
              let json = try JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw InnerTubeError.badResponse
        }

        let playability = json["playabilityStatus"] as? [String: Any]
        let status = playability?["status"] as? String ?? ""
        if status != "OK" {
            let reason = playability?["reason"] as? String ?? "Video unavailable"
            throw InnerTubeError.unplayable(reason)
        }

        let details = json["videoDetails"] as? [String: Any] ?? [:]
        let title = details["title"] as? String ?? "Untitled"
        let author = details["author"] as? String ?? ""
        let desc = details["shortDescription"] as? String ?? ""
        let durationSec = Double(details["lengthSeconds"] as? String ?? "0") ?? 0
        let rawViews = details["viewCount"] as? String ?? ""
        let viewsText = rawViews.isEmpty ? "" : "\(rawViews) views"
        let thumbs = (details["thumbnail"] as? [String: Any])?["thumbnails"] as? [[String: Any]]
        let thumbURL = thumbs?.last?["url"] as? String ?? "https://i.ytimg.com/vi/\(videoId)/hqdefault.jpg"

        let streaming = json["streamingData"] as? [String: Any] ?? [:]
        let hlsURL = streaming["hlsManifestUrl"] as? String
        let adaptive = streaming["adaptiveFormats"] as? [[String: Any]] ?? []
        let muxed = streaming["formats"] as? [[String: Any]] ?? []

        var audioOptions: [StreamOption] = []
        var videoOptions: [StreamOption] = []

        for f in adaptive + muxed {
            guard let itag = f["itag"] as? Int,
                  let streamURL = f["url"] as? String,
                  let mime = f["mimeType"] as? String else { continue }

            let bitrate = f["bitrate"] as? Int ?? 0
            let kbps = bitrate / 1000

            if mime.hasPrefix("audio/mp4") {
                let label = kbps >= 100 ? "High (\(kbps) kbps AAC)" : "Data Saver (\(kbps) kbps)"
                audioOptions.append(StreamOption(
                    itag: itag,
                    label: label,
                    url: streamURL,
                    height: 0,
                    bitrateKbps: kbps,
                    mimeType: mime,
                    isAudio: true
                ))
            } else if mime.hasPrefix("video/mp4"), let h = f["height"] as? Int, h > 0 {
                let codecs = mime.contains("avc1") ? "H.264" : "MP4"
                let badge = h >= 2160 ? " 4K" : (h >= 1440 ? " 2K" : (h >= 720 ? " HD" : ""))
                videoOptions.append(StreamOption(
                    itag: itag,
                    label: "\(h)p\(badge) (\(codecs))",
                    url: streamURL,
                    height: h,
                    bitrateKbps: kbps,
                    mimeType: mime,
                    isAudio: false
                ))
            }
        }

        // Highest bitrate audio first
        audioOptions.sort { $0.bitrateKbps > $1.bitrateKbps }

        // Prefer H.264 video for universal hardware decode on iPhone, deduplicate by height
        var bestByHeight: [Int: StreamOption] = [:]
        for v in videoOptions {
            if let prev = bestByHeight[v.height] {
                let vIsH264 = v.mimeType.contains("avc1")
                let pIsH264 = prev.mimeType.contains("avc1")
                if vIsH264 && !pIsH264 {
                    bestByHeight[v.height] = v
                } else if vIsH264 == pIsH264 && v.bitrateKbps > prev.bitrateKbps {
                    bestByHeight[v.height] = v
                }
            } else {
                bestByHeight[v.height] = v
            }
        }
        let dedupedVideo = bestByHeight.values.sorted { $0.height > $1.height }

        let result = VideoDetail(
            id: videoId,
            title: title,
            author: author,
            description: desc,
            viewsText: viewsText,
            durationSeconds: durationSec,
            thumbnailURL: thumbURL,
            audioOptions: audioOptions,
            videoOptions: dedupedVideo,
            hlsURL: hlsURL
        )
        detailCache[videoId] = (result, Date().addingTimeInterval(1500))
        return result
    }
}
