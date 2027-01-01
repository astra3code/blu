import AVFoundation
import CryptoKit
import ImageIO
import MediaPlayer
import SwiftUI
import UniformTypeIdentifiers

@MainActor final class Library: ObservableObject {
  @Published var records: [String: Record] = [:]
  @Published var current: Track?
  @Published var queue = [Track]()
  @Published var playing = false
  @Published var loading = false
  @Published var seconds = 0.0
  @Published var duration = 0.0
  @Published var progress = [String: String]()
  @Published var message: String?
  @Published var results = [Track]()
  @Published var searching = false
  @Published var server = UserDefaults.standard.string(forKey: "server") ?? ""
  @Published private(set) var navidrome: NativeServer?
  @Published var privateSearch = false {
    didSet {
      lookup?.cancel()
      searching = false
      results = []
    }
  }
  private let player = AVPlayer()
  private var cursor = 0
  private var playback: Task<Void, Never>?
  private var lookup: Task<Void, Never>?
  private var observation: NSKeyValueObservation?
  private var timeObserver: Any?
  private var ended: NSObjectProtocol?
  private var transfers = [String: URLSessionDownloadTask]()
  private var observers = [String: NSKeyValueObservation]()
  private var work = [String: Task<Void, Never>]()
  private let root = FileManager.default.urls(
    for: .applicationSupportDirectory, in: .userDomainMask)[0]
    .appendingPathComponent("Blu", isDirectory: true)
  private var index: URL { root.appendingPathComponent("library.json") }

