import Foundation

#if canImport(FoundationNetworking)
  import FoundationNetworking
#endif

struct Track: Codable, Identifiable, Hashable {
  let id: String
  let title: String
  let artist: String
  var local: Bool { id.hasPrefix("local-") && id.count > 11 }
  var personal: Bool {
    id.range(of: #"^nd-[a-f0-9]{16}-[A-Za-z0-9_-]{1,170}$"#, options: .regularExpression) != nil
  }
  var isPublic: Bool { valid && id.count == 11 }
  var valid: Bool {
    id.range(of: #"^[A-Za-z0-9_-]{11}$"#, options: .regularExpression) != nil
      || personal || (local && UUID(uuidString: String(id.dropFirst(6))) != nil)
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
    let adaptiveFormats: [Format]?
    let formatStreams: [Format]?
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
        return track.isPublic ? track : nil
      }
    }
  }

  static func thumbnail(_ track: Track) -> URL? {
    guard track.isPublic else { return nil }
    return URL(string: "https://i.ytimg.com/vi/" + track.id + "/hqdefault.jpg")
  }

  static func picture(_ url: URL) async throws -> Data {
    let session = URLSession(
      configuration: .ephemeral, delegate: DirectRequest(), delegateQueue: nil)
    defer { session.finishTasksAndInvalidate() }
    let (data, reply) = try await session.data(for: URLRequest(url: url, timeoutInterval: 8))
    guard (reply as? HTTPURLResponse)?.statusCode == 200, data.count <= 4_194_304 else {
      throw URLError(.badServerResponse)
    }
    return data
  }

  static func video(_ track: Track, server: String) async throws -> URL {
    guard track.isPublic else { throw URLError(.fileDoesNotExist) }
    return try await get(Info.self, streamHosts, server, "api/v1/videos/" + track.id) { info in
      let formats = (info.formatStreams ?? []) + (info.adaptiveFormats ?? [])
      return formats.compactMap { f -> URL? in
        guard f.type?.hasPrefix("video/mp4") == true,
          let raw = f.url, let url = URL(string: raw), url.scheme == "https", url.user == nil
        else { return nil }
        return url
      }.first
    }
  }

  static func stream(_ track: Track, server: String) async throws -> URL {
    guard track.isPublic else { throw URLError(.fileDoesNotExist) }
    return try await get(Info.self, streamHosts, server, "api/v1/videos/" + track.id) { data in
      (data.adaptiveFormats ?? []).compactMap { f -> URL? in
        guard let type = f.type, type.hasPrefix("audio/mp4") || type.hasPrefix("audio/mpeg"),
          let raw = f.url, let url = URL(string: raw), url.scheme == "https"
        else { return nil }
        return url
      }.first
    }
  }
}

struct Lyric: Equatable {
  let ms: Int
  let text: String

