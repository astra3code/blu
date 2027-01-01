package site.astrapanel.blu;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import java.io.*;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/** Video alternatives from a single metadata response. URLs stay in memory for this selection. */
final class VideoSources {
  static final int AUTO = 0;
  private static final Pattern LABEL = Pattern.compile("^(\\d{2,4})(?:p.*)?$");

  static final class Clip {
    final String url;
    final int height, priority;

    Clip(String url, int height, int priority) {
      this.url = url;
      this.height = height;
      this.priority = priority;
    }
  }

  final List<Clip> clips;
  final String server, request;
  private final long received = SystemClock.elapsedRealtime();

  VideoSources(String server, String request, List<Clip> clips) {
    this.server = server;
    this.request = request;
    this.clips = Collections.unmodifiableList(new ArrayList<>(clips));
  }

  boolean usable(List<String> origins) {
    return origins.contains(server) && SystemClock.elapsedRealtime() - received < 180000;
  }

  static List<String> origins(Context c) throws IOException {
    String override = Library.get(c).prefs.getString("server", "");
    return override.isEmpty()
        ? AudioSources.origins()
        : Collections.singletonList(Catalog.origin(override));
  }

  static int target(Context c) {
    ConnectivityManager network = c.getSystemService(ConnectivityManager.class);
    return network == null || network.isActiveNetworkMetered() ? 480 : 720;
  }

  static List<Clip> parse(JSONObject data, String server) {
    List<Clip> result = new ArrayList<>();
    Set<String> urls = new HashSet<>();
    for (String key : new String[] {"adaptiveFormats", "formatStreams"}) {
      JSONArray formats = data.optJSONArray(key);
      if (formats == null) continue;
      for (int i = 0; i < formats.length(); i++) {
        JSONObject f = formats.optJSONObject(i);
        if (f == null) continue;
        String type = f.optString("type", f.optString("mimeType")).trim().toLowerCase(Locale.ROOT);
        String mime = type.split(";", 2)[0].trim();
        // Some progressive responses have a container and a resolution but no MIME field.
        if (mime.isEmpty()
            && key.equals("formatStreams")
            && (f.has("height") || f.has("qualityLabel") || f.has("resolution")))
          mime = "video/" + f.optString("container").toLowerCase(Locale.ROOT);
        if (!mime.equals("video/mp4") && !mime.equals("video/webm") && !mime.equals("video/3gpp"))
          continue;
        String url = f.optString("url").trim();
        if (url.startsWith("/") && !url.startsWith("//")) url = server + url;
        try {
          if (!url.startsWith("https://") || url.contains("\\") || url.contains(" ")) continue;
          Catalog.secure(url);
        } catch (IOException e) {
          continue;
        }
        if (!urls.add(url)) continue;
        int height = f.optInt("height");
        if (height <= 0) {
          Matcher m =
              LABEL.matcher(
                  f.optString("qualityLabel", f.optString("resolution", f.optString("quality"))));
          if (m.matches()) height = Integer.parseInt(m.group(1));
        }
        if (height < 1 || height > 8640) height = 0;
        int codec =
            type.contains("av01")
                ? 3
                : type.contains("avc1") ? 0 : mime.equals("video/mp4") ? 1 : 2;
        result.add(new Clip(url, height, codec));
      }
    }
    return result;
  }

  // Auto favours a modest start, then a lower resolution before trying another encode.
  // Keep the full list for the manual picker, including resolutions above the startup target.
  static List<Clip> ranked(Collection<Clip> clips, int preferred, int target) {
    List<Clip> options = new ArrayList<>();
    for (Clip c : clips) if (preferred == AUTO || c.height == preferred) options.add(c);
    options.sort(
        Comparator.<Clip>comparingInt(
                c -> c.height == 0 ? 10000 : c.height > target ? c.height : -c.height)
            .thenComparingInt(c -> c.priority));
    if (preferred != AUTO) return options;
    List<Clip> first = new ArrayList<>(), extra = new ArrayList<>();
    Set<Integer> heights = new HashSet<>();
    for (Clip c : options) (heights.add(c.height) ? first : extra).add(c);
    first.addAll(extra);
    return first;
  }

  static List<String> requests(Track track, List<String> servers, String skip) {
    if (!track.publicTrack()) throw new IllegalArgumentException("Public video only");
    List<String> urls = new ArrayList<>();
    for (String suffix : new String[] {"?local=true", ""})
      for (String server : servers) {
        String url = server + "/api/v1/videos/" + track.id + suffix;
        if (!url.equals(skip)) urls.add(url);
      }
    return urls;
  }

  static VideoSources fetch(Track track, String api, AudioSources.Metadata read)
      throws IOException, JSONException {
    if (!track.publicTrack()) throw new IllegalArgumentException("Public video only");
    String origin = api.substring(0, api.indexOf("/api/"));
    JSONObject data = new JSONObject(read.read(api));
    if (!track.id.equals(data.optString("videoId", track.id))) throw new IOException("Wrong item");
    return new VideoSources(origin, api, parse(data, origin));
  }
}
