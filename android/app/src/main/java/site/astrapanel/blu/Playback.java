package site.astrapanel.blu;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.*;
import android.os.*;
import java.util.*;
import java.util.concurrent.*;

public final class Playback extends Service {
  private static final String CHANNEL = "playback";
  private static final int NOTICE = 21;
  static final String PLAY = "play",
      PAUSE = "pause",
      PREV = "previous",
      NEXT = "next",
      STOP = "stop";
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newCachedThreadPool();
  private final ArrayList<Track> queue = new ArrayList<>();
  private Library db;
  private MediaPlayer media;
  private MediaSession session;
  private AudioManager sound;
  private AudioFocusRequest focus;
  private Future<?> request;
  private boolean ready, resume, playing, loading;
  private int index;
  int duration;
  Track track;
  private android.graphics.Bitmap artwork;
  private int shade = Ambient.DEFAULT;
  SoundProfile profile;
  private long sleepAt;
  private final Runnable timeUp =
      () -> {
        sleepAt = 0;
        if (track != null) pause();
      };

  int shade() {
    return shade;
  }

  long remainingMinutes() {
    return Math.max(0, (sleepAt - SystemClock.elapsedRealtime() + 59999) / 60000);
  }

  void timer(int minutes) {
    main.removeCallbacks(timeUp);
    long millis = minutes * 60000L;
    sleepAt = minutes > 0 ? SystemClock.elapsedRealtime() + millis : 0;
    if (minutes > 0) main.postDelayed(timeUp, millis);
  }

  String error;
  Runnable listener;

  final class Connection extends Binder {
    Playback player() {
      return Playback.this;
    }
  }

  @Override
  public IBinder onBind(Intent intent) {
    return new Connection();
  }

  // Exactly one transport owns the clock and sound. Media buttons, focus and the sleep timer
  // keep using the same session while the foreground dialog owns the video decoder.
  interface Video {
    int position();

    void seek(int ms);

    void setPlaying(boolean play);

    void clear();

    void retry();
  }

  private Video video;
  private boolean bufferingVideo, failedVideo, resumeVideo;
  private int heldPosition = -1;

  boolean owns(Video output) {
    return video == output;
  }

  void enterVideo(Video output) {
    int at = loading ? resumeAt : position();
    int length = duration;
    boolean start = active() || error != null;
    // Cancel outstanding lookups and release audio, including its network connection.
    release();
    video = output;
    duration = length;
    error = null;
    bufferingVideo = true;
    output.seek(at);
    if (start) play();
    else publish();
  }

  void videoWaiting(Video output, boolean waiting, int length) {
    if (!owns(output)) return;
    if (length > 0) duration = length;
    bufferingVideo = waiting;
    if (failedVideo) {
      failedVideo = false;
      if (resumeVideo) play();
      resumeVideo = false;
    }
    publish();
  }

  void videoFailed(Video output) {
    if (!owns(output)) return;
    resumeVideo = playing;
    failedVideo = true;
    bufferingVideo = false;
    pauseInternal(false);
  }

  void leaveVideo(Video output) {
    if (!owns(output)) return;
    int at = position(), length = duration;
    boolean start = playing || (failedVideo && resumeVideo);
    release();
    if (track == null || queue.isEmpty()) {
      sound.abandonAudioFocusRequest(focus);
      return;
    }
    if (start) select(index, at);
    else {
      sound.abandonAudioFocusRequest(focus);
      heldPosition = at;
      duration = length;
      publish();
    }
  }

  void videoEnded(Video output) {
    if (!owns(output)) return;
    release();
    db.position(track, 0);
    int next = afterCompletion();
    if (next >= 0) select(next);
    else {
      sound.abandonAudioFocusRequest(focus);
      publish();
    }
  }

  boolean isPlaying() {
    return playing && !bufferingVideo;
  }

  boolean active() {
    return playing || loading;
  }

  int position() {
    if (video != null) return video.position();
    if (heldPosition >= 0) return heldPosition;
    if (!ready || media == null) return 0;
    try {
      return media.getCurrentPosition();
    } catch (IllegalStateException e) {
      return 0;
    }
  }

