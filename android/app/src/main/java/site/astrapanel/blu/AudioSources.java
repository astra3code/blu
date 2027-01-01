package site.astrapanel.blu;

import android.content.Context;
import java.io.*;
import java.util.*;
import org.json.*;

/**
 * Per-selection cursor. Read on the playback worker, one candidate at a time. A successful metadata
 * response doesn't mean that Android can play the URL.
 */
final class AudioSources {
  interface Metadata {
    String read(String url) throws IOException;
  }

  // Include the providers used for public search as well as the original playback pool.
  private static final String[] DEFAULTS = {
    "https://yt.omada.cafe", "https://invi.susurrando.com",
    "https://invidious.darkness.services", "https://watch.privacy.com.de",
    "https://invidious.f5.si", "https://yt.chocolatemoo53.com",
    "https://eu.yt.chocolatemoo53.com", "https://y.com.sb"
  };
  private static volatile String lastWorking;
  private final Deque<String> remaining = new ArrayDeque<>();
  private final Deque<String> candidates = new ArrayDeque<>();
  private final Set<String> seen = new HashSet<>();
  private final Metadata metadata;
  private final Track track;
  private final boolean custom;
  private String provider;
  volatile VideoSources video;

  static List<String> origins() {
    List<String> list = new ArrayList<>(Arrays.asList(DEFAULTS));
    String previous = lastWorking;
    if (previous != null && list.remove(previous)) list.add(0, previous);
    return list;
  }

  private boolean direct;
  private int attempts;

  static AudioSources create(Context context, Track t, Metadata read) throws IOException {
    if (!t.publicTrack() || !Catalog.online(context))
      throw new IOException("Not an online public track");
    String override = Library.get(context).prefs.getString("server", "");
    if (!override.isEmpty()) return new AudioSources(t, read, true, Catalog.origin(override));
    return new AudioSources(t, read, false, origins().toArray(new String[0]));
  }

  AudioSources(Track t, Metadata read, boolean custom, String... origins) {
    if (!t.publicTrack()) throw new IllegalArgumentException("Public audio only");
    track = t;
    metadata = read;
    this.custom = custom;
    Collections.addAll(remaining, origins);
  }

  // Prefer AAC, keep one alternative per container, and ignore broken entries individually.
  static List<String> formats(JSONObject data, String server) {
    Map<String, String> best = new LinkedHashMap<>();
    Map<String, Integer> rates = new HashMap<>();
    for (String key : new String[] {"adaptiveFormats", "formatStreams"}) {
      JSONArray formats = data.optJSONArray(key);
      if (formats == null) continue;
      for (int i = 0; i < formats.length(); i++) {
        JSONObject f = formats.optJSONObject(i);
        if (f == null) continue;
        String type =
            f.optString("type", f.optString("mimeType"))
                .split(";", 2)[0]
                .trim()
                .toLowerCase(Locale.ROOT);
        if (!type.startsWith("audio/") || f.optBoolean("isDrc") && best.containsKey(type)) continue;
        String url = f.optString("url").trim();
        if (url.startsWith("/") && !url.startsWith("//")) url = server + url;
        try {
          if (!url.startsWith("https://") || url.contains("\\") || url.contains(" ")) continue;
          Catalog.secure(url);
        } catch (IOException invalid) {
          continue;
        }
        int rate = Math.max(0, f.optInt("bitrate"));
        if (!best.containsKey(type) || rate > rates.get(type)) {
          best.put(type, url);
          rates.put(type, rate);
        }
      }
    }
    List<String> result = new ArrayList<>();
    for (String type :
        new String[] {"audio/mp4", "audio/webm", "audio/mpeg", "audio/ogg", "audio/aac"}) {
      String url = best.remove(type);
      if (url != null) result.add(url);
    }
    result.addAll(best.values());
    return result;
  }

  String next() throws IOException {
    while (attempts < 6) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
      if (!candidates.isEmpty()) {
        attempts++;
        String chosen = candidates.removeFirst();
        if (video != null) video = video.withSoundtrack(chosen);
        return chosen;
      }
      if (!direct) {
        provider = remaining.pollFirst();
        if (provider == null) break;
      }
      // Ask for provider-hosted links first. A provider may only offer the regular response.
      String api = provider + "/api/v1/videos/" + track.id + (direct ? "" : "?local=true");
      direct = !direct;
      try {
        JSONObject response = new JSONObject(metadata.read(api));
        if (!track.id.equals(response.optString("videoId", track.id))) continue;
        for (String link : formats(response, provider)) if (seen.add(link)) candidates.add(link);
        if (!candidates.isEmpty()) {
          List<VideoSources.Clip> clips =
              VideoSources.parse(response, provider, candidates.peekFirst());
          video = clips.isEmpty() ? null : new VideoSources(provider, api, clips);
        }
      } catch (java.net.SocketTimeoutException | java.net.UnknownHostException unreachable) {
        direct = false;
      } catch (JSONException | IOException invalid) {
        // An unavailable server or empty payload should not hide the next source.
      }
    }
    throw new IOException("No more audio sources");
  }

  void played() {
    if (!custom && provider != null) lastWorking = provider;
  }
}