  static func parse(_ text: String) -> [Lyric] {
    let marker = try! NSRegularExpression(pattern: #"\[(\d{1,4}):([0-5]\d)(?:[.:](\d{1,3}))?\]"#)
    var offset = 0
    if let tag = text.range(
      of: #"\[offset:[+-]?\d{1,6}\]"#, options: [.regularExpression, .caseInsensitive])
    {
      offset = Int(text[tag].dropFirst(8).dropLast()) ?? 0
    }
    var output = [Lyric]()
    for raw in text.components(separatedBy: .newlines) {
      let row = raw as NSString
      let range = NSRange(location: 0, length: row.length)
      let words = marker.stringByReplacingMatches(in: raw, range: range, withTemplate: "")
        .replacingOccurrences(of: #"<\d+:\d+(?:\.\d+)?>"#, with: "", options: .regularExpression)
        .trimmingCharacters(in: .whitespaces)
      if words.isEmpty { continue }
      for match in marker.matches(in: raw, range: range) {
        let min = Int(row.substring(with: match.range(at: 1))) ?? 0
        let sec = Int(row.substring(with: match.range(at: 2))) ?? 0
        let tail = match.range(at: 3)
        let digits = tail.location == NSNotFound ? "" : row.substring(with: tail)
        let fraction = Int((digits + "000").prefix(3)) ?? 0
        output.append(Lyric(ms: max(0, min * 60000 + sec * 1000 + fraction - offset), text: words))
      }
    }
    return output.sorted { $0.ms < $1.ms }
  }
}

typealias Payload = [String: Any]

private final class DirectRequest: NSObject, URLSessionTaskDelegate {
  func urlSession(
    _ session: URLSession, task: URLSessionTask,
    willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest,
    completionHandler: @escaping (URLRequest?) -> Void
  ) {
    completionHandler(nil)
  }
}

private func request(_ url: URL, _ method: String = "GET", _ json: Payload? = nil) async throws
  -> Payload
{
  var req = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData, timeoutInterval: 12)
  req.httpMethod = method
  if let json {
    req.setValue("application/json", forHTTPHeaderField: "Content-Type")
    req.httpBody = try JSONSerialization.data(withJSONObject: json)
  }
  let session = URLSession(configuration: .ephemeral, delegate: DirectRequest(), delegateQueue: nil)
  defer { session.finishTasksAndInvalidate() }
  let (data, response) = try await session.data(for: req)
  guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode),
    data.count <= 12_582_912
  else { throw URLError(.badServerResponse) }
  if method == "PUT" { return [:] }
  guard let object = try JSONSerialization.jsonObject(with: data) as? Payload else {
    throw URLError(.cannotParseResponse)
  }
  return object
}

struct NativeServer {
  let base: URL
  let prefix: String
  private let auth: [String: String]

  init(server: String, user: String, salt: String, token: String, suffix: String) throws {
    guard let url = URL(string: server), url.scheme == "https", url.host != nil,
      url.user == nil, url.password == nil, url.fragment == nil, url.query == nil,
      !server.contains("\\"), !user.isEmpty
    else { throw URLError(.badURL) }
    base = url
    prefix = "nd-" + suffix + "-"
    auth = ["v": "1.16.1", "c": "Blu", "f": "json", "s": salt, "t": token, "u": user]
  }

  func link(_ operation: String, _ args: [String: String] = [:]) throws -> URL {
    guard
      var parts = URLComponents(
        url: base.appendingPathComponent("rest/" + operation + ".view"),
        resolvingAgainstBaseURL: false)
    else { throw URLError(.badURL) }
    parts.queryItems = auth.merging(args) { old, _ in old }.map {
      URLQueryItem(name: $0.key, value: $0.value)
    }
    parts.percentEncodedQuery = parts.percentEncodedQuery?.replacingOccurrences(
      of: "+", with: "%2B")
    guard let url = parts.url else { throw URLError(.badURL) }
    return url
  }

  func call(_ operation: String, _ args: [String: String] = [:]) async throws -> Payload {
    let result = try await request(link(operation, args))
    guard let data = result["subsonic-response"] as? Payload, data["status"] as? String == "ok"
    else { throw URLError(.badServerResponse) }
    return data
  }

