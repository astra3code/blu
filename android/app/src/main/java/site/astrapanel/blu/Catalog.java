package site.astrapanel.blu;

import android.content.Context;
import android.net.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class Catalog {
  private static final String[] SEARCH = {
    "https://yt.omada.cafe",
    "https://yt.chocolatemoo53.com",
    "https://invi.susurrando.com",
    "https://y.com.sb",
    "https://watch.privacy.com.de"
  };

  static boolean online(Context c) {
    ConnectivityManager mgr = c.getSystemService(ConnectivityManager.class);
    NetworkCapabilities caps = mgr.getNetworkCapabilities(mgr.getActiveNetwork());
    return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
  }

  static String origin(String value) throws IOException {
    if (value.isEmpty()) return "";
    URL u = secure(value);
    if (u.getQuery() != null || u.getRef() != null || !u.getPath().matches("/?"))
      throw new IOException("Use a server origin");
    return "https://" + u.getAuthority();
  }

  static URL secure(String value) throws IOException {
    URL u = new URL(value);
    if (!u.getProtocol().equals("https") || u.getHost().isEmpty() || u.getUserInfo() != null)
      throw new IOException("Expected an HTTPS address");
    return u;
  }

  private static String[] servers(Context c, String[] defaults) throws IOException {
    if (!online(c)) throw new IOException("Offline");
    String custom = Library.get(c).prefs.getString("server", "");
    return custom.isEmpty() ? defaults : new String[] {custom};
  }

  static HttpURLConnection open(String url, int timeout) throws IOException {
    return open(url, timeout, true);
  }

  static HttpURLConnection open(String url, int timeout, boolean redirects) throws IOException {
    HttpURLConnection conn = (HttpURLConnection) secure(url).openConnection();
    conn.setInstanceFollowRedirects(redirects);
    conn.setUseCaches(false);
    conn.setConnectTimeout(Math.min(5000, timeout));
    conn.setReadTimeout(timeout);
    conn.setRequestProperty("Accept-Encoding", "identity");
    try {
      if (conn.getResponseCode() != 200) throw new IOException("Unexpected HTTP response");
      return conn;
    } catch (IOException e) {
      conn.disconnect();
      throw e;
    }
  }

  static String json(String url) throws IOException {
    return json(url, true);
  }

  static String json(String url, boolean redirects) throws IOException {
    return json(url, redirects, 6500);
  }

  static String json(String url, boolean redirects, int timeout) throws IOException {
    HttpURLConnection conn = open(url, timeout, redirects);
    try (InputStream in = conn.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] chunk = new byte[8192];
      int count;
      while ((count = in.read(chunk)) != -1) {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
        if (out.size() + count > 2 * 1024 * 1024) throw new IOException("Response too large");
        out.write(chunk, 0, count);
      }
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    } finally {
      conn.disconnect();
    }
  }

  static List<Track> search(Context c, String query) throws IOException {
    boolean answered = false;
    for (String server : servers(c, SEARCH)) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      try {
        JSONArray results =
            new JSONArray(json(server + "/api/v1/search?type=video&q=" + Uri.encode(query)));
        List<Track> list = new ArrayList<>();
        for (int i = 0; i < results.length() && list.size() < 40; i++) {
          JSONObject r = results.optJSONObject(i);
          if (r == null || r.optBoolean("liveNow")) continue;
          String id = r.optString("videoId"), title = r.optString("title");
          if (!id.matches("[a-zA-Z0-9_-]{11}") || title.isEmpty()) continue;
          list.add(new Track(id, title, r.optString("author")));
        }
        answered = true;
        if (!list.isEmpty()) return list;
      } catch (IOException | JSONException ignored) {
      }
    }
    if (answered) return Collections.emptyList();
    throw new IOException("No search provider available");
  }

  static String stream(Context c, Track track) throws IOException {
    if (track.local()) throw new IOException("Local file missing");
    if (track.privateTrack()) return Navidrome.require(track).stream(track);
    return AudioSources.create(c, track, Catalog::json).next();
  }
}
