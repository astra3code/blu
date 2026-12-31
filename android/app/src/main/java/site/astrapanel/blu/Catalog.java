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
    "https://y.com.sb",
    "https://yt.chocolatemoo53.com",
    "https://invi.susurrando.com",
    "https://yt.omada.cafe",
    "https://watch.privacy.com.de"
  };
  private static final String[] STREAM = {
    "https://invidious.f5.si",
    "https://yt.chocolatemoo53.com",
    "https://invi.susurrando.com",
    "https://eu.yt.chocolatemoo53.com",
    "https://invidious.darkness.services"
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

  private static HttpURLConnection open(String url, int timeout, boolean redirects)
      throws IOException {
    HttpURLConnection conn = (HttpURLConnection) secure(url).openConnection();
    conn.setInstanceFollowRedirects(redirects);
    conn.setUseCaches(false);
    conn.setConnectTimeout(5000);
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
    HttpURLConnection conn = open(url, 6500, redirects);
    try (InputStream in = conn.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] chunk = new byte[8192];
      int count;
      while ((count = in.read(chunk)) != -1) {
        if (out.size() + count > 2 * 1024 * 1024) throw new IOException("Response too large");
        out.write(chunk, 0, count);
      }
      return new String(out.toByteArray(), StandardCharsets.UTF_8);
    } finally {
      conn.disconnect();
    }
  }

  static List<Track> search(Context c, String query) throws IOException {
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
        return list;
      } catch (IOException | JSONException ignored) {
      }
    }
    throw new IOException("No search provider available");
  }

  static String video(Context c, Track t) throws IOException {
    if (t.local()) {
      File local = Library.get(c).audio(t);
      if (local.isFile()) return local.getAbsolutePath();
    }
    if (!t.publicTrack()) throw new IOException();
    for (String server : servers(c, STREAM)) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      try {
        JSONObject data = new JSONObject(json(server + "/api/v1/videos/" + t.id));
        String best = videoFormat(data);
        if (best != null) return best;
      } catch (JSONException | IOException ignored) {
      }
    }
    throw new IOException("No video");
  }

  static String videoFormat(JSONObject data) {
    int score = -1;
    String result = null;
    for (String key : new String[] {"adaptiveFormats", "formatStreams"}) {
      JSONArray formats = data.optJSONArray(key);
      if (formats == null) continue;
      for (int i = 0; i < formats.length(); i++) {
        JSONObject f = formats.optJSONObject(i);
        if (f == null || !f.optString("type").startsWith("video/")) continue;
        String url = f.optString("url");
        try {
          secure(url);
        } catch (IOException invalid) {
          continue;
        }
        int height = f.optInt("height", 0);
        if (height == 0)
          try {
            height =
                Integer.parseInt(f.optString("qualityLabel", f.optString("quality")).split("p")[0]);
          } catch (Exception ignored) {
          }
        int rank = height > 720 ? 1 : Math.max(2, height);
        if (f.optString("type").startsWith("video/mp4") && height <= 720) rank += 800;
        if (rank > score) {
          score = rank;
          result = url;
        }
      }
    }
    return result;
  }

  // Same stream contract as the site. Never resolve metadata from this endpoint.
  static String stream(Context c, Track track) throws IOException {
    if (track.local()) throw new IOException("Local file missing");
    if (track.privateTrack()) return Navidrome.require(track).stream(track);
    for (String server : servers(c, STREAM)) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      try {
        JSONObject data = new JSONObject(json(server + "/api/v1/videos/" + track.id));
        JSONArray formats = data.getJSONArray("adaptiveFormats");
        int best = -1;
        String selected = null;
        for (int i = 0; i < formats.length(); i++) {
          JSONObject f = formats.getJSONObject(i);
          String mime = f.optString("type"), url = f.optString("url");
          if (!mime.startsWith("audio/") || !url.startsWith("https://")) continue;
          int score =
              Math.min(999999, f.optInt("bitrate")) + (mime.startsWith("audio/mp4") ? 1000000 : 0);
          if (score > best) {
            selected = secure(url).toString();
            best = score;
          }
        }
        if (selected != null) return selected;
      } catch (IOException | JSONException ignored) {
      }
    }
    throw new IOException("No stream available");
  }
}