  func track(id: String, title: String, artist: String) -> Track? {
    let key = Data(id.utf8).base64EncodedString().replacingOccurrences(of: "/", with: "_")
      .replacingOccurrences(of: "+", with: "-").replacingOccurrences(of: "=", with: "")
    let t = Track(id: prefix + key, title: title, artist: artist)
    return t.personal ? t : nil
  }
  func original(_ t: Track) throws -> String {
    guard t.personal && t.id.hasPrefix(prefix) else { throw URLError(.userAuthenticationRequired) }
    var code = String(t.id.dropFirst(prefix.count)).replacingOccurrences(of: "_", with: "/")
      .replacingOccurrences(of: "-", with: "+")
    while !code.count.isMultiple(of: 4) { code += "=" }
    guard let data = Data(base64Encoded: code), let id = String(data: data, encoding: .utf8) else {
      throw URLError(.badURL)
    }
    return id
  }
  func search(_ q: String) async throws -> [Track] {
    let response = try await call(
      "search3", ["query": q, "songCount": "60", "artistCount": "0", "albumCount": "0"])
    let results = response["searchResult3"] as? Payload
    let items = results?["song"] as? [Payload] ?? []
    return items.compactMap { row -> Track? in
      guard let id = row["id"] as? String, let title = row["title"] as? String else { return nil }
      return track(id: id, title: title, artist: row["artist"] as? String ?? "Navidrome")
    }
  }
  func artwork(_ t: Track) async throws -> URL {
    let key = try original(t)
    let data = try await call("getSong", ["id": key])
    let row = data["song"] as? Payload
    return try link("getCoverArt", ["id": row?["coverArt"] as? String ?? key, "size": "600"])
  }
  func stream(_ t: Track) throws -> URL {
    try link("stream", ["id": original(t), "format": "mp3"])
  }
  func lyrics(_ t: Track) async throws -> [Lyric] {
    let data = try await call("getLyricsBySongId", ["id": original(t)])
    let list = data["lyricsList"] as? Payload
    let versions = list?["structuredLyrics"] as? [Payload] ?? []
    let lines =
      versions.first(where: { $0["synced"] as? Bool == true })?["line"] as? [Payload] ?? []
    return lines.compactMap { line -> Lyric? in
      guard let start = line["start"] as? Int, let text = line["value"] as? String else {
        return nil
      }
      return Lyric(ms: start, text: text)
    }.sorted { $0.ms < $1.ms }
  }
}

// The web service stores list membership separately from shared track details.
struct CloudPlan {
  private static let base = URL(string: "https://api.ytify.workers.dev/")!
  private static let names = ["favorites", "listenLater"]
  let account: String
  private let before: [String: [String]]
  private var send = [String: Track]()
  private var changed = [String: [String]]()
  private var added = [String: [String]]()
  private var info = [String: Track]()
  var incoming: Int { added.values.reduce(0) { $0 + $1.count } }
  private(set) var outgoing = 0

  static func lists(_ data: Payload) throws -> [String: [String]] {
    guard let meta = data["meta"] as? Payload, meta["version"] as? Int == 5,
      (meta["tracks"] as? Int ?? 0) != 0 || data["trackIds"] is [String]
    else {
      throw URLError(.userAuthenticationRequired)
    }
    var result = [String: [String]]()
    for name in names {
      guard let ids = (data[name] ?? [String]()) as? [String] else {
        throw URLError(.cannotParseResponse)
      }
      result[name] = ids
    }
    return result
  }

  init(account: String, records: [String: Record], snapshot: Payload) throws {
    self.account = account
    before = try Self.lists(snapshot)
    for name in Self.names {
      let here = records.values.filter {
        $0.track.isPublic && (name == "favorites" ? $0.favorite : $0.later)
      }.map(\.track)
      let there = before[name] ?? []
      let existing = Set(there)
      var seen = Set(here.map(\.id))
      added[name] = there.filter { id in
        Track(id: id, title: "", artist: "").isPublic && seen.insert(id).inserted
      }
      let new = here.filter { !existing.contains($0.id) }
      if !new.isEmpty {
        outgoing += new.count
        changed[name] = there + new.map(\.id)
        for t in new { send[t.id] = t }
      }
    }
    readDetails(snapshot)
  }
  private mutating func readDetails(_ data: Payload) {
    guard let rows = data["tracks"] as? Payload else { return }
    for (id, value) in rows {
      guard let row = value as? Payload, let title = row["title"] as? String else { continue }
      info[id] = Track(id: id, title: title, artist: row["author"] as? String ?? "Blu")
    }
  }
  static func review(_ account: String, _ records: [String: Record]) async throws -> CloudPlan {
    let data = try await request(base.appendingPathComponent("library/" + account))
    var plan = try CloudPlan(account: account, records: records, snapshot: data)
    let missing = Array(Set(plan.added.values.flatMap { $0 }).subtracting(plan.info.keys))
    for start in stride(from: 0, to: missing.count, by: 100) {
      let ids = Array(missing.dropFirst(start).prefix(100))
      let batch = try await request(
        base.appendingPathComponent("tracks/batch"), "POST", ["ids": ids])
      plan.readDetails(batch)
    }
    return plan
  }

