import AVKit
import ImageIO
import SwiftUI
import UniformTypeIdentifiers

@main struct BluApp: App {
  @StateObject private var library = Library()
  @Environment(\.scenePhase) private var phase
  var body: some Scene {
    WindowGroup {
      LaunchView().environmentObject(library).preferredColorScheme(.dark).tint(.rose)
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
  @State private var credits = false
  @State private var connection: Connection?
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
          Menu {
            Button("Invidious server") {
              server = library.server
              settings = true
            }
            Button("Photo credits") { credits = true }
            Button("Sync with Blu web") { connection = .cloud }
            if library.navidrome == nil {
              Button("Connect Navidrome") { connection = .navidrome }
            } else {
              Button("Disconnect Navidrome") { library.disconnect() }
            }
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
    .onChange(of: library.privateSearch) { _, _ in
      query = ""
      submitted = false
      page = .browse
    }
    .sheet(item: $connection) { mode in AccountView(mode: mode).environmentObject(library) }
    .fileImporter(
      isPresented: $importing, allowedContentTypes: [.audio, .movie], allowsMultipleSelection: true
    ) { outcome in
      do {
        let urls = try outcome.get()
        for url in urls { library.addFile(url) }
        page = .history
      } catch { library.message = error.localizedDescription }
    }
    .sheet(isPresented: $showPlayer) { PlayerView().environmentObject(library) }
    .sheet(isPresented: $credits) {
      VStack(alignment: .leading) {
        Button("Done") { credits = false }
        ScrollView {
          if let file = Bundle.main.url(
            forResource: "credits", withExtension: "txt", subdirectory: "artists"),
            let info = try? String(contentsOf: file, encoding: .utf8)
          {
            Text(info).font(.callout).textSelection(.enabled)
          }
        }
      }.padding().frame(minWidth: 280, minHeight: 360)
    }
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
        if page == .browse && library.navidrome != nil {
          Picker("Search in", selection: $library.privateSearch) {
            Text("Public").tag(false)
            Text("Navidrome").tag(true)
          }.pickerStyle(.segmented)
        }
        HStack {
          Image(systemName: "magnifyingglass")
          TextField(
            page == .browse
              ? (library.privateSearch ? "Search Navidrome" : "Search audio or paste a Blu link")
              : "Filter", text: $query
          )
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
          if !library.privateSearch {
            Text("Featured artists").font(.title3.bold())
            Portraits(select: find)
          }
          let choices = ArtistProfile.picks(
            Array(library.records.values), current: library.current?.id
          ) { library.file($0) != nil }
          if !choices.isEmpty {
            Text("For you").font(.title3.bold())
            ScrollView(.horizontal, showsIndicators: false) {
              HStack(alignment: .top, spacing: 14) {
                ForEach(choices.indices, id: \.self) { index in
                  let song = choices[index]
                  Button {
                    library.start(choices, at: index)
                  } label: {
                    VStack(alignment: .leading, spacing: 6) {
                      TrackCover(track: song).frame(width: 136, height: 136)
                      Text(song.title).font(.headline).lineLimit(1)
                      Text(song.artist).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }.frame(width: 136, alignment: .leading)
                  }.buttonStyle(.plain)
                }
              }
            }
          }
          if !tracks.isEmpty { Text("Recently played").font(.title3.bold()) }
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
          TrackCover(track: t).frame(width: 48, height: 48)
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
          if t.isPublic, let url = URL(string: "https://youtu.be/" + t.id) { ShareLink(item: url) }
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
            TrackCover(track: t).frame(width: 44, height: 44)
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

struct LaunchView: View {
  @Environment(\.accessibilityReduceMotion) private var reduced
  @State private var launching = true
  var body: some View {
    Home().overlay {
      if launching && !reduced {
        ZStack {
          Color.charcoal.ignoresSafeArea()
          RadialGradient(
            colors: [Color.rose.opacity(0.15), Color.clear], center: .center, startRadius: 0,
            endRadius: 220)
          VStack(spacing: 16) {
            HStack(spacing: 6) {
              ForEach([18, 44, 64, 34, 16], id: \.self) { size in
                Capsule().fill(Color.rose).frame(width: 8, height: CGFloat(size))
              }
            }
            Text("Blu").font(.largeTitle.bold())
          }
        }.allowsHitTesting(false).accessibilityHidden(true).transition(.opacity)
      }
    }.task {
      if !reduced { try? await Task.sleep(for: .milliseconds(330)) }
      withAnimation(reduced ? nil : .easeOut(duration: 0.22)) { launching = false }
    }
  }
}

struct ArtistPhoto: View {
  let key: String
  var body: some View {
    Group {
      if let url = Bundle.main.url(forResource: key, withExtension: "jpg", subdirectory: "artists"),
        let source = CGImageSourceCreateWithURL(url as CFURL, nil),
        let image = CGImageSourceCreateImageAtIndex(source, 0, nil)
      {
        Image(decorative: image, scale: 1).resizable().scaledToFill()
      } else {
        Color.rose.opacity(0.15).overlay { Image(systemName: "music.mic") }
      }
    }
  }
}

struct PerformerSheet: View {
  let artist: ArtistProfile
  let select: (String) -> Void
  @EnvironmentObject private var library: Library
  @Environment(\.dismiss) private var dismiss
  private var saved: [Track] {
    let key = ArtistProfile.artist(artist.name)
    return library.records.values.map(\.track).filter {
      ArtistProfile.artist($0.artist) == key && library.file($0) != nil
    }.sorted { $0.title < $1.title }
  }
  private func open(_ title: String) {
    dismiss()
    select(title.isEmpty ? artist.name : artist.name + " " + title)
  }
  private func release(_ entry: ArtistProfile.Release, album: Bool) -> some View {
    Button {
      open(entry.title)
    } label: {
      let layout =
        album
        ? AnyLayout(VStackLayout(alignment: .leading, spacing: 8))
        : AnyLayout(HStackLayout(spacing: 12))
      layout {
        AsyncImage(url: entry.art) { phase in
          if let image = phase.image {
            image.resizable().scaledToFill()
          } else {
            ArtistPhoto(key: artist.key)
          }
        }
        .frame(width: album ? 132 : 52, height: album ? 132 : 52)
        .clipShape(RoundedRectangle(cornerRadius: 12))
        VStack(alignment: .leading, spacing: 4) {
          Text(entry.title).font(.headline).lineLimit(2)
          Text(entry.year).font(.caption).foregroundStyle(.secondary)
        }
        if !album {
          Spacer()
          Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
        }
      }.frame(width: album ? 132 : nil, alignment: .leading).contentShape(Rectangle())
    }.buttonStyle(.plain)
  }
  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(alignment: .leading, spacing: 16) {
          HStack(spacing: 16) {
            ArtistPhoto(key: artist.key).frame(width: 86, height: 86).clipShape(Circle())
            VStack(alignment: .leading, spacing: 8) {
              Text(artist.name).font(.title2.bold())
              Button("Search artist") { open("") }.buttonStyle(.borderedProminent).tint(.rose)
                .foregroundStyle(.black)
            }
          }
          let matches = saved
          if !matches.isEmpty {
            Text("On device").font(.title3.bold())
            ForEach(matches.indices, id: \.self) { i in
              Button {
                dismiss()
                library.start(matches, at: i)
              } label: {
                Label(matches[i].title, systemImage: "play.circle.fill").frame(minHeight: 44)
              }
            }
          }
          Text("Albums & EPs").font(.title3.bold())
          ScrollView(.horizontal, showsIndicators: false) {
            HStack(alignment: .top, spacing: 14) {
              ForEach(artist.albums.indices, id: \.self) { i in
                release(artist.albums[i], album: true)
              }
            }
          }
          Text("Track picks").font(.title3.bold())
          Text("Apple Music catalog · Select a title to search Blu").font(.footnote)
            .foregroundStyle(.secondary)
          ForEach(artist.tracks.indices, id: \.self) { i in release(artist.tracks[i], album: false)
          }
        }.padding(20)
      }
      .background(
        LinearGradient(
          colors: [Color.rose.opacity(0.23), .charcoal], startPoint: .top, endPoint: .center)
      )
      .toolbar {
        ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
      }
    }
    #if os(macOS)
      .frame(minWidth: 540, minHeight: 610)
    #endif
  }
}

struct Portraits: View {
  @State private var selected: ArtistProfile?
  let select: (String) -> Void
  private let people = [
    ("diamond", "Diamond Platnumz"), ("tems", "Tems"), ("alikiba", "Alikiba"),
    ("ayra", "Ayra Starr"), ("nandy", "Nandy"), ("burna", "Burna Boy"),
  ]
  var body: some View {
    ScrollView(.horizontal, showsIndicators: false) {
      HStack(alignment: .top, spacing: 12) {
        ForEach(people.indices, id: \.self) { i in
          let person = people[i]
          Button {
            if let profile = ArtistProfile.all.first(where: { $0.key == person.0 }) {
              selected = profile
            } else {
              select(person.1)
            }
          } label: {
            VStack(spacing: 8) {
              ArtistPhoto(key: person.0).frame(width: 86, height: 86).clipShape(Circle())
              Text(person.1).font(.subheadline.weight(.medium)).multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
            }.frame(width: 98)
          }.buttonStyle(.plain)
        }
      }
    }.sheet(item: $selected) { profile in PerformerSheet(artist: profile, select: select) }
  }
}

struct TrackCover: View {
  let track: Track
  @EnvironmentObject private var library: Library
  @State private var picture: CGImage?
  var body: some View {
    GeometryReader { geo in
      Group {
        if let picture {
          Image(decorative: picture, scale: 1).resizable().scaledToFill()
        } else {
          Color.rose.opacity(0.12).overlay {
            Image(systemName: "waveform").foregroundStyle(Color.rose)
          }
        }
      }.frame(width: geo.size.width, height: geo.size.height)
        .clipShape(RoundedRectangle(cornerRadius: min(22, geo.size.width * 0.22)))
    }.task(id: track.id) {
      picture = nil
      let value = await Covers.shared.load(
        track, file: library.file(track), account: library.navidrome)
      if !Task.isCancelled { picture = value }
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
          PlayerPanel(track: t).id(t.id)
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

enum Connection: String, Identifiable {
  case navidrome = "Connect Navidrome"
  case cloud = "Sync with Blu web"
  var id: String { rawValue }
}

struct AccountView: View {
  @EnvironmentObject private var library: Library
  @Environment(\.dismiss) private var dismiss
  let mode: Connection
  @State private var address = ""
  @State private var user = ""
  @State private var password = ""
  @State private var status = ""
  @State private var plan: CloudPlan?
  @State private var busy = false

  var body: some View {
    VStack(alignment: .leading, spacing: 18) {
      Text(mode.rawValue).font(.title2.bold())
      if let plan {
        Text("Add \(plan.incoming) here and \(plan.outgoing) to your web library?")
        Text(
          "Only public Favorites and Listen later items will be merged. This can restore previously removed items."
        )
        .foregroundStyle(.secondary)
      } else {
        if mode == .navidrome {
          TextField("HTTPS server", text: $address)
          Text("Sign in for this session to search your server and save audio offline.")
        } else {
          Text(
            "Review additions to Favorites and Listen later. Private tracks, files and history stay on this device."
          )
        }
        TextField(mode == .navidrome ? "Username" : "Blu account email", text: $user)
          .autocorrectionDisabled()
          #if os(iOS)
            .textInputAutocapitalization(.never)
          #endif
        SecureField("Password", text: $password)
      }
      if !status.isEmpty { Text(status).font(.callout).foregroundStyle(Color.rose) }
      if busy { ProgressView() }
      HStack {
        Button("Cancel") { dismiss() }
        Spacer()
        Button(plan != nil ? "Merge" : mode == .navidrome ? "Connect" : "Review additions") {
          perform()
        }
        .buttonStyle(.borderedProminent)
        .disabled(
          plan == nil
            && (user.isEmpty || password.isEmpty || (mode == .navidrome && address.isEmpty)))
      }
    }.padding(24).textFieldStyle(.roundedBorder).disabled(busy).interactiveDismissDisabled(busy)
      #if os(macOS)
        .frame(width: 400)
      #endif
  }

  private func perform() {
    busy = true
    status = ""
    let name = user.trimmingCharacters(in: .whitespacesAndNewlines)
    let secret = password
    password = ""
    Task { @MainActor in
      defer { busy = false }
      do {
        if let plan {
          try await library.merge(plan)
          dismiss()
        } else if mode == .navidrome {
          try await library.connect(address, user: name, password: secret)
          dismiss()
        } else {
          let proposal = try await library.review(name, password: secret)
          if proposal.incoming + proposal.outgoing == 0 {
            status = "Collections are up to date."
          } else {
            plan = proposal
          }
        }
      } catch {
        status =
          mode == .navidrome
          ? "Check the server and your account."
          : "Could not sync. Check your existing web account and review again."
        plan = nil
      }
    }
  }
}

struct PlayerPanel: View {
  let track: Track
  @EnvironmentObject private var library: Library
  @State private var tab = 0

  var body: some View {
    VStack(spacing: 14) {
      Picker("View", selection: $tab) {
        Text("Audio").tag(0)
        if !track.personal { Text("Video").tag(1) }
        Text("Lyrics").tag(2)
      }.pickerStyle(.segmented)
      switch tab {
      case 1: Picture(track: track)
      case 2: Words(track: track)
      default:
        TrackCover(track: track).aspectRatio(1, contentMode: .fit).frame(maxWidth: 290)
          #if os(iOS)
            .simultaneousGesture(
              DragGesture(minimumDistance: 20).onEnded { value in
                let delta = value.translation
                if library.queue.count > 1 && abs(delta.width) >= 64
                  && abs(delta.width) > 1.7 * abs(delta.height)
                {
                  library.skip(delta.width < 0 ? 1 : -1)
                }
              })
          #endif
      }
    }
  }
}

struct Picture: View {
  @EnvironmentObject private var library: Library
  let track: Track
  @State private var movie: AVPlayer?
  @State private var failed = false
  var body: some View {
    Group {
      if failed {
        Text("No playable video for this item.").foregroundStyle(.secondary)
      } else if let movie {
        VideoPlayer(player: movie).allowsHitTesting(false).accessibilityHidden(true)
      } else {
        ProgressView("Preparing video…")
      }
    }
    .aspectRatio(16 / 9, contentMode: .fit).frame(maxWidth: .infinity, minHeight: 140)
    .clipShape(RoundedRectangle(cornerRadius: 18))
    .task {
      do {
        let url = try await library.movieURL(track)
        let asset = AVURLAsset(url: url)
        let video = try await asset.loadTracks(withMediaType: .video)
        guard !video.isEmpty else { throw URLError(.cannotDecodeContentData) }
        try Task.checkCancellation()
        let player = AVPlayer(playerItem: AVPlayerItem(asset: asset))
        player.isMuted = true
        movie = player
        follow()
      } catch { if !Task.isCancelled { failed = true } }
    }
    .onChange(of: library.seconds) { _, _ in follow() }
    .onChange(of: library.playing) { _, _ in follow() }
    .onDisappear {
      movie?.pause()
      movie = nil
    }
  }
  private func follow() {
    guard let movie else { return }
    if movie.currentItem?.status == .failed {
      failed = true
      movie.pause()
      return
    }
    if abs(movie.currentTime().seconds - library.seconds) > 0.65 {
      movie.seek(to: CMTime(seconds: library.seconds, preferredTimescale: 600))
    }
    if library.playing {
      if movie.timeControlStatus == .paused { movie.play() }
    } else {
      movie.pause()
    }
  }
}

struct Words: View {
  @EnvironmentObject private var library: Library
  let track: Track
  @State private var importing = false
  @State private var lines = [Lyric]()
  @State private var error = false
  private var active: Int? { lines.lastIndex { $0.ms <= Int(library.seconds * 1000) } }

  var body: some View {
    VStack {
      if !lines.isEmpty {
        ScrollViewReader { proxy in
          ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
              ForEach(lines.indices, id: \.self) { i in
                Button {
                  library.seek(Double(lines[i].ms) / 1000)
                } label: {
                  Text(lines[i].text).font(.title3.bold())
                    .foregroundStyle(i == active ? Color.rose : Color.white.opacity(0.7))
                    .multilineTextAlignment(.leading)
                }.buttonStyle(.plain).id(i)
              }
            }
          }.frame(height: 220)
            .onChange(of: active, initial: true) { _, index in
              if let index { proxy.scrollTo(index, anchor: .center) }
            }
        }
      } else {
        Text("Import a timed lyrics file for this track.").foregroundStyle(.secondary)
      }
      if error { Text("Choose a UTF-8 LRC file under 512 KB with timestamps.").font(.caption) }
      Button("Import LRC") { importing = true }
    }
    .task {
      let result = await library.lyrics(track)
      if !Task.isCancelled && lines.isEmpty { lines = result }
    }
    .fileImporter(
      isPresented: $importing, allowedContentTypes: [UTType(filenameExtension: "lrc") ?? .data]
    ) { result in
      do {
        lines = try library.importLyrics(result.get(), for: track)
        error = false
      } catch { self.error = true }
    }
  }
}
