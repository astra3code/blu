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
    print("Blu catalog and library checks passed")
  }
}