  init() {
    do {
      try FileManager.default.createDirectory(at: root, withIntermediateDirectories: true)
      if FileManager.default.fileExists(atPath: index.path) {
        records = try JSONDecoder().decode([String: Record].self, from: Data(contentsOf: index))
          .filter { $0.key == $0.value.track.id && $0.value.track.valid }
        for (id, row) in records where row.status == "Saving" {
          records[id]?.status = "Interrupted"
        }
      }
      for url in try FileManager.default.contentsOfDirectory(
        at: root, includingPropertiesForKeys: nil)
      where url.lastPathComponent.hasPrefix("partial-") {
        try? FileManager.default.removeItem(at: url)
      }
    } catch { message = "Could not read the saved library." }
    timeObserver = player.addPeriodicTimeObserver(
      forInterval: CMTime(seconds: 0.5, preferredTimescale: 600), queue: .main
    ) { [weak self] time in
      Task { @MainActor in
        guard let self, time.seconds.isFinite else { return }
        seconds = time.seconds
        let length = player.currentItem?.duration.seconds ?? 0
        duration = length.isFinite ? length : 0
        playing = player.timeControlStatus != .paused
      }
    }
    #if os(iOS)
      try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .default)
    #endif
    let center = MPRemoteCommandCenter.shared()
    center.playCommand.addTarget { [weak self] _ in
      Task { @MainActor in self?.resume() }
      return .success
    }
    center.pauseCommand.addTarget { [weak self] _ in
      Task { @MainActor in self?.pause() }
      return .success
    }
    center.nextTrackCommand.addTarget { [weak self] _ in
      Task { @MainActor in self?.skip(1) }
      return .success
    }
    center.previousTrackCommand.addTarget { [weak self] _ in
      Task { @MainActor in self?.skip(-1) }
      return .success
    }
    center.changePlaybackPositionCommand.addTarget { [weak self] event in
      guard let command = event as? MPChangePlaybackPositionCommandEvent else {
        return .commandFailed
      }
      Task { @MainActor in self?.seek(command.positionTime) }
      return .success
    }
  }

  func update(_ t: Track, _ change: (inout Record) -> Void) {
    var row = records[t.id] ?? Record(track: t)
    change(&row)
    records[t.id] = row
    persist()
  }

  private func persist() {
    do { try JSONEncoder().encode(records).write(to: index, options: .atomic) } catch {
      message = "Could not save the library. Check your available storage."
    }
  }

  func file(_ t: Track) -> URL? {
    guard let name = records[t.id]?.file, name.hasPrefix(t.id + "."), !name.contains("/") else {
      return nil
    }
    let url = root.appendingPathComponent(name)
    return FileManager.default.fileExists(atPath: url.path) ? url : nil
  }

  func find(_ query: String) {
    lookup?.cancel()
    results = []
    searching = true
    lookup = Task {
      do {
        let found: [Track]
        if privateSearch {
          guard let navidrome else { throw URLError(.userAuthenticationRequired) }
          found = try await navidrome.search(query)
        } else {
          found = try await Catalog.search(query, server: server)
        }
        try Task.checkCancellation()
        results = found
      } catch {
        if Task.isCancelled { return }
        message = "Search unavailable. Check your connection or server."
      }
      searching = false
    }
  }

  private func resolve(_ t: Track) async throws -> URL {
    if t.personal {
      guard let navidrome else { throw URLError(.userAuthenticationRequired) }
      return try navidrome.stream(t)
    }
    return try await Catalog.stream(t, server: server)
  }

  private func identifier(_ value: String) -> String {
    SHA256.hash(data: Data(value.utf8)).map { String(format: "%02x", $0) }.joined()
  }

  func connect(_ address: String, user: String, password: String) async throws {
    var server = address.trimmingCharacters(in: .whitespacesAndNewlines)
    while server.hasSuffix("/") { server.removeLast() }
    let salt = UUID().uuidString.replacingOccurrences(of: "-", with: "")
    // The Subsonic protocol specifies this token for legacy server compatibility.
    let token = Insecure.MD5.hash(data: Data((password + salt).utf8)).map {
      String(format: "%02x", $0)
    }.joined()
    let account = try NativeServer(
      server: server, user: user, salt: salt, token: token,
      suffix: String(identifier(server + "\n" + user).prefix(16)))
    _ = try await account.call("ping")
    try Task.checkCancellation()
    navidrome = account
    privateSearch = true
  }

  func disconnect() {
    navidrome = nil
    privateSearch = false
    if let t = current, t.personal && file(t) == nil {
      playback?.cancel()
      pause()
      observation = nil
      player.replaceCurrentItem(with: nil)
      loading = false
      current = nil
      MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
    }
    for row in records.values where row.track.personal && work[row.track.id] != nil {
      cancel(row.track)
    }
  }

  func review(_ user: String, password: String) async throws -> CloudPlan {
    let id = identifier(
      user.trimmingCharacters(in: .whitespacesAndNewlines).lowercased() + "|" + password)
    return try await CloudPlan.review(id, records)
  }
  func merge(_ plan: CloudPlan) async throws {
    try await plan.push()
    plan.apply(to: &records)
    try JSONEncoder().encode(records).write(to: index, options: .atomic)
  }

  func movieURL(_ t: Track) async throws -> URL {
    if t.local, let url = file(t) { return url }
    return try await Catalog.video(t, server: server)
  }

  private func textFile(_ t: Track) -> URL { root.appendingPathComponent(t.id + ".lrc") }

  func lyrics(_ t: Track) async -> [Lyric] {
    if let text = try? String(contentsOf: textFile(t), encoding: .utf8) {
      return Lyric.parse(text)
    }
    if t.personal, let navidrome {
      return (try? await navidrome.lyrics(t)) ?? []
    }
    return []
  }
  func importLyrics(_ url: URL, for t: Track) throws -> [Lyric] {
    let granted = url.startAccessingSecurityScopedResource()
    defer { if granted { url.stopAccessingSecurityScopedResource() } }
    let file = try FileHandle(forReadingFrom: url)
    defer { try? file.close() }
    guard let data = try file.read(upToCount: 524289), data.count <= 524288,
      let text = String(data: data, encoding: .utf8)
    else { throw URLError(.cannotDecodeContentData) }
    let lines = Lyric.parse(text)
    guard !lines.isEmpty else { throw URLError(.cannotParseResponse) }
    try data.write(to: textFile(t), options: .atomic)
    return lines
  }

  func bookmark() {
    if let t = current, seconds.isFinite, seconds > 0 && seconds < duration - 2 {
      update(t) { $0.position = seconds }
    }
  }

  func start(_ items: [Track], at index: Int) {
    guard items.indices.contains(index) else { return }
    bookmark()
    playback?.cancel()
    observation = nil
    if let ended { NotificationCenter.default.removeObserver(ended) }
    player.pause()
    player.replaceCurrentItem(with: nil)
    queue = items
    cursor = index
    let t = items[index]
    current = t
    seconds = 0
    duration = 0
    loading = true
    playing = false
    playback = Task {
      do {
        let source: URL
        if let cached = file(t) {
          source = cached
        } else {
          source = try await resolve(t)
        }
        try Task.checkCancellation()
        let item = AVPlayerItem(url: source)
        player.replaceCurrentItem(with: item)
        ended = NotificationCenter.default.addObserver(
          forName: .AVPlayerItemDidPlayToEndTime, object: item, queue: .main
        ) { [weak self] _ in
          Task { @MainActor in
            guard let self, self.player.currentItem === item else { return }
            self.update(t) { $0.position = 0 }
            self.seconds = 0
            if self.cursor + 1 < self.queue.count {
              self.skip(1)
            } else {
              self.player.pause()
              self.seek(0)
            }
          }
        }
        observation = item.observe(\.status, options: [.initial, .new]) { [weak self] item, _ in
          Task { @MainActor in
            guard let self, self.player.currentItem === item else { return }
            if item.status == .readyToPlay {
              self.loading = false
              let pos = self.records[t.id]?.position ?? 0
              if pos > 0 { self.seek(pos) }
              self.update(t) { $0.lastPlayed = Date() }
              self.resume()
            } else if item.status == .failed {
              self.loading = false
              self.message = "Unable to play this format."
            }
          }
        }
      } catch {
        guard !Task.isCancelled else { return }
        loading = false
        message = "Audio unavailable. Try a saved track or check the server."
      }
    }
  }

  func skip(_ step: Int) {
    guard !queue.isEmpty else { return }
    start(queue, at: (queue.count + cursor + step) % queue.count)
  }

  func resume() {
    guard player.currentItem?.status == .readyToPlay else {
      skip(0)
      return
    }
    #if os(iOS)
      try? AVAudioSession.sharedInstance().setActive(true)
    #endif
    player.play()
    playing = true
    nowPlaying()
  }

  func pause() {
    player.pause()
    playing = false
    bookmark()
    nowPlaying()
  }

  func seek(_ value: Double) {
    seconds = value
    player.seek(to: CMTime(seconds: value, preferredTimescale: 600))
    nowPlaying()
  }

  private func nowPlaying() {
    guard let t = current else { return }
    var meta: [String: Any] = [
      MPMediaItemPropertyTitle: t.title, MPMediaItemPropertyArtist: t.artist,
      MPNowPlayingInfoPropertyElapsedPlaybackTime: seconds,
      MPNowPlayingInfoPropertyPlaybackRate: playing ? 1.0 : 0.0,
    ]
    if let length = player.currentItem?.duration.seconds, length.isFinite {
      meta[MPMediaItemPropertyPlaybackDuration] = length
    }
    MPNowPlayingInfoCenter.default().nowPlayingInfo = meta
  }

  func remove(_ t: Track) {
    guard let url = file(t) else { return }
    do {
      try FileManager.default.removeItem(at: url)
      if current?.id == t.id {
        pause()
        observation = nil
        player.replaceCurrentItem(with: nil)
        current = nil
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
      }
      queue.removeAll { $0.id == t.id }
      cursor = queue.firstIndex { $0.id == current?.id } ?? 0
      update(t) { row in
        row.file = nil
        row.status = "Removed"
        row.attempt = Date()
        if t.local {
          row.favorite = false
          row.later = false
          row.lastPlayed = nil
        }
      }
    } catch { message = "Could not remove this copy." }
  }

  private func download(_ url: URL, to partial: URL, for t: Track) async throws {
    try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
      let transfer = URLSession.shared.downloadTask(with: url) { temp, response, error in
        do {
          if let error { throw error }
          guard let temp, let http = response as? HTTPURLResponse, http.statusCode == 200,
            http.url?.scheme == "https"
          else { throw URLError(.badServerResponse) }
          try FileManager.default.moveItem(at: temp, to: partial)
          continuation.resume()
        } catch { continuation.resume(throwing: error) }
      }
      observers[t.id] = transfer.progress.observe(\.completedUnitCount, options: .new) {
        [weak self] p, _ in
        let label =
          p.totalUnitCount > 0
          ? "\(min(99,Int(p.fractionCompleted*100)))%"
          : ByteCountFormatter.string(fromByteCount: p.completedUnitCount, countStyle: .file)
        Task { @MainActor in
          if self?.transfers[t.id] != nil { self?.progress[t.id] = label }
        }
      }
      transfers[t.id] = transfer
      transfer.resume()
    }
  }

  func cancel(_ t: Track) {
    work[t.id]?.cancel()
    transfers[t.id]?.cancel()
  }

  func addFile(_ url: URL) {
    let t = Track(
      id: "local-" + UUID().uuidString, title: url.deletingPathExtension().lastPathComponent,
      artist: "Imported audio")
    save(t, source: url)
  }

  func save(_ t: Track, source: URL? = nil) {
    guard work[t.id] == nil && file(t) == nil && t.valid else { return }
    update(t) {
      $0.attempt = Date()
      $0.status = "Saving"
    }
    progress[t.id] = "Preparing…"
    work[t.id] = Task {
      let ext = source?.pathExtension.lowercased() ?? (t.personal ? "mp3" : "m4a")
      let name = t.id + "." + ext
      let partial = root.appendingPathComponent("partial-" + name)
      defer {
        try? FileManager.default.removeItem(at: partial)
        work[t.id] = nil
        observers[t.id] = nil
        transfers[t.id] = nil
        progress[t.id] = nil
      }
      do {
        if let source {
          try await Task.detached {
            let accessed = source.startAccessingSecurityScopedResource()
            defer { if accessed { source.stopAccessingSecurityScopedResource() } }
            try FileManager.default.copyItem(at: source, to: partial)
          }.value
        } else {
          let url = try await resolve(t)
          try Task.checkCancellation()
          try await download(url, to: partial, for: t)
        }
        let tracks = try await AVURLAsset(url: partial).loadTracks(withMediaType: .audio)
        guard !tracks.isEmpty else { throw URLError(.cannotDecodeContentData) }
        try Task.checkCancellation()
        var dest = root.appendingPathComponent(name)
        try FileManager.default.moveItem(at: partial, to: dest)
        var flags = URLResourceValues()
        flags.isExcludedFromBackup = true
        try? dest.setResourceValues(flags)
        update(t) {
          $0.file = name
          $0.status = "Saved"
        }
      } catch {
        update(t) { $0.status = Task.isCancelled ? "Cancelled" : "Failed" }
        if !Task.isCancelled {
          message = "Could not save this file. Check its format and your storage."
        }
      }
    }
  }
}

