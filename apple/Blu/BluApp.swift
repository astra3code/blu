import ImageIO
import SwiftUI
import UniformTypeIdentifiers

@main struct BluApp: App {
  @StateObject private var library = Library()
  @Environment(\.scenePhase) private var phase
  var body: some Scene {
    WindowGroup {
      Home().environmentObject(library).preferredColorScheme(.dark).tint(.rose)
        .onChange(of: phase) { _, next in if next != .active { library.bookmark() } }
        #if os(macOS)
          .frame(minWidth: 780, minHeight: 560)
        #endif
    }
  }
}

extension Color {
  static let rose = Color(red: 0.965, green: 0.702, blue: 0.776)
  static let charcoal = Color(red: 0.11, green: 0.11, blue: 0.115)
}

enum Page: String, CaseIterable, Identifiable {
  case browse = "Browse"
  case favorites = "Favorites"
  case later = "Listen later"
  case recent = "Recent"
  case downloads = "Downloads"
  case history = "Download history"
  case queue = "Up next"
  var id: String { rawValue }
  var icon: String {
    switch self {
    case .browse: return "square.grid.2x2"
    case .favorites: return "heart"
    case .later: return "clock"
    case .recent: return "clock.arrow.circlepath"
    case .downloads: return "arrow.down.circle"
    case .history: return "list.bullet.rectangle"
    case .queue: return "music.note.list"
    }
  }
}

struct Home: View {
  @EnvironmentObject private var library: Library
  @State private var page: Page? = .browse
  @State private var query = ""
  @State private var submitted = false
  @State private var importing = false
  @State private var showPlayer = false
  @State private var settings = false
  @State private var server = ""
  @State private var removing: Track?
  @State private var compact: NavigationSplitViewColumn = .detail

  private var items: [Track] {
    let rows = Array(library.records.values)
    let latest = rows.sorted { ($0.attempt ?? .distantPast) > ($1.attempt ?? .distantPast) }
    let tracks: [Track]
    switch page ?? .browse {
    case .browse:
      return submitted
        ? library.results
        : rows.filter { $0.lastPlayed != nil }
          .sorted { ($0.lastPlayed ?? .distantPast) > ($1.lastPlayed ?? .distantPast) }.prefix(8)
          .map(\.track)
    case .recent:
      tracks = rows.filter { $0.lastPlayed != nil }
        .sorted { ($0.lastPlayed ?? .distantPast) > ($1.lastPlayed ?? .distantPast) }.map(\.track)
    case .favorites: tracks = rows.filter(\.favorite).map(\.track).sorted { $0.title < $1.title }
    case .later: tracks = rows.filter(\.later).map(\.track).sorted { $0.title < $1.title }
    case .downloads: tracks = latest.map(\.track).filter { library.file($0) != nil }
    case .history: tracks = latest.filter { $0.attempt != nil }.map(\.track)
    case .queue: tracks = library.queue
    }
    return query.isEmpty
      ? tracks
      : tracks.filter { ($0.title + " " + $0.artist).localizedCaseInsensitiveContains(query) }
  }

  var body: some View {
    NavigationSplitView(preferredCompactColumn: $compact) {
      List(Page.allCases, selection: $page) { p in
        NavigationLink(value: p) { Label(p.rawValue, systemImage: p.icon) }
      }.navigationTitle("Blu")
    } detail: {
      content.navigationTitle(page?.rawValue ?? "Browse")
        .toolbar {
          Button {
            importing = true
          } label: {
            Label("Import audio", systemImage: "plus")
          }
          Button {
            server = library.server
            settings = true
          } label: {
            Label("Settings", systemImage: "gearshape")
          }
        }
        .safeAreaInset(edge: .bottom) { mini }
    }
    .onChange(of: page) { _, _ in
      query = ""
      submitted = false
    }
    .fileImporter(
      isPresented: $importing, allowedContentTypes: [.audio], allowsMultipleSelection: true
    ) { outcome in
      do {
        let urls = try outcome.get()
        for url in urls { library.addFile(url) }
        page = .history
      } catch { library.message = error.localizedDescription }
    }
    .sheet(isPresented: $showPlayer) { PlayerView().environmentObject(library) }
    .alert("Invidious server", isPresented: $settings) {
      TextField("https://", text: $server)
      Button("Cancel", role: .cancel) {}
      Button("Save") {
        let value = server.trimmingCharacters(in: .whitespacesAndNewlines)
        guard value.isEmpty || Catalog.origin(value) != nil else {
          library.message = "Use a valid HTTPS server address."
          return
        }
        library.server = value
        UserDefaults.standard.set(value, forKey: "server")
      }
    } message: {
      Text("Leave blank to use public servers.")
    }
    .alert(
      "Blu",
      isPresented: Binding(
        get: { library.message != nil }, set: { if !$0 { library.message = nil } })
    ) {
      Button("OK", role: .cancel) { library.message = nil }
    } message: {
      Text(library.message ?? "")
    }
    .confirmationDialog(
      "Remove offline copy?",
      isPresented: Binding(
        get: { removing != nil },
        set: { if !$0 { removing = nil } }), presenting: removing
    ) { track in
      Button("Remove from Blu", role: .destructive) { library.remove(track) }
    }
  }

