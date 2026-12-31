package site.astrapanel.blu;

import android.content.Context;
import java.io.*;
import java.util.*;
import org.json.*;

final class Discovery {
  static final class Release {
    final String title, year, art;

    Release(JSONObject row) throws JSONException {
      title = row.getString("title");
      year = row.getString("year");
      art = row.getString("art");
    }
  }

  static final class Artist {
    final String name, key;
    final List<Release> albums, tracks;

    Artist(JSONObject row) throws JSONException {
      key = row.getString("key");
      name = row.getString("name");
      albums = releases(row.getJSONArray("albums"));
      tracks = releases(row.getJSONArray("tracks"));
    }

    private List<Release> releases(JSONArray items) throws JSONException {
      List<Release> list = new ArrayList<>();
      for (int i = 0; i < items.length(); i++) list.add(new Release(items.getJSONObject(i)));
      return list;
    }
  }

  static List<Artist> load(Context c) {
    List<Artist> result = new ArrayList<>();
    try (Scanner file = new Scanner(c.getAssets().open("artists/catalog.json"), "UTF-8")) {
      JSONArray rows = new JSONArray(file.useDelimiter("\\A").next());
      for (int i = 0; i < rows.length(); i++) result.add(new Artist(rows.getJSONObject(i)));
    } catch (Exception ignored) {
    }
    return result;
  }

  static String name(String artist) {
    return artist
        .trim()
        .replaceFirst("(?i)(\\s*-\\s*topic|vevo)$", "")
        .trim()
        .toLowerCase(Locale.ROOT);
  }

  static Artist lookup(List<Artist> artists, String author) {
    String key = name(author);
    for (Artist artist : artists) if (key.equals(name(artist.name))) return artist;
    return null;
  }

  static List<Track> collection(Library db) {
    boolean history = db.prefs.getBoolean("history", true);
    Map<String, Track> items = new LinkedHashMap<>();
    for (String flag :
        history ? new String[] {"favorite", "later", "played"} : new String[] {"favorite", "later"})
      for (Track t : db.collection(flag)) items.put(t.id, t);
    for (Track t : db.saved()) items.put(t.id, t);
    return new ArrayList<>(items.values());
  }

  // Only local list positions are used, never a remote recommendation service.
  static List<Track> picks(
      List<Track> favorites,
      List<Track> later,
      List<Track> recent,
      List<Track> saved,
      String now,
      boolean offline) {
    Set<String> offlineIds = new HashSet<>(), seen = new HashSet<>(), stars = new HashSet<>();
    Map<String, Integer> affinity = new HashMap<>();
    Map<String, Track> pool = new LinkedHashMap<>();
    for (Track t : saved) {
      offlineIds.add(t.id);
      pool.put(t.id, t);
    }
    for (Track t : favorites) {
      stars.add(t.id);
      affinity.merge(name(t.artist), 4, Integer::sum);
      pool.put(t.id, t);
    }
    for (Track t : later) pool.put(t.id, t);
    for (int i = 0; i < recent.size(); i++) {
      Track t = recent.get(i);
      seen.add(t.id);
      if (i < 24) affinity.merge(name(t.artist), 2, Integer::sum);
    }
    List<Track> choices = new ArrayList<>();
    Map<String, Integer> score = new HashMap<>();
    for (Track t : pool.values()) {
      boolean onDevice = offlineIds.contains(t.id);
      if (t.id.equals(now) || (!onDevice && (offline || !t.publicTrack()))) continue;
      int points =
          (seen.contains(t.id) ? 0 : 10)
              + (onDevice ? 3 : 0)
              + (stars.contains(t.id) ? 2 : 0)
              + Math.min(8, affinity.getOrDefault(name(t.artist), 0));
      choices.add(t);
      score.put(t.id, points);
    }
    choices.sort((a, b) -> Integer.compare(score.get(b.id), score.get(a.id)));
    return new ArrayList<>(choices.subList(0, Math.min(choices.size(), 8)));
  }
}