  private final BroadcastReceiver unplugged =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
          if (active() || resumeVideo) pause();
        }
      };

  @Override
  public void onCreate() {
    super.onCreate();
    db = Library.get(this);
    profile = new SoundProfile(db.prefs);
    getSystemService(NotificationManager.class)
        .createNotificationChannel(
            new NotificationChannel(
                CHANNEL, getString(R.string.playback), NotificationManager.IMPORTANCE_LOW));
    session = new MediaSession(this, "Blu");
    session.setSessionActivity(openApp(this));
    session.setCallback(
        new MediaSession.Callback() {
          @Override
          public void onPlay() {
            play();
          }

          @Override
          public void onPause() {
            pause();
          }

          @Override
          public void onStop() {
            stop();
          }

          @Override
          public void onSkipToNext() {
            skip(1);
          }

          @Override
          public void onSkipToPrevious() {
            skip(-1);
          }

          @Override
          public void onSeekTo(long ms) {
            seek((int) ms);
          }
        });
    sound = getSystemService(AudioManager.class);
    focus =
        new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener(
                change -> {
                  if (change == AudioManager.AUDIOFOCUS_GAIN) {
                    if (resume) play();
                  } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
                    pause();
                  } else if (active()) {
                    pauseInternal(true);
                  }
                })
            .build();
    IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
    if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, filter, RECEIVER_NOT_EXPORTED);
    else registerReceiver(unplugged, filter);
  }

  private AudioAttributes attributes() {
    return new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .build();
  }

  static PendingIntent openApp(Context c) {
    return PendingIntent.getActivity(
        c,
        0,
        new Intent(c, MainActivity.class).setAction("showPlayback"),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  private PendingIntent command(String action) {
    return PendingIntent.getService(
        this, 0, new Intent(this, Playback.class).setAction(action), PendingIntent.FLAG_IMMUTABLE);
  }

  @Override
  public int onStartCommand(Intent i, int flags, int startId) {
    String action = i == null ? null : i.getAction();
    if (PLAY.equals(action)) play();
    else if (PAUSE.equals(action)) pause();
    else if (PREV.equals(action)) skip(-1);
    else if (NEXT.equals(action)) skip(1);
    else if (STOP.equals(action) || track == null) stop();
    return START_NOT_STICKY;
  }

  private Notification notification() {
    return new Notification.Builder(this, CHANNEL)
        .setSmallIcon(R.drawable.sound)
        .setLargeIcon(artwork)
        .setContentTitle(track.title)
        .setContentText(
            video != null && bufferingVideo
                ? getString(R.string.video_loading)
                : loading ? getString(R.string.preparing) : track.artist)
        .setOnlyAlertOnce(true)
        .setOngoing(active())
        .setContentIntent(openApp(this))
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setDeleteIntent(command(STOP))
        .setStyle(
            new Notification.MediaStyle()
                .setMediaSession(session.getSessionToken())
                .setShowActionsInCompactView(0, 1, 2))
        .addAction(
            android.R.drawable.ic_media_previous, getString(R.string.previous), command(PREV))
        .addAction(
            active() ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
            getString(active() ? R.string.pause : R.string.play),
            command(active() ? PAUSE : PLAY))
        .addAction(android.R.drawable.ic_media_next, getString(R.string.next), command(NEXT))
        .addAction(
            android.R.drawable.ic_menu_close_clear_cancel, getString(R.string.stop), command(STOP))
        .build();
  }

  private void publish() {
    int state =
        loading || (bufferingVideo && playing)
            ? PlaybackState.STATE_BUFFERING
            : playing
                ? PlaybackState.STATE_PLAYING
                : track == null
                    ? PlaybackState.STATE_STOPPED
                    : error != null ? PlaybackState.STATE_ERROR : PlaybackState.STATE_PAUSED;
    session.setPlaybackState(
        new PlaybackState.Builder()
            .setState(state, position(), isPlaying() ? 1f : 0f)
            .setActions(
                PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_SEEK_TO
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_STOP)
            .build());
    if (track != null && error == null) {
      session.setMetadata(
          new MediaMetadata.Builder()
              .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)
              .putString(MediaMetadata.METADATA_KEY_TITLE, track.title)
              .putString(MediaMetadata.METADATA_KEY_ARTIST, track.artist)
              .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
              .build());
      session.setActive(true);
      if (active()) startForeground(NOTICE, notification());
      else {
        getSystemService(NotificationManager.class).notify(NOTICE, notification());
        stopForeground(STOP_FOREGROUND_DETACH);
      }
    } else {
      session.setActive(false);
      stopForeground(STOP_FOREGROUND_REMOVE);
      getSystemService(NotificationManager.class).cancel(NOTICE);
      stopSelf();
    }
    if (listener != null) listener.run();
  }

  void start(List<Track> items, int selected) {
    if (items.isEmpty()) return;
    queue.clear();
    originalOrder.clear();
    shuffled = false;
    queue.addAll(items);
    select(selected);
  }

  List<Track> queue() {
    return new ArrayList<>(queue);
  }

  void enqueue(Track t) {
    if (track == null) start(Collections.singletonList(t), 0);
    else {
      queue.add(t);
      if (shuffled) originalOrder.add(t);
    }
  }

  void playNext(Track item) {
    if (track == null) {
      enqueue(item);
      return;
    }
    queue.add(index + 1, item);
    if (shuffled) originalOrder.add(originalOrder.indexOf(track) + 1, item);
  }

  void skip(int by) {
    if (!queue.isEmpty()) select((index + by + queue.size()) % queue.size());
  }

  private int generation;
  private AudioSources sources;

  VideoSources videoSources(Track selection) {
    return track == selection && sources != null ? sources.video : null;
  }

  AudioSources.Metadata metadata = Catalog::json;
  private boolean fromDisk, recovering;
  private int opens;
  private int resumeAt;
  private Runnable watchdog, deadline;
  boolean shuffled;
  int repeatMode;
  private final List<Track> originalOrder = new ArrayList<>();

  String status() {
    if (error != null) return error;
    if (!loading) return "";
    return getString(recovering ? R.string.retrying_audio : R.string.preparing);
  }

  void toggleShuffle() {
    if (queue.size() < 2) return;
    shuffled = !shuffled;
    if (shuffled) {
      originalOrder.clear();
      originalOrder.addAll(queue);
      queue.remove(index);
      Collections.shuffle(queue);
      queue.add(0, track);
      index = 0;
    } else {
      queue.clear();
      queue.addAll(originalOrder);
      index = queue.indexOf(track);
      originalOrder.clear();
    }
    publish();
  }

  void cycleRepeat() {
    repeatMode = (repeatMode + 1) % 3;
    publish();
  }

  int afterCompletion() {
    if (repeatMode == 2) return index;
    if (index + 1 < queue.size()) return index + 1;
    return repeatMode == 1 ? 0 : -1;
  }

  private void select(int selected) {
    select(selected, -1);
  }

  private void select(int selected, int offset) {
    release();
    index = selected;
    track = queue.get(index);
    artwork = null;
    shade = Ambient.DEFAULT;
    error = null;
    opens = 0;
    recovering = false;
    resumeAt = offset >= 0 ? offset : db.position(track);
    loading = true;
    startService(new Intent(this, Playback.class));
    publish();
    final Track item = track;
    final int token = generation;
    Artwork.request(
        this,
        item,
        cover -> {
          if (generation == token && track == item && cover != null) {
            artwork = cover;
            shade = Ambient.color(cover);
            publish();
          }
        });
    fromDisk = db.audio(item).isFile();
    if (!fromDisk && item.publicTrack()) {
      try {
        sources = AudioSources.create(this, item, metadata);
      } catch (java.io.IOException e) {
        failed();
        return;
      }
    }
    limitStartup();
    resolve();
  }

  private void limitStartup() {
    int token = generation;
    deadline =
        () -> {
          if (generation == token && loading) failed();
        };
    main.postDelayed(deadline, 32000);
  }

  private void resolve() {
    final int token = generation;
    final Track item = track;
    final AudioSources cursor = sources;
    final boolean saved = fromDisk;
    request =
        io.submit(
            () -> {
              try {
                String source =
                    saved
                        ? db.audio(item).getAbsolutePath()
                        : cursor != null ? cursor.next() : Catalog.stream(this, item);
                main.post(
                    () -> {
                      if (generation != token || !loading) return;
                      prepare(item, source);
                    });
              } catch (Exception ex) {
                main.post(
                    () -> {
                      if (generation == token && loading) failed();
                    });
              }
            });
  }

  private void prepare(Track item, String source) {
    opens++;
    final MediaPlayer player;
    try {
      player = media = new MediaPlayer();
      player.setAudioAttributes(attributes());
      player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
      player.setOnErrorListener(
          (p, what, extra) -> {
            fail(p);
            return true;
          });
      player.setOnPreparedListener(
          p -> {
            if (p != media || !loading) return;
            clearTimers();
            ready = true;
            profile.attach(p.getAudioSessionId());
            duration = Math.max(0, p.getDuration());
            if (resumeAt > 0 && resumeAt < duration) p.seekTo(resumeAt, MediaPlayer.SEEK_CLOSEST);
            loading = false;
            play();
          });
      player.setOnCompletionListener(
          p -> {
            if (media != p || !ready) return;
            ready = false;
            db.position(item, 0);
            int next = afterCompletion();
            if (next >= 0) select(next);
            else {
              release();
              sound.abandonAudioFocusRequest(focus);
              publish();
            }
          });
      if (fromDisk) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(source)) {
          player.setDataSource(in.getFD());
        }
      } else player.setDataSource(source);
      watchdog =
          () -> {
            if (media == player && loading) fail(player);
          };
      main.postDelayed(watchdog, 9000);
      player.prepareAsync();
    } catch (java.io.IOException | RuntimeException failure) {
      if (media != null) fail(media);
      else failed();
    }
  }

  private void clearTimers() {
    if (watchdog != null) main.removeCallbacks(watchdog);
    if (deadline != null) main.removeCallbacks(deadline);
    watchdog = deadline = null;
  }

  private void closeDecoder() {
    if (watchdog != null) main.removeCallbacks(watchdog);
    watchdog = null;
    main.removeCallbacks(checkpoint);
    profile.detach();
    MediaPlayer old = media;
    media = null;
    if (old != null) old.release();
    ready = playing = resume = false;
    duration = 0;
  }

  private void fail(MediaPlayer p) {
    if (p != media || p == null) return;
    if (sources == null) {
      failed();
      return;
    }
    if (!loading) {
      int at = position();
      resumeAt = at > 0 ? at : db.position(track);
      if (!playing) {
        failed();
        return;
      }
      limitStartup();
    }
    closeDecoder();
    recovering = true;
    loading = true;
    publish();
    resolve();
  }

  private void failed() {
    int reason;
    if (fromDisk) reason = R.string.bad_copy;
    else if (track.local()) reason = R.string.local_missing;
    else if (!Catalog.online(this)) reason = R.string.offline;
    else if (track.privateTrack()) reason = R.string.nd_failed;
    else if (!db.prefs.getString("server", "").isEmpty()) reason = R.string.custom_failed;
    else reason = opens == 0 ? R.string.providers_failed : R.string.stream_failed;
    error = getString(reason);
    release();
    sound.abandonAudioFocusRequest(focus);
    publish();
  }

  void play() {
    if (track == null || playing || loading) return;
    if (video != null && failedVideo) {
      resumeVideo = true;
      video.retry();
      return;
    }
    if (video == null && !ready) {
      select(index, heldPosition);
      return;
    }
    resume = false;
    playing = true;
    publish();
    if (sound.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
      pause();
      return;
    }
    if (video != null) {
      video.setPlaying(true);
      main.postDelayed(checkpoint, 10000);
      return;
    }
    try {
      media.start();
      if (sources != null) sources.played();
      db.played(track);
      main.postDelayed(checkpoint, 10000);
      publish();
    } catch (IllegalStateException e) {
      fail(media);
    }
  }

  private final Runnable checkpoint =
      new Runnable() {
        @Override
        public void run() {
          if (!playing) return;
          save();
          main.postDelayed(this, 10000);
        }
      };

  private void save() {
    if ((ready || video != null || heldPosition >= 0)
        && duration > 0
        && db.prefs.getBoolean("history", true)) db.position(track, position());
  }

  void seek(int ms) {
    if (video != null || heldPosition >= 0) {
      int target = Math.max(0, Math.min(ms, duration));
      if (video != null) video.seek(target);
      else heldPosition = target;
      publish();
      return;
    }
    if (!ready) return;
    media.seekTo(Math.max(0, Math.min(ms, duration)));
    publish();
  }

  void pause() {
    resumeVideo = false;
    pauseInternal(false);
  }

  private void pauseInternal(boolean transientLoss) {
    if (track == null) return;
    if (loading) release();
    if (playing) {
      if (video != null) video.setPlaying(false);
      else media.pause();
      save();
      playing = false;
      main.removeCallbacks(checkpoint);
    }
    resume = transientLoss;
    if (!resume) sound.abandonAudioFocusRequest(focus);
    publish();
  }

  private void release() {
    generation++;
    clearTimers();
    sources = null;
    if (request != null) request.cancel(true);
    main.removeCallbacks(checkpoint);
    save();
    Video old = video;
    video = null;
    if (old != null) old.clear();
    heldPosition = -1;
    bufferingVideo = failedVideo = resumeVideo = false;
    closeDecoder();
    loading = false;
  }

  void stop() {
    timer(0);
    release();
    sound.abandonAudioFocusRequest(focus);
    track = null;
    error = null;
    originalOrder.clear();
    shuffled = false;
    repeatMode = 0;
    artwork = null;
    shade = Ambient.DEFAULT;
    queue.clear();
    publish();
  }

  @Override
  public void onDestroy() {
    listener = null;
    stop();
    session.release();
    unregisterReceiver(unplugged);
    io.shutdownNow();
    super.onDestroy();
  }
}
