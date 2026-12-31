import Foundation

#if canImport(FoundationNetworking)
  import FoundationNetworking
#endif

struct Track: Codable, Identifiable, Hashable {
  let id: String
  let title: String
  let artist: String
  var local: Bool { id.hasPrefix("local-") && id.count > 11 }
  var valid: Bool {
    id.range(of: #"^[A-Za-z0-9_-]{11}$"#, options: .regularExpression) != nil
      || (local && UUID(uuidString: String(id.dropFirst(6))) != nil)
  }

  static func fromShare(_ text: String) -> Track? {
    let pattern = #"(?:[?&](?:s|v)=|youtu\.be/|/s/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])"#
    guard let range = text.range(of: pattern, options: .regularExpression) else { return nil }
    let id = String(text[range].suffix(11))
    let name = text.replacingOccurrences(
      of: #"https?://\S+"#, with: "", options: .regularExpression
    )
    .trimmingCharacters(in: .whitespacesAndNewlines)
    return Track(id: id, title: name.isEmpty ? id : name, artist: "Blu")
  }
}

struct Record: Codable {
  let track: Track
  var favorite = false
  var later = false
  var lastPlayed: Date?
  var attempt: Date?
  var status = ""
  var position: Double = 0
  var file: String?
}

enum Catalog {
  private static let searchHosts = [
    "y.com.sb", "yt.chocolatemoo53.com", "invi.susurrando.com",
    "yt.omada.cafe", "watch.privacy.com.de",
  ]
  private static let streamHosts = [
    "invidious.f5.si", "yt.chocolatemoo53.com",
    "invi.susurrando.com", "eu.yt.chocolatemoo53.com", "invidious.darkness.services",
  ]
  private struct Result: Decodable {
    let videoId: String?
    let title: String?
    let author: String?
    let liveNow: Bool?
  }
  private struct Info: Decodable {
    struct Format: Decodable {
      let type: String?
      let url: String?
    }
    let adaptiveFormats: [Format]
  }

  static func origin(_ raw: String) -> URL? {
    guard let url = URL(string: raw), url.scheme == "https", url.host != nil,
      url.user == nil, url.password == nil, url.query == nil, url.fragment == nil,
      url.path.isEmpty || url.path == "/"
    else { return nil }
    return url
  }

  private static func get<T: Decodable, Value>(
    _ type: T.Type, _ hosts: [String], _ server: String,
    _ route: String, query: [URLQueryItem] = [], parse: (T) -> Value?
  ) async throws -> Value {
    for host in server.isEmpty ? hosts.map({ "https://" + $0 }) : [server] {
      try Task.checkCancellation()
      guard let url = origin(host) else { throw URLError(.badURL) }
      var endpoint = url.appendingPathComponent(route)
      if !query.isEmpty { endpoint.append(queryItems: query) }
      do {
        let (data, response) = try await URLSession.shared.data(
          for: URLRequest(url: endpoint, timeoutInterval: 8))
        guard (response as? HTTPURLResponse)?.statusCode == 200, data.count <= 2_097_152 else {
          continue
        }
        if let parsed = parse(try JSONDecoder().decode(T.self, from: data)) { return parsed }
      } catch { try Task.checkCancellation() }
    }
    throw URLError(.cannotConnectToHost)
  }

  static func search(_ term: String, server: String) async throws -> [Track] {
    if let shared = Track.fromShare(term) { return [shared] }
    return try await get(
      [Result].self, searchHosts, server, "api/v1/search",
      query: [URLQueryItem(name: "q", value: term), URLQueryItem(name: "type", value: "video")]
    ) { rows in
      rows.prefix(50).compactMap { item -> Track? in
        guard let id = item.videoId, let title = item.title, item.liveNow != true else {
          return nil
        }
        let track = Track(id: id, title: title, artist: item.author ?? "")
        return track.valid && !track.local ? track : nil
      }
    }
  }

  static func stream(_ track: Track, server: String) async throws -> URL {
    guard track.valid && !track.local else { throw URLError(.fileDoesNotExist) }
    return try await get(Info.self, streamHosts, server, "api/v1/videos/" + track.id) { data in
      data.adaptiveFormats.compactMap { f -> URL? in
        guard let type = f.type, type.hasPrefix("audio/mp4") || type.hasPrefix("audio/mpeg"),
          let raw = f.url, let url = URL(string: raw), url.scheme == "https"
        else { return nil }
        return url
      }.first
    }
  }
}
