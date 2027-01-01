package site.astrapanel.blu;

import static site.astrapanel.blu.R.string.*;

import android.content.Context;
import android.os.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * One foreground video session. Only metadata reads run on workers. All state transitions and
 * callbacks are serialized on the main thread, including timeouts and manual quality changes.
 */
final class VideoLoader {
  interface Output {
    void message(int text);

    void open(VideoSources.Clip clip);

    void failed(int reason);
  }

  private final Handler ui = new Handler(Looper.getMainLooper());
  private final ExecutorService workers;
  private final Track track;
  private final Output output;
  private final AudioSources.Metadata read;
  private final Map<String, VideoSources.Clip> choices = new LinkedHashMap<>();
  private final Deque<String> endpoints = new ArrayDeque<>();
  private final Map<String, Future<?>> pending = new LinkedHashMap<>();
  private final Set<String> tried = new HashSet<>();
  private final int target;
  private int generation, preferred, lastError = video_stream_failed;
  private boolean soughtAlternate, trackProgress;
  private final List<VideoSources.Clip> alternate = new ArrayList<>();
  private boolean active, rendered, answered;
  private VideoSources.Clip current;
  private final Runnable expire = () -> fail(video_timed_out);
  private final Runnable decoderTimeout = this::reject;
  private final Runnable hedge = this::lookup;
  private final Runnable resumeChoices = this::next;

  VideoLoader(
      Track track, int target, ExecutorService workers, AudioSources.Metadata read, Output output) {
    this.track = track;
    this.target = target;
    this.workers = workers;
    this.output = output;
    this.read = read;
  }

  void start(Context context, VideoSources cached) {
    stop();
    preferred = VideoSources.AUTO;
    choices.clear();
    endpoints.clear();
    answered = false;
    if (track.local()) {
      File file = Library.get(context).audio(track);
      if (!file.isFile()) {
        output.failed(video_missing);
        return;
      }
      choices.put(file.getPath(), new VideoSources.Clip(file.getPath(), 0, 0));
      select(0);
      return;
    }
    if (!track.publicTrack()) {
      output.failed(video_missing);
      return;
    }
    if (!Catalog.online(context)) {
      output.failed(video_offline);
      return;
    }
    try {
      begin(VideoSources.origins(context), cached);
    } catch (IOException invalid) {
      output.failed(video_server_failed);
    }
  }

  void begin(List<String> origins, VideoSources cached) {
    if (cached != null && cached.usable(origins)) {
      add(cached);
      endpoints.addAll(VideoSources.requests(track, origins, cached.request));
    } else endpoints.addAll(VideoSources.requests(track, origins, null));
    select(0);
  }

  private void add(VideoSources sources) {
    answered = true;
    for (VideoSources.Clip c : sources.clips) choices.putIfAbsent(c.url, c);
  }

  List<Integer> heights() {
    Set<Integer> unique = new TreeSet<>(Collections.reverseOrder());
    for (VideoSources.Clip clip : choices.values()) if (clip.height > 0) unique.add(clip.height);
    return new ArrayList<>(unique);
  }

  int selected() {
    return preferred;
  }

  void select(int height) {
    stop();
    active = true;
    preferred = height;
    tried.clear();
    lastError = video_stream_failed;
    soughtAlternate = false;
    alternate.clear();
    ui.postDelayed(expire, 16000);
    next();
  }

  private void next() {
    if (!active) return;
    if (tried.size() >= 5) {
      fail(lastError);
      return;
    }
    // Two bad links from the same response may share an expired signature or a broken host.
    // Give one fresh response a chance before exhausting that host's other encodes.
    if (tried.size() == 2 && !soughtAlternate && !endpoints.isEmpty()) {
      soughtAlternate = true;
      output.message(video_fallback);
      lookup();
      ui.postDelayed(resumeChoices, 1500);
      return;
    }
    List<VideoSources.Clip> ranked = VideoSources.ranked(alternate, preferred, target);
    ranked.addAll(VideoSources.ranked(choices.values(), preferred, target));
    for (VideoSources.Clip clip : ranked) {
      if (!tried.add(clip.url)) continue;
      cancelReads();
      current = clip;
      trackProgress = false;
      output.message(tried.size() == 1 ? video_loading : video_fallback);
      ui.postDelayed(decoderTimeout, 5500);
      output.open(clip);
      return;
    }
    if (!pending.isEmpty()) return;
    if (endpoints.isEmpty()) {
      fail(
          track.local()
              ? video_missing
              : !tried.isEmpty() ? lastError : answered ? video_missing : video_server_failed);
      return;
    }
    output.message(tried.isEmpty() ? video_finding : video_fallback);
    lookup();
  }

  // A slow first server gets a short head start. Never race more than two metadata reads
  // or prepare multiple video streams at once. Custom servers stay isolated.
  private void lookup() {
    if (!active || current != null || endpoints.isEmpty() || pending.size() >= 2) return;
    int token = generation;
    String url = endpoints.removeFirst();
    pending.put(
        url,
        workers.submit(
            () -> {
              VideoSources result = null;
              try {
                result = VideoSources.fetch(track, url, read);
              } catch (Exception unavailable) {
                // The next response can still provide working formats.
              }
              VideoSources response = result;
              ui.post(
                  () -> {
                    if (!active || token != generation || pending.remove(url) == null) return;
                    ui.removeCallbacks(resumeChoices);
                    if (response != null) {
                      add(response);
                      alternate.clear();
                      alternate.addAll(response.clips);
                    }
                    next();
                    if (current == null && active && !pending.isEmpty()) scheduleHedge();
                  });
            }));
    scheduleHedge();
  }

  private void scheduleHedge() {
    ui.removeCallbacks(hedge);
    if (pending.size() == 1 && !endpoints.isEmpty()) ui.postDelayed(hedge, 1200);
  }

  private void cancelReads() {
    generation++;
    ui.removeCallbacks(resumeChoices);
    ui.removeCallbacks(hedge);
    for (Map.Entry<String, Future<?>> entry : pending.entrySet()) {
      entry.getValue().cancel(true);
      endpoints.addLast(entry.getKey());
    }
    pending.clear();
  }

  void tracksReady() {
    if (!active || rendered || current == null || trackProgress) return;
    trackProgress = true;
    // A deep seek may need another range request. Allow time once after real track
    // selection, without extending the whole-session deadline.
    ui.removeCallbacks(decoderTimeout);
    ui.postDelayed(decoderTimeout, 5500);
  }

  void frame() {
    if (!active || current == null) return;
    rendered = true;
    ui.removeCallbacks(expire);
    ui.removeCallbacks(decoderTimeout);
  }

  void buffering(boolean stalled) {
    if (!rendered) return;
    ui.removeCallbacks(decoderTimeout);
    if (stalled) ui.postDelayed(decoderTimeout, 8000);
  }

  void reject() {
    reject(video_timed_out);
  }

  void reject(int reason) {
    if (!active || current == null) return;
    lastError = reason;
    ui.removeCallbacks(decoderTimeout);
    if (rendered) ui.postDelayed(expire, 16000);
    rendered = false;
    current = null;
    next();
  }

  private void fail(int reason) {
    stop();
    output.failed(reason);
  }

  void stop() {
    active = false;
    rendered = false;
    current = null;
    cancelReads();
    ui.removeCallbacksAndMessages(null);
  }
}