  private var content: some View {
    let tracks = items
    return ScrollView {
      LazyVStack(alignment: .leading, spacing: 18) {
        HStack {
          Image(systemName: "magnifyingglass")
          TextField(page == .browse ? "Search audio or paste a Blu link" : "Filter", text: $query)
            .textFieldStyle(.plain).onSubmit { if page == .browse { find(query) } }
          if !query.isEmpty {
            Button {
              query = ""
              submitted = false
            } label: {
              Image(systemName: "xmark.circle.fill")
            }
          }
        }.padding(14).background(.white.opacity(0.07), in: RoundedRectangle(cornerRadius: 16))
        if page == .browse && !submitted {
          Text("Explore genres").font(.title3.bold())
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 14) {
              ForEach(
                ["Bongo Flava", "Afrobeats", "Amapiano", "Hip-hop", "Swahili podcasts"], id: \.self
              ) { term in
                Button {
                  find(term)
                } label: {
                  VStack(alignment: .leading) {
                    GenreCover(name: term).frame(width: 140, height: 140)
                    Text(term).font(.headline)
                  }
                }.buttonStyle(.plain)
              }
            }
          }
          Text("Recently played").font(.title3.bold())
        }
        if page == .browse && submitted && library.searching {
          ProgressView("Searching…")
        } else if tracks.isEmpty {
          Text(submitted ? "No matching audio." : "No audio here yet.").foregroundStyle(.secondary)
          Button("Import audio") { importing = true }.buttonStyle(.bordered)
        } else {
          if page != .history {
            Button("Play all", systemImage: "play.fill") { library.start(tracks, at: 0) }
          }
          ForEach(tracks.indices, id: \.self) { i in row(tracks[i], tracks, i) }
        }
      }.padding(20)
    }.background(Color.charcoal)
  }

  private func find(_ value: String) {
    guard !value.isEmpty else { return }
    query = value
    submitted = true
    library.find(value)
  }

  private func row(_ t: Track, _ tracks: [Track], _ i: Int) -> some View {
    let record = library.records[t.id]
    let cached = library.file(t) != nil
    return HStack(spacing: 12) {
      Button {
        if page == .history { library.start([t], at: 0) } else { library.start(tracks, at: i) }
      } label: {
        HStack {
          Art(name: t.title).frame(width: 48, height: 48)
          VStack(alignment: .leading, spacing: 3) {
            Text(t.title).font(.headline).lineLimit(1)
            Text(t.artist).font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
            if page == .history, let record, let date = record.attempt {
              Text(record.status + " · " + date.formatted(date: .abbreviated, time: .shortened))
                .font(.caption)
            }
          }
          Spacer()
        }.contentShape(Rectangle())
      }.buttonStyle(.plain).disabled(page == .history && !cached)
      if let progress = library.progress[t.id] {
        Text(progress).font(.caption)
        Button("Cancel") { library.cancel(t) }
      } else if page == .history && !cached {
        Button(t.local ? "Import" : "Retry") {
          if t.local { importing = true } else { library.save(t) }
        }
      } else {
        if cached { Image(systemName: "checkmark.circle.fill").foregroundStyle(Color.rose) }
        Menu {
          Button(record?.favorite == true ? "Remove from favorites" : "Add to favorites") {
            library.update(t) { $0.favorite.toggle() }
          }
          Button(record?.later == true ? "Remove from Listen later" : "Listen later") {
            library.update(t) { $0.later.toggle() }
          }
          Button("Add to queue") { library.queue.append(t) }
          if cached {
            Button("Remove offline copy", role: .destructive) { removing = t }
          } else {
            Button("Save offline") { library.save(t) }
          }
          if !t.local, let url = URL(string: "https://youtu.be/" + t.id) { ShareLink(item: url) }
        } label: {
          Image(systemName: "ellipsis").frame(width: 36, height: 42)
        }.accessibilityLabel("More options")
      }
    }
  }

  @ViewBuilder private var mini: some View {
    if let t = library.current {
      HStack {
        Button {
          showPlayer = true
        } label: {
          HStack {
            Art(name: t.title).frame(width: 44, height: 44)
            VStack(alignment: .leading) {
              Text(t.title).font(.headline).lineLimit(1)
              Text(t.artist).font(.caption).lineLimit(1)
            }
            Spacer()
          }
        }.buttonStyle(.plain)
        if library.loading {
          ProgressView()
        } else {
          Button {
            library.playing ? library.pause() : library.resume()
          } label: {
            Image(systemName: library.playing ? "pause.fill" : "play.fill").frame(
              width: 44, height: 44)
          }
        }
        Button {
          library.skip(1)
        } label: {
          Image(systemName: "forward.end.fill").frame(width: 34, height: 44)
        }
      }.padding(12).background(.regularMaterial)
    }
  }
}

