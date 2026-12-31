package site.astrapanel.blu;

import android.graphics.Bitmap;
import java.net.URL;
import java.util.*;
import org.json.*;

final class Chart {
  static final String FEED =
      "https://rss.marketingtools.apple.com/api/v2/tz/music/most-played/25/songs.json";
  final String name, artist, image;
  Bitmap artwork;

  private Chart(String title, String by, String cover) {
    name = title;
    artist = by;
    image = cover;
  }

  static List<Chart> parse(JSONArray rows) {
    List<Chart> entries = new ArrayList<>();
    for (int i = 0; i < rows.length() && entries.size() < 4; i++) {
      JSONObject row = rows.optJSONObject(i);
      if (row == null) continue;
      String title = row.optString("name", "").trim(),
          artist = row.optString("artistName", "").trim();
      if (title.isEmpty() || artist.isEmpty()) continue;
      String cover = null;
      try {
        URL url = Catalog.secure(row.optString("artworkUrl100"));
        if (url.getHost().matches("is[0-9]+(-ssl)?\\.mzstatic\\.com")
            && url.getPort() == -1
            && url.getQuery() == null
            && url.getRef() == null
            && url.getPath().matches(".+\\.(jpg|png|webp|jpeg)")) cover = url.toString();
      } catch (Exception ignored) {
      }
      entries.add(new Chart(title, artist, cover));
    }
    return entries;
  }
}
