package site.astrapanel.blu;

import android.app.*;
import android.content.*;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.*;
import android.text.format.Formatter;
import java.io.*;
import java.net.HttpURLConnection;
import java.util.*;
import java.util.concurrent.*;

public final class Downloads extends Service {
  private static final int NOTICE = 22;
  private static final String CHANNEL = "downloads";
  private static final Map<String, Job> jobs = new LinkedHashMap<>();
  private final ExecutorService io = Executors.newSingleThreadExecutor();
  private final Handler main = new Handler(Looper.getMainLooper());
  private Library db;
  private int lastStart;
  static Runnable changed;

  static class Job {
    final Track track;
    volatile boolean cancelled;
    volatile long count, total;

    Job(Track t) {
      track = t;
    }

    int percent() {
      return total > 0 ? (int) Math.min(99, count * 100 / total) : -1;
    }

    String label(Context c) {
      return (percent() < 0 ? "" : percent() + "%  ·  ") + Formatter.formatShortFileSize(c, count);
    }
  }

  static Job job(Track t) {
    return jobs.get(t.id);
  }

  static void save(Context c, Track t, Uri source) {
    Intent i = new Intent(c, Downloads.class).putExtra("track", t);
    if (source != null) i.setData(source).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    c.startForegroundService(i);
  }

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public void onCreate() {
    db = Library.get(this);
    getSystemService(NotificationManager.class)
        .createNotificationChannel(
            new NotificationChannel(
                CHANNEL, getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW));
  }

  @Override
  public int onStartCommand(Intent i, int flags, int id) {
    lastStart = id;
    Track t = (Track) i.getSerializableExtra("track");
    if (t != null && job(t) == null && !db.audio(t).exists()) {
      Job j = new Job(t);
      jobs.put(t.id, j);
      db.status(t, "saving");
      update();
      if (changed != null) changed.run();
      io.execute(() -> transfer(j, i.getData()));
    } else {
      if (i.hasExtra("cancel")) {
        Job job = jobs.get(i.getStringExtra("cancel"));
        if (job != null) job.cancelled = true;
      }
      update();
    }
    return START_NOT_STICKY;
  }

  private void update() {
    if (jobs.isEmpty()) {
      stopForeground(STOP_FOREGROUND_REMOVE);
      stopSelf(lastStart);
      return;
    }
    Job j = jobs.values().iterator().next();
    Intent stop = new Intent(this, Downloads.class).putExtra("cancel", j.track.id);
    Intent open = new Intent(this, MainActivity.class).setAction("showDownloads");
    startForeground(
        NOTICE,
        new Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.sound)
            .setContentTitle(j.track.title)
            .setContentText(j.label(this))
            .setProgress(100, Math.max(0, j.percent()), j.percent() < 0)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(android.R.string.cancel),
                PendingIntent.getService(
                    this,
                    0,
                    stop,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
            .build());
  }

  private void transfer(Job j, Uri uri) {
    File part = db.partial(j.track);
    HttpURLConnection conn = null;
    boolean complete = false;
    try {
      if (j.cancelled) throw new InterruptedIOException();
      InputStream stream;
      if (uri == null) {
        conn = Catalog.open(Catalog.stream(this, j.track), 15000);
        j.total = conn.getContentLengthLong();
        stream = conn.getInputStream();
      } else {
        stream = getContentResolver().openInputStream(uri);
        if (stream == null) throw new FileNotFoundException();
      }
      try (InputStream in = stream;
          FileOutputStream out = new FileOutputStream(part)) {
        if (j.total > part.getUsableSpace()) throw new IOException("Storage full");
        byte[] bytes = new byte[65536];
        long notified = 0;
        int n;
        while ((n = in.read(bytes)) != -1) {
          if (j.cancelled || Thread.currentThread().isInterrupted())
            throw new InterruptedIOException();
          out.write(bytes, 0, n);
          j.count += n;
          long now = SystemClock.elapsedRealtime();
          if (now - notified > 450) {
            main.post(
                () -> {
                  if (job(j.track) == j) update();
                });
            notified = now;
          }
        }
        out.getFD().sync();
      }
      if (j.count < 1 || (j.total > 0 && j.total != j.count) || !hasAudio(part))
        throw new IOException("Invalid audio");
      if (!j.cancelled) complete = part.renameTo(db.audio(j.track));
    } catch (Exception ignored) {
      // A partial transfer stays out of the playable list.
    } finally {
      if (conn != null) conn.disconnect();
      if (!complete) part.delete();
      String state = complete ? "saved" : j.cancelled ? "cancelled" : "failed";
      main.post(
          () -> {
            if (job(j.track) != j) return;
            db.status(j.track, state);
            if ("saved".equals(state)) Artwork.request(this, j.track, ignored -> {});
            jobs.remove(j.track.id);
            update();
            if (changed != null) changed.run();
          });
    }
  }

  private boolean hasAudio(File part) throws IOException {
    MediaExtractor e = new MediaExtractor();
    try {
      e.setDataSource(part.getAbsolutePath());
      for (int n = 0; n < e.getTrackCount(); n++) {
        String mime = e.getTrackFormat(n).getString(MediaFormat.KEY_MIME);
        if (mime != null && mime.startsWith("audio/")) return true;
      }
      return false;
    } finally {
      e.release();
    }
  }

  @Override
  public void onTimeout(int startId, int fgsType) {
    stopSelf();
  }

  @Override
  public void onDestroy() {
    for (Job j : jobs.values()) {
      j.cancelled = true;
      db.status(j.track, db.audio(j.track).exists() ? "saved" : "interrupted");
    }
    jobs.clear();
    io.shutdownNow();
    if (changed != null) changed.run();
    super.onDestroy();
  }
}