  func batches() -> [Payload] {
    let keys = Array(send.keys)
    return stride(from: 0, to: keys.count, by: 100).map { first in
      let stamp = Int(Date().timeIntervalSince1970 * 1000)
      var meta = ["version": 5]
      let finalLists = first + 100 >= keys.count ? changed : [:]
      for name in finalLists.keys { meta[name] = stamp }
      let batch = Array(keys.dropFirst(first).prefix(100))
      var details = Payload()
      for id in batch {
        if let t = send[id] {
          details[id] =
            ["id": id, "title": t.title, "author": t.artist, "modified": stamp] as Payload
        }
      }
      return [
        "meta": meta, "addedOrUpdatedTracks": details, "addedTrackIds": batch,
        "updatedCollections": finalLists, "deletedTrackIds": [String](),
        "deletedCollectionNames": [String](),
      ] as Payload
    }
  }

  func push() async throws {
    let latest = try await request(Self.base.appendingPathComponent("library/" + account))
    guard try Self.lists(latest) == before else { throw URLError(.resourceUnavailable) }
    for batch in batches() {
      _ = try await request(Self.base.appendingPathComponent("sync/" + account), "PUT", batch)
    }
  }
  func apply(to records: inout [String: Record]) {
    for (name, ids) in added {
      for id in ids {
        let track = info[id] ?? Track(id: id, title: id, artist: "Blu")
        var record = records[id] ?? Record(track: track)
        if name == "favorites" { record.favorite = true } else { record.later = true }
        records[id] = record
      }
    }
  }
}

struct ArtistProfile: Decodable, Identifiable {
  struct Release: Decodable {
    let title, year: String
    let art: URL
  }
  let key, name: String
  let albums, tracks: [Release]
  var id: String { key }

  static let all: [ArtistProfile] = {
    guard
      let url = Bundle.main.url(
        forResource: "catalog", withExtension: "json", subdirectory: "artists"),
      let data = try? Data(contentsOf: url)
    else { return [] }
    return (try? JSONDecoder().decode([ArtistProfile].self, from: data)) ?? []
  }()

  static func artist(_ value: String) -> String {
    value.lowercased().replacingOccurrences(
      of: #"(\s*-\s*topic|vevo)$"#, with: "", options: .regularExpression
    )
    .trimmingCharacters(in: .whitespacesAndNewlines)
  }

  static func picks(_ entries: [Record], current: String?, saved: (Track) -> Bool) -> [Track] {
    var affinity = [String: Int]()
    for entry in entries where entry.favorite || entry.lastPlayed != nil {
      affinity[artist(entry.track.artist), default: 0] += entry.favorite ? 4 : 1
    }
    var scored = [(track: Track, score: Int)]()
    for entry in entries {
      let t = entry.track
      guard t.id != current else { continue }
      let local = entry.file != nil && saved(t)
      guard local || (t.isPublic && (entry.favorite || entry.later)) else { continue }
      let fresh = entry.lastPlayed == nil ? 10 : 0
      let score =
        fresh + (local ? 3 : 0) + (entry.favorite ? 2 : 0)
        + min(8, affinity[artist(t.artist), default: 0])
      scored.append((t, score))
    }
    return scored.sorted { lhs, rhs in
      lhs.score == rhs.score ? lhs.track.id < rhs.track.id : lhs.score > rhs.score
    }.prefix(6).map { $0.track }
  }
}
