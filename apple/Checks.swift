import Foundation

@main struct Checks {
  static func main() throws {
    let linked = Track.fromShare("Demo https://example.org/?s=abcdefgh123")!
    precondition(linked.title == "Demo" && linked.id == "abcdefgh123" && linked.valid)
    precondition(Track.fromShare("https://example.org/?s=invalid") == nil)
    precondition(Catalog.origin("http://example.org") == nil)
    precondition(Catalog.origin("https://example.org/") != nil)
    let invalid = Track(id: "../unexpected", title: "", artist: "")
    precondition(!invalid.valid)
    let data = try JSONEncoder().encode(Record(track: linked, favorite: true, status: "Saved"))
    let saved = try JSONDecoder().decode(Record.self, from: data)
    precondition(saved.favorite && saved.status == "Saved" && saved.track == linked)
    let release = try JSONDecoder().decode(
      ArtistProfile.Release.self,
      from: Data(#"{"title":"Test","year":"2025","art":"https://example.com/cover.jpg"}"#.utf8))
    precondition(release.title == "Test")
    precondition(ArtistProfile.artist("Tems - Topic") == "tems")
    let second = Track(id: "00000000001", title: "New", artist: "Artist")
    let first = Record(track: linked, favorite: true, lastPlayed: Date())
    let later = Record(track: second, later: true)
    precondition(
      ArtistProfile.picks([first, later], current: nil, saved: { _ in false }) == [second, linked])
    precondition(
      ArtistProfile.picks([first, later], current: linked.id, saved: { _ in false }) == [second])
    let lyrics = Lyric.parse("[offset:100]\n[00:01.20][00:03.045]A\n[00:02]B")
    precondition(lyrics.map(\.ms) == [1100, 1900, 2945])
    let session = try NativeServer(
      server: "https://example.org/source", user: "me+test", salt: "test", token: "token",
      suffix: "0123456789abcdef")
    let privateItem = session.track(id: "folder:42", title: "Private", artist: "Test")!
    let url = try session.stream(privateItem)
    let raw = try session.original(privateItem)
    precondition(privateItem.valid && !privateItem.isPublic && raw == "folder:42")
    precondition(url.path == "/source/rest/stream.view" && url.absoluteString.contains("me%2Btest"))
    let imported = Track(id: "local-" + UUID().uuidString, title: "File", artist: "Local")
    precondition(Catalog.thumbnail(imported) == nil && Catalog.thumbnail(privateItem) == nil)
    precondition(Catalog.thumbnail(linked)?.path == "/vi/abcdefgh123/hqdefault.jpg")
    var records = [
      linked.id: saved, privateItem.id: Record(track: privateItem, favorite: true),
      imported.id: Record(track: imported, later: true),
    ]
    let remote = "abcdefgh124"
    let sample: Payload = [
      "meta": ["version": 5, "tracks": 1], "listenLater": [remote],
      "tracks": [remote: ["title": "Remote"]],
    ]
    let plan = try CloudPlan(account: "example", records: records, snapshot: sample)
    precondition(plan.incoming == 1 && plan.outgoing == 1)
    let batch = plan.batches()[0]
    precondition((batch["addedTrackIds"] as? [String]) == [linked.id])
    let encoded = try JSONSerialization.data(withJSONObject: batch)
    precondition(!String(decoding: encoded, as: UTF8.self).contains("Private"))
    plan.apply(to: &records)
    precondition(records[remote]?.later == true && records[remote]?.track.title == "Remote")
    precondition(records[imported.id]?.later == true && records[linked.id]?.status == "Saved")
    let empty: Payload = ["meta": ["version": 5, "tracks": 0]]
    precondition((try? CloudPlan.lists(empty)) == nil)
    print("Blu catalog, library, timing, private account and sync checks passed")
  }
}
