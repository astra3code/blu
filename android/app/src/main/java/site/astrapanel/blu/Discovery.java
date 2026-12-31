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
      if (i < 24 && t.publicTrack()) pool.putIfAbsent(t.id, t);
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
    return new ArrayList<>(choices.subList(0, Math.min(choices.size(), 24)));
  }

  static String songKey(String title, String artist) {
    String by = name(artist);
    String song = title.toLowerCase(Locale.ROOT);
    if (song.startsWith(by + " - ")) song = song.substring(by.length() + 3);
    return by
        + "|"
        + song.replaceAll("(?i)\\s*\\([^)]*(official|lyrics|audio|video|visualizer)[^)]*\\)", "")
            .replaceAll("[^\\p{L}\\p{N}]", "");
  }

  // Never start an unrelated first search result or an alternate version.
  static Track match(Chart pick, List<Track> rows) {
    String by = name(pick.artist);
    String key = songKey(pick.name, by);
    for (Track row : rows) {
      if (!row.publicTrack()) continue;
      String artist = name(row.artist);
      if (!artist.equals(by)
          && !artist.replaceAll("\\s+", "").equals(by.replaceAll("\\s+", "") + "official"))
        continue;
      if (key.equals(songKey(row.title, by))) return row;
    }
    return null;
  }

  static final class Pick {
    final Track track;
    final Chart entry;

    Pick(Track t) {
      track = t;
      entry = new Chart(t.title, t.artist, null);
    }

    Pick(Chart row) {
      track = null;
      entry = row;
    }
  }

  static List<Pick> mix(
      List<Track> library,
      List<Chart> global,
      List<Chart> local,
      List<Artist> profiles,
      Track current,
      boolean discover,
      int rotation) {
    List<Pick> result = new ArrayList<>();
    Set<String> seen = new HashSet<>();
    if (current != null) seen.add(songKey(current.title, current.artist));
    Set<String> familiar = new HashSet<>();
    for (Track t : library) {
      if (seen.add(songKey(t.title, t.artist))) result.add(new Pick(t));
      familiar.add(name(t.artist));
    }
    if (!discover) return result;
    List<Chart> pool = new ArrayList<>();
    for (int n = 0; n < Math.max(global.size(), local.size()); n++) {
      // Keep the first five global hits on their own chart shelf.
      if (n < global.size())
        pool.add(global.get((n + (global.size() >= 25 ? 5 : 0)) % global.size()));
      if (n < local.size()) pool.add(local.get(n));
    }
    // Artist picks keep the shelf useful on first launch and when feeds are down.
    for (int i = 0; i < 4; i++)
      for (Artist a : profiles)
        if (a.tracks.size() > i) {
          Release r = a.tracks.get(i);
          pool.add(new Chart(r.title, a.name, r.art));
        }
    if (rotation > 0) Collections.rotate(pool, -rotation * 7);
    pool.sort(Comparator.comparingInt(r -> familiar.contains(name(r.artist)) ? 0 : 1));
    List<Pick> extra = new ArrayList<>();
    Map<String, Integer> counts = new HashMap<>();
    for (Chart row : pool) {
      String key = name(row.artist);
      if (counts.getOrDefault(key, 0) >= 4 || !seen.add(songKey(row.name, row.artist))) continue;
      counts.merge(key, 1, Integer::sum);
      extra.add(new Pick(row));
    }
    // Keep the first two library items up front, then blend in discovery.
    int target = Math.min(24, result.size() + extra.size());
    int pos = Math.min(2, result.size());
    for (Pick pick : extra) {
      if (pos >= target) break;
      result.add(pos, pick);
      pos = Math.min(result.size(), pos + 2);
    }
    return new ArrayList<>(result.subList(0, Math.min(target, result.size())));
  }
}
