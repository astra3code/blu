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

  boolean isPlaying() {
    return playing;
  }

  boolean active() {
    return playing || loading;
  }

  int position() {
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
          if (active()) pause();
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
        .setContentText(loading ? getString(R.string.preparing) : track.artist)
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
        loading
            ? PlaybackState.STATE_BUFFERING
            : playing
                ? PlaybackState.STATE_PLAYING
                : track == null
                    ? PlaybackState.STATE_STOPPED
                    : error != null ? PlaybackState.STATE_ERROR : PlaybackState.STATE_PAUSED;
    session.setPlaybackState(
        new PlaybackState.Builder()
            .setState(state, position(), playing ? 1f : 0f)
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
    queue.addAll(items);
    select(selected);
  }

  List<Track> queue() {
    return new ArrayList<>(queue);
  }

  void enqueue(Track t) {
    if (track == null) start(Collections.singletonList(t), 0);
    else queue.add(t);
  }

  void skip(int by) {
    if (!queue.isEmpty()) select((index + by + queue.size()) % queue.size());
  }

  private void select(int selected) {
    release();
    index = selected;
    track = queue.get(index);
    artwork = null;
    shade = Ambient.DEFAULT;
    error = null;
    loading = true;
    startService(new Intent(this, Playback.class));
    publish();
    final Track item = track;
    final MediaPlayer player = media = new MediaPlayer();
    Artwork.request(
        this,
        item,
        cover -> {
          if (media == player && track == item && cover != null && error == null) {
            artwork = cover;
            shade = Ambient.color(cover);
            publish();
          }
        });
    player.setAudioAttributes(attributes());
    player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
    player.setOnErrorListener(
        (p, what, extra) -> {
          fail(p);
          return true;
        });
    player.setOnPreparedListener(
        p -> {
          if (media != p) return;
          ready = true;
          profile.attach(p.getAudioSessionId());
          duration = Math.max(0, p.getDuration());
          int last = db.position(item);
          if (last > 0 && last < duration - 2000) p.seekTo(last);
          loading = false;
          play();
        });
    player.setOnCompletionListener(
        p -> {
          if (media != p) return;
          ready = false;
          db.position(item, 0);
          if (index + 1 < queue.size()) skip(1);
          else {
            release();
            sound.abandonAudioFocusRequest(focus);
            publish();
          }
        });
    request =
        io.submit(
            () -> {
              try {
                String source =
                    db.audio(item).isFile()
                        ? db.audio(item).getAbsolutePath()
                        : Catalog.stream(this, item);
                main.post(
                    () -> {
                      if (media != player) return;
                      try {
                        player.setDataSource(source);
                        player.prepareAsync();
                      } catch (Exception e) {
                        fail(player);
                      }
                    });
              } catch (Exception e) {
                main.post(() -> fail(player));
              }
            });
  }

  private void fail(MediaPlayer p) {
    if (media != p) return;
    error = getString(Catalog.online(this) ? R.string.unavailable : R.string.offline);
    release();
    sound.abandonAudioFocusRequest(focus);
    publish();
  }

  void play() {
    if (track == null || playing || loading) return;
    if (!ready) {
      select(index);
      return;
    }
    resume = false;
    playing = true;
    publish();
    if (sound.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
      pause();
      return;
    }
    try {
      media.start();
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
    if (ready && duration > 0 && db.prefs.getBoolean("history", true))
      db.position(track, position());
  }

  void seek(int ms) {
    if (!ready) return;
    media.seekTo(Math.max(0, Math.min(ms, duration)));
    publish();
  }

  void pause() {
    pauseInternal(false);
  }

  private void pauseInternal(boolean transientLoss) {
    if (track == null) return;
    if (loading) release();
    if (playing) {
      media.pause();
      save();
      playing = false;
      main.removeCallbacks(checkpoint);
    }
    resume = transientLoss;
    if (!resume) sound.abandonAudioFocusRequest(focus);
    publish();
  }

  private void release() {
    if (request != null) request.cancel(true);
    main.removeCallbacks(checkpoint);
    save();
    profile.detach();
    if (media != null) media.release();
    media = null;
    duration = 0;
    ready = loading = playing = resume = false;
  }

  void stop() {
    timer(0);
    release();
    sound.abandonAudioFocusRequest(focus);
    track = null;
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
