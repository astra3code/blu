package site.astrapanel.blu;

import android.content.SharedPreferences;
import java.net.URL;
import java.util.*;
import org.json.*;

final class Chart {
  static final String FEED =
      "https://rss.marketingtools.apple.com/api/v2/tz/music/most-played/25/songs.json";
  final String name, artist, image;

  Chart(String title, String by, String cover) {
    name = title;
    artist = by;
    image = cover;
  }

  static List<Chart> parse(JSONArray rows) {
    List<Chart> entries = new ArrayList<>();
    for (int i = 0; i < rows.length() && entries.size() < 100; i++) {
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

  static final String WORLD =
      "https://music.apple.com/us/playlist/top-100-global/pl.d25f5d1181894928af76c85c967f8f31";
  static final long TTL = 6L * 60 * 60 * 1000;
  static final String WORLD_KEY = "chart.global", LOCAL_KEY = "chart.tz";

  // Read only the public chart rows. Never persist the page or any playback URLs.
  static List<Chart> global(String html) throws JSONException {
    int marker = html.indexOf("id=\"serialized-server-data\"");
    int start = marker < 0 ? -1 : html.indexOf('>', marker);
    int end = start < 0 ? -1 : html.indexOf("</script>", start);
    if (start < 0 || end < 0) throw new JSONException("Chart unavailable");
    JSONArray blocks = new JSONObject(html.substring(start + 1, end)).getJSONArray("data");
    for (int b = 0; b < blocks.length(); b++) {
      JSONObject block = blocks.optJSONObject(b);
      JSONObject data = block == null ? null : block.optJSONObject("data");
      JSONArray sections = data == null ? null : data.optJSONArray("sections");
      if (sections == null) continue;
      for (int i = 0; i < sections.length(); i++) {
        JSONObject section = sections.optJSONObject(i);
        JSONArray items = section == null ? null : section.optJSONArray("items");
        if (items == null) continue;
        JSONArray rows = new JSONArray();
        for (int n = 0; n < items.length() && n < 100; n++) {
          JSONObject song = items.optJSONObject(n);
          if (song == null
              || song.optString("artistName", "").isEmpty()
              || song.optString("title", "").isEmpty()) continue;
          JSONObject art = song.optJSONObject("artwork");
          JSONObject image = art == null ? null : art.optJSONObject("dictionary");
          String url =
              image == null
                  ? ""
                  : image
                      .optString("url", "")
                      .replace("{w}", "300")
                      .replace("{h}", "300")
                      .replace("{f}", "jpg");
          rows.put(
              new JSONObject()
                  .put("name", song.getString("title"))
                  .put("artistName", song.getString("artistName"))
                  .put("artworkUrl100", url));
        }
        if (rows.length() > 0) return parse(rows);
      }
    }
    return Collections.emptyList();
  }

  static List<Chart> cached(SharedPreferences prefs, String key) {
    try {
      return parse(new JSONArray(prefs.getString(key, "[]")));
    } catch (JSONException e) {
      return Collections.emptyList();
    }
  }

  static boolean fresh(SharedPreferences prefs, String key) {
    long age = System.currentTimeMillis() - prefs.getLong(key + ".updated", 0);
    return age >= 0 && age < TTL;
  }

  static List<Chart> fetch(SharedPreferences prefs, String key) throws Exception {
    List<Chart> entries =
        key.equals(WORLD_KEY)
            ? global(Catalog.json(WORLD, false))
            : parse(
                new JSONObject(Catalog.json(FEED, false))
                    .getJSONObject("feed")
                    .getJSONArray("results"));
    if (entries.isEmpty()) throw new java.io.IOException("No chart rows");
    JSONArray rows = new JSONArray();
    for (Chart entry : entries)
      rows.put(
          new JSONObject()
              .put("name", entry.name)
              .put("artistName", entry.artist)
              .put("artworkUrl100", entry.image));
    prefs
        .edit()
        .putString(key, rows.toString())
        .putLong(key + ".updated", System.currentTimeMillis())
        .apply();
    return entries;
  }
}
