package site.astrapanel.blu;

import android.net.Uri;
import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

// A server session lasts only for this process. Never serialize access tokens with tracks.
final class Navidrome {
  static volatile Navidrome session;
  final String server, username;
  private final String salt, token, prefix;

  static String digest(String algorithm, String input) {
    try {
      byte[] bytes =
          MessageDigest.getInstance(algorithm).digest(input.getBytes(StandardCharsets.UTF_8));
      StringBuilder hex = new StringBuilder();
      for (byte b : bytes) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
      return hex.toString();
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  Navidrome(String address, String name, String password) throws IOException {
    URL u = Catalog.secure(address);
    if (u.getQuery() != null
        || u.getRef() != null
        || address.contains("\\")
        || name.isEmpty()
        || password.isEmpty()) throw new IOException("Invalid account");
    server = u.toString().replaceFirst("/+$", "");
    username = name;
    salt = UUID.randomUUID().toString().replace("-", "");
    // Subsonic token authentication, matching the web client.
    token = digest("MD5", password + salt);
    prefix = "nd-" + digest("SHA-256", server + "\n" + name).substring(0, 16) + "-";
  }

  private Uri.Builder endpoint(String path) {
    return Uri.parse(server + "/rest/" + path + ".view")
        .buildUpon()
        .appendQueryParameter("u", username)
        .appendQueryParameter("t", token)
        .appendQueryParameter("s", salt)
        .appendQueryParameter("v", "1.16.1")
        .appendQueryParameter("c", "Blu")
        .appendQueryParameter("f", "json");
  }

  private JSONObject request(Uri.Builder uri) throws Exception {
    JSONObject r =
        new JSONObject(Catalog.json(uri.build().toString(), false))
            .getJSONObject("subsonic-response");
    if (!"ok".equals(r.optString("status"))) throw new IOException("Server rejected request");
    return r;
  }

  void ping() throws Exception {
    request(endpoint("ping"));
  }

  static Navidrome require(Track t) throws IOException {
    Navidrome account = session;
    if (account == null || !t.id.startsWith(account.prefix))
      throw new IOException("Connect to this library");
    return account;
  }

  private String song(Track t) throws IOException {
    if (!t.id.startsWith(prefix)) throw new IOException("Account changed");
    return new String(
        Base64.getUrlDecoder().decode(t.id.substring(prefix.length())), StandardCharsets.UTF_8);
  }

  private final android.util.LruCache<String, String> covers = new android.util.LruCache<>(400);

  String art(Track t) throws Exception {
    String raw = song(t);
    String cover = covers.get(t.id);
    if (cover == null)
      cover =
          request(endpoint("getSong").appendQueryParameter("id", raw))
              .getJSONObject("song")
              .optString("coverArt", raw);
    return endpoint("getCoverArt")
        .appendQueryParameter("id", cover)
        .appendQueryParameter("size", "600")
        .build()
        .toString();
  }

  String stream(Track t) throws IOException {
    return endpoint("stream")
        .appendQueryParameter("id", song(t))
        .appendQueryParameter("format", "raw")
        .build()
        .toString();
  }

  List<Track> search(String query) throws Exception {
    JSONObject result =
        request(
            endpoint("search3")
                .appendQueryParameter("query", query)
                .appendQueryParameter("songCount", "60")
                .appendQueryParameter("albumCount", "0")
                .appendQueryParameter("artistCount", "0"));
    return songs(result.getJSONObject("searchResult3").optJSONArray("song"));
  }

  List<Track> songs(JSONArray list) {
    List<Track> rows = new ArrayList<>();
    for (int i = 0; list != null && i < list.length(); i++) {
      JSONObject r = list.optJSONObject(i);
      if (r == null || r.optString("title").isEmpty() || r.optString("id").isEmpty()) continue;
      String key =
          Base64.getUrlEncoder()
              .withoutPadding()
              .encodeToString(r.optString("id").getBytes(StandardCharsets.UTF_8));
      if (key.length() <= 170 && !r.optString("coverArt").isEmpty())
        covers.put(prefix + key, r.optString("coverArt"));
      if (key.length() <= 170)
        rows.add(new Track(prefix + key, r.optString("title"), r.optString("artist", "Navidrome")));
    }
    return rows;
  }

  String lyrics(Track t) throws Exception {
    JSONObject data = request(endpoint("getLyricsBySongId").appendQueryParameter("id", song(t)));
    JSONArray versions = data.getJSONObject("lyricsList").getJSONArray("structuredLyrics");
    for (int i = 0; i < versions.length(); i++) {
      JSONObject version = versions.getJSONObject(i);
      if (!version.optBoolean("synced")) continue;
      JSONArray lines = version.getJSONArray("line");
      StringBuilder result = new StringBuilder();
      for (int j = 0; j < lines.length(); j++) {
        JSONObject line = lines.getJSONObject(j);
        int at = line.optInt("start", -1);
        if (at >= 0)
          result.append(
              String.format(
                  Locale.ROOT,
                  "[%02d:%02d.%03d]%s%n",
                  at / 60000,
                  at / 1000 % 60,
                  at % 1000,
                  line.optString("value")));
      }
      if (result.length() > 0) return result.toString();
    }
    throw new IOException("No timed lines");
  }
}