actor Covers {
  static let shared = Covers()
  private let cache = NSCache<NSString, CGImage>()
  private let directory = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
    .appendingPathComponent("Blu-covers", isDirectory: true)
  init() {
    cache.totalCostLimit = 12 * 1024 * 1024
    try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
  }
  private func scaled(_ data: Data, publicTrack: Bool) -> CGImage? {
    guard data.count <= 4_194_304,
      let source = CGImageSourceCreateWithData(data as CFData, nil),
      let picture = CGImageSourceCreateThumbnailAtIndex(
        source, 0,
        [
          kCGImageSourceCreateThumbnailFromImageAlways: true,
          kCGImageSourceCreateThumbnailWithTransform: true,
          kCGImageSourceThumbnailMaxPixelSize: 720,
        ] as CFDictionary)
    else { return nil }
    if publicTrack && picture.width == 120 && picture.height == 90 { return nil }
    if publicTrack && picture.width * 3 == picture.height * 4 {
      let side = CGFloat(picture.width) * 9 / 16
      return picture.cropping(
        to: CGRect(
          x: (CGFloat(picture.width) - side) / 2, y: (CGFloat(picture.height) - side) / 2,
          width: side, height: side))
    }
    return picture
  }
  func load(_ t: Track, file: URL?, account: NativeServer?) async -> CGImage? {
    guard t.valid else { return nil }
    let key = t.id as NSString
    if let image = cache.object(forKey: key) { return image }
    let dest = directory.appendingPathComponent(t.id)
    var data = try? Data(contentsOf: dest)
    let cached = data != nil
    if data == nil, let file {
      let asset = AVURLAsset(url: file)
      if let metadata = try? await asset.load(.commonMetadata),
        let art = metadata.first(where: { $0.commonKey == .commonKeyArtwork })
      {
        data = try? await art.load(.dataValue)
      }
    }
    guard !Task.isCancelled else { return nil }
    if data == nil {
      if let url = Catalog.thumbnail(t) {
        data = try? await Catalog.picture(url)
      } else if t.personal, let account, let url = try? await account.artwork(t) {
        data = try? await Catalog.picture(url)
      }
    }
    guard let data, let image = scaled(data, publicTrack: t.isPublic) else { return nil }
    cache.setObject(image, forKey: key, cost: image.bytesPerRow * image.height)
    if !cached && !t.local {
      try? data.write(to: dest, options: .atomic)
      trim()
    }
    return image
  }
  private func trim() {
    let fm = FileManager.default
    guard
      let list = try? fm.contentsOfDirectory(
        at: directory, includingPropertiesForKeys: [.contentModificationDateKey, .fileSizeKey])
    else { return }
    var bytes = 0
    let entries = list.compactMap { url -> (URL, Date, Int)? in
      guard
        let values = try? url.resourceValues(forKeys: [.contentModificationDateKey, .fileSizeKey])
      else { return nil }
      return (url, values.contentModificationDate ?? .distantPast, values.fileSize ?? 0)
    }.sorted { $0.1 > $1.1 }
    for (url, _, size) in entries {
      bytes += size
      if bytes > 32 * 1024 * 1024 { try? fm.removeItem(at: url) }
    }
  }
}
