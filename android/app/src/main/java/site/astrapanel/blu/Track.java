package site.astrapanel.blu;

import java.io.Serializable;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Track implements Serializable {
  private static final long serialVersionUID = 1L;
  private static final Pattern LINK =
      Pattern.compile("(?:[?&](?:s|v)=|youtu\\.be/|/s/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])");
  final String id, title, artist;

  Track(String id, String title, String artist) {
    if (!id.matches("[a-zA-Z0-9_-]{11}|local-[a-f0-9-]{36}|nd-[a-f0-9]{16}-[a-zA-Z0-9_-]{1,170}"))
      throw new IllegalArgumentException("Invalid audio id");
    this.id = id;
    this.title = title;
    this.artist = artist;
  }

  boolean local() {
    return id.length() == 42 && id.startsWith("local-");
  }

  boolean privateTrack() {
    return id.length() > 11 && id.startsWith("nd-");
  }

  boolean publicTrack() {
    return id.length() == 11;
  }

  static Track fromShare(String text) {
    Matcher m = LINK.matcher(text);
    if (!m.find()) return null;
    String title = text.replaceAll("https?://\\S+", "").trim();
    return new Track(m.group(1), title.isEmpty() ? m.group(1) : title, "Blu");
  }

  static Track imported(String name, String artist) {
    return new Track("local-" + UUID.randomUUID(), name, artist);
  }

  static String clock(int ms) {
    int seconds = Math.max(0, ms / 1000);
    return (seconds / 60) + ":" + (seconds % 60 < 10 ? "0" : "") + seconds % 60;
  }
}
