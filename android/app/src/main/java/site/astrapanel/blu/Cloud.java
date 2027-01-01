package site.astrapanel.blu;

import java.io.*;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

// Only two public collections are merged. A failed read must never become an empty write.
final class Cloud {
  static final String[] NAMES = {"favorites", "listenLater"};
  static final String[] FLAGS = {"favorite", "later"};
  private static final String API = "https://api.ytify.workers.dev/";

  interface Endpoint {
    JSONObject call(String path, JSONObject body) throws Exception;
  }

  private final Endpoint endpoint;
  private final String account;
  private final Library db;
  private final JSONObject snapshot;
  private final Map<String, Track> local = new LinkedHashMap<>();
  private final Map<String, List<String>> remote = new LinkedHashMap<>();
  private final Map<String, Set<String>> additions = new LinkedHashMap<>();
  final Set<String> incoming = new LinkedHashSet<>(), outgoing = new LinkedHashSet<>();
  private final JSONObject metadata;
  int imports, exports;

  static String account(String email, String password) {
    return Navidrome.digest("SHA-256", email.trim().toLowerCase(Locale.ROOT) + "|" + password);
  }

  static JSONObject request(String path, JSONObject body) throws Exception {
    HttpURLConnection conn = (HttpURLConnection) Catalog.secure(API + path).openConnection();
    conn.setInstanceFollowRedirects(false);
    conn.setConnectTimeout(6000);
    conn.setReadTimeout(12000);
    conn.setUseCaches(false);
    try {
      if (body != null) {
        conn.setRequestMethod(path.equals("tracks/batch") ? "POST" : "PUT");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = conn.getOutputStream()) {
          out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
      }
      if (conn.getResponseCode() / 100 != 2) throw new IOException();
      if (path.startsWith("sync/")) return new JSONObject();
      try (InputStream in = conn.getInputStream();
          ByteArrayOutputStream out = new ByteArrayOutputStream()) {
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) {
          if (out.size() + n > 12 * 1024 * 1024) throw new IOException();
          out.write(buf, 0, n);
        }
        return new JSONObject(out.toString("UTF-8"));
      }
    } finally {
      conn.disconnect();
    }
  }

  Cloud(Library db, String account, Endpoint endpoint) throws Exception {
    this.endpoint = endpoint;
    this.db = db;
    this.account = account;
    snapshot = endpoint.call("library/" + account, null);
    JSONObject meta = snapshot.getJSONObject("meta");
    if (meta.getInt("version") != 5 || (meta.optLong("tracks") == 0 && !snapshot.has("trackIds")))
      throw new IOException("Existing web library required");
    metadata = snapshot.getJSONObject("tracks");
    for (int i = 0; i < NAMES.length; i++) {
      String name = NAMES[i];
      Set<String> cloud = new LinkedHashSet<>(), here = new LinkedHashSet<>();
      JSONArray server = snapshot.has(name) ? snapshot.getJSONArray(name) : new JSONArray();
      for (int n = 0; n < server.length(); n++) {
        if (!(server.get(n) instanceof String))
          throw new JSONException("Unknown collection format");
        cloud.add(server.getString(n));
      }
      for (Track t : db.collection(FLAGS[i])) {
        if (!t.publicTrack()) continue;
        local.put(t.id, t);
        here.add(t.id);
      }
      Set<String> add = new LinkedHashSet<>();
      for (String id : cloud)
        if (id.matches("[a-zA-Z0-9_-]{11}") && !here.contains(id)) add.add(id);
      incoming.addAll(add);
      imports += add.size();
      here.removeAll(cloud);
      outgoing.addAll(here);
      exports += here.size();
      additions.put(name, add);
      if (!here.isEmpty()) {
        List<String> merged = new ArrayList<>();
        for (int n = 0; n < server.length(); n++) merged.add(server.getString(n));
        merged.addAll(here);
        remote.put(name, merged);
      }
    }
    List<String> missing = new ArrayList<>();
    for (String id : incoming) if (!metadata.has(id) && !local.containsKey(id)) missing.add(id);
    for (int i = 0; i < missing.size(); i += 100) {
      JSONArray ids = new JSONArray(missing.subList(i, Math.min(missing.size(), i + 100)));
      JSONObject batch =
          endpoint.call("tracks/batch", new JSONObject().put("ids", ids)).getJSONObject("tracks");
      for (int n = 0; n < ids.length(); n++) {
        String id = ids.getString(n);
        if (batch.has(id)) metadata.put(id, batch.get(id));
      }
    }
  }

  void merge() throws Exception {
    JSONObject now = endpoint.call("library/" + account, null);
    if (now.getJSONObject("meta").getInt("version") != 5) throw new IOException("Invalid library");
    for (String name : NAMES)
      if (!Objects.equals(snapshot.optString(name), now.optString(name)))
        throw new IOException("Changed during review");
    if (exports > 0) {
      List<String> ids = new ArrayList<>(outgoing);
      for (int first = 0; first < ids.size(); first += 100) {
        JSONObject changed = new JSONObject(),
            tracks = new JSONObject(),
            meta = new JSONObject().put("version", 5);
        JSONArray added = new JSONArray();
        long stamp = System.currentTimeMillis();
        for (String id : ids.subList(first, Math.min(ids.size(), first + 100))) {
          Track t = local.get(id);
          tracks.put(
              id,
              new JSONObject()
                  .put("id", id)
                  .put("title", t.title)
                  .put("author", t.artist)
                  .put("modified", stamp));
          added.put(id);
        }
        // The worker accepts at most 100 new metadata records per request.
        if (first + 100 >= ids.size())
          for (String name : NAMES) {
            if (remote.containsKey(name)) {
              changed.put(name, new JSONArray(remote.get(name)));
              meta.put(name, stamp);
            }
          }
        endpoint.call(
            "sync/" + account,
            new JSONObject()
                .put("meta", meta)
                .put("addedOrUpdatedTracks", tracks)
                .put("addedTrackIds", added)
                .put("updatedCollections", changed)
                .put("deletedTrackIds", new JSONArray())
                .put("deletedCollectionNames", new JSONArray()));
      }
    }
    android.database.sqlite.SQLiteDatabase sql = db.getWritableDatabase();
    sql.beginTransaction();
    try {
      for (int i = 0; i < NAMES.length; i++)
        for (String id : additions.get(NAMES[i])) {
          JSONObject data = metadata.optJSONObject(id);
          Track track = local.get(id);
          if (track == null)
            track =
                new Track(
                    id,
                    data == null ? id : data.optString("title", id),
                    data == null ? "Blu" : data.optString("author", "Blu"));
          if (!db.marked(track, FLAGS[i])) db.toggle(track, FLAGS[i]);
        }
      sql.setTransactionSuccessful();
    } finally {
      sql.endTransaction();
    }
  }
}
