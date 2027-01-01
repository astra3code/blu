package site.astrapanel.blu;

public class TrackCheck {
  public static void main(String[] args) {
    Track t = Track.fromShare("Demo https://example.org/?s=abcdefgh123");
    assert t != null && t.title.equals("Demo") && t.id.equals("abcdefgh123");
    assert Track.fromShare("https://example.org/?s=invalid") == null;
    assert Track.imported("Demo", "Artist").local();
    assert !new Track("local-12345", "Title", "Artist").local();
    assert Track.clock(123000).equals("2:03");
    try {
      new Track("../file.mp3", "Invalid", "Artist");
      throw new AssertionError("A path was accepted as an id");
    } catch (IllegalArgumentException expected) {
    }
    System.out.println("Blu track checks passed");
  }
}
