import AVFoundation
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
        let found = try await Catalog.search(query, server: server)
        try Task.checkCancellation()
        results = found
      } catch {
        if Task.isCancelled { return }
        message = "Search unavailable. Check your connection or server."
      }
      searching = false
    }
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
          source = try await Catalog.stream(t, server: server)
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
      let ext = source?.pathExtension.lowercased() ?? "m4a"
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
          let url = try await Catalog.stream(t, server: server)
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