struct Art: View {
  let name: String
  var body: some View {
    let color = [Color.orange, .pink, .purple, .brown, .red][
      name.utf8.reduce(0) { ($0 + Int($1)) % 5 }]
    RoundedRectangle(cornerRadius: 16).fill(
      LinearGradient(
        colors: [color, .black.opacity(0.5)], startPoint: .topLeading, endPoint: .bottomTrailing)
    )
    .overlay { Image(systemName: "waveform").font(.title2).foregroundStyle(.white) }
  }
}

struct PlayerView: View {
  @EnvironmentObject private var library: Library
  @Environment(\.dismiss) var dismiss
  private func time(_ seconds: Double) -> String {
    String(format: "%d:%02d", Int(seconds) / 60, Int(seconds) % 60)
  }
  var body: some View {
    ScrollView {
      VStack(spacing: 22) {
        HStack {
          Button {
            dismiss()
          } label: {
            Image(systemName: "chevron.down")
          }
          Spacer()
          Text("Now playing").bold()
          Spacer()
        }
        if let t = library.current {
          Art(name: t.title).aspectRatio(1, contentMode: .fit).frame(maxWidth: 290)
          Text(t.title).font(.title2.bold()).lineLimit(2)
          Text(t.artist).foregroundStyle(.secondary)
          VStack {
            Slider(
              value: Binding(
                get: { min(library.seconds, max(1, library.duration)) }, set: library.seek),
              in: 0...max(1, library.duration)
            ).disabled(library.duration <= 0)
            HStack {
              Text(time(library.seconds))
              Spacer()
              Text(time(library.duration))
            }
            .font(.caption.monospacedDigit())
          }
          HStack(spacing: 38) {
            Button {
              library.skip(-1)
            } label: {
              Image(systemName: "backward.end.fill")
            }
            Button {
              library.playing ? library.pause() : library.resume()
            } label: {
              Image(systemName: library.playing ? "pause.circle.fill" : "play.circle.fill").font(
                .system(size: 64))
            }
            Button {
              library.skip(1)
            } label: {
              Image(systemName: "forward.end.fill")
            }
          }.font(.title).buttonStyle(.plain)
          if library.file(t) != nil {
            Label("On device", systemImage: "checkmark.circle.fill")
          } else if let progress = library.progress[t.id] {
            Button("Cancel · " + progress) { library.cancel(t) }
          } else {
            Button("Save offline") { library.save(t) }
          }
          if let message = library.message { Text(message).font(.footnote) }
        }
      }.padding(26)
    }.background(
      LinearGradient(
        colors: [Color.rose.opacity(0.4), .charcoal], startPoint: .top, endPoint: .bottom)
    )
    #if os(macOS)
      .frame(width: 430, height: 680)
    #endif
  }
}

struct GenreCover: View {
  let name: String
  private static let tiles: [String: CGImage] = {
    guard let url = Bundle.main.url(forResource: "covers", withExtension: "webp"),
      let source = CGImageSourceCreateWithURL(url as CFURL, nil),
      let image = CGImageSourceCreateImageAtIndex(source, 0, nil)
    else { return [:] }
    let width = image.width / 3
    var out = [String: CGImage]()
    for (key, n) in [
      "Bongo Flava": 1, "Afrobeats": 0, "Amapiano": 2, "Hip-hop": 5, "Swahili podcasts": 7,
    ] {
      out[key] = image.cropping(
        to: CGRect(x: (n % 3) * width, y: (n / 3) * width, width: width, height: width))
    }
    return out
  }()
  var body: some View {
    if let image = Self.tiles[name] {
      Image(decorative: image, scale: 1).resizable().clipShape(RoundedRectangle(cornerRadius: 16))
    } else {
      Art(name: name)
    }
  }
}
