package site.astrapanel.blu;

import static android.view.ViewGroup.LayoutParams.*;
import static site.astrapanel.blu.R.string.*;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * The service owns the audio and queue. A supplemental view can close without interrupting them.
 */
final class PlayerExtras extends Dialog {
  private final Activity host;
  private final Playback player;
  private final Track item;
  private final ExecutorService io;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final LinearLayout panel;
  private final TextView status, transport;
  private final SeekBar seek;
  private final FrameLayout stage;
  private Future<?> request;
  private VideoView video;
  private boolean ready, dragging;
  private ListView list;
  private List<TimedText> lines;
  private int highlighted = -1;

  PlayerExtras(
      Activity a, Playback p, ExecutorService executor, boolean watch, Consumer<Track> importer) {
    super(a, android.R.style.Theme_Material_NoActionBar);
    host = a;
    player = p;
    item = p.track;
    io = executor;
    panel = new LinearLayout(a);
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setBackgroundColor(0xff1c1c1d);
    panel.setFitsSystemWindows(true);
    int margin = dp(14);
    LinearLayout header = new LinearLayout(a);
    header.setGravity(Gravity.CENTER_VERTICAL);
    header.setPadding(margin, 0, margin, 0);
    TextView title = label(a.getString(watch ? video_title : lyrics), 19);
    header.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
    if (!watch)
      header.addView(
          action(
              import_lrc,
              () -> {
                dismiss();
                importer.accept(item);
              }));
    header.addView(action(close, this::dismiss));
    panel.addView(header);
    stage = new FrameLayout(a);
    panel.addView(stage, new LinearLayout.LayoutParams(MATCH_PARENT, 0, 1));
    status = label(a.getString(preparing), 16);
    status.setGravity(Gravity.CENTER);
    status.setPadding(margin, 0, margin, 0);
    stage.addView(status, MATCH_PARENT, MATCH_PARENT);
    TextView current = label(item.title, 16);
    current.setMaxLines(1);
    current.setEllipsize(android.text.TextUtils.TruncateAt.END);
    current.setPadding(margin, 0, margin, 0);
    panel.addView(current);
    LinearLayout controls = new LinearLayout(a);
    controls.setGravity(Gravity.CENTER_VERTICAL);
    transport =
        action(
            play,
            () -> {
              if (player.active()) player.pause();
              else player.play();
            });
    controls.addView(transport);
    seek = new SeekBar(a);
    seek.setContentDescription(a.getString(position));
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onProgressChanged(SeekBar s, int progress, boolean user) {}

          public void onStartTrackingTouch(SeekBar s) {
            dragging = true;
          }

          public void onStopTrackingTouch(SeekBar s) {
            player.seek(s.getProgress());
            dragging = false;
          }
        });
    controls.addView(seek, new LinearLayout.LayoutParams(0, dp(54), 1));
    panel.addView(controls);
    setContentView(panel);
    setOnDismissListener(
        d -> {
          main.removeCallbacksAndMessages(null);
          if (request != null) request.cancel(true);
          if (video != null) video.stopPlayback();
        });
    if (watch) startVideo();
    else loadLyrics();
  }

  private int dp(int n) {
    return Math.round(n * host.getResources().getDisplayMetrics().density);
  }

  private TextView label(String text, int size) {
    TextView v = new TextView(host);
    v.setText(text);
    v.setTextSize(size);
    v.setTextColor(Color.WHITE);
    return v;
  }

  private TextView action(int id, Runnable click) {
    TextView v = label(host.getString(id), 15);
    v.setPadding(dp(12), 0, dp(12), 0);
    v.setTextColor(0xfff6b3c6);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(dp(56));
    v.setOnClickListener(x -> click.run());
    return v;
  }

  @Override
  protected void onStart() {
    super.onStart();
    main.post(tick);
  }

  @Override
  protected void onStop() {
    main.removeCallbacks(tick);
    super.onStop();
  }

  private void startVideo() {
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    stage.setBackgroundColor(Color.BLACK);
    video = new VideoView(host);
    video.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE);
    stage.addView(
        video, 0, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER));
    video.setOnErrorListener(
        (p, a, b) -> {
          videoError();
          return true;
        });
    video.setOnPreparedListener(
        p -> {
          p.setVolume(0, 0);
          if (p.getVideoWidth() == 0 && p.getVideoHeight() == 0) {
            boolean picture = false;
            for (MediaPlayer.TrackInfo info : p.getTrackInfo())
              if (info.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO)
                picture = true;
            if (!picture) {
              videoError();
              return;
            }
          }
          status.setVisibility(View.GONE);
          ready = true;
          video.seekTo(player.position());
        });
    request =
        io.submit(
            () -> {
              try {
                String url = Catalog.video(host, item);
                main.post(
                    () -> {
                      if (isShowing()) video.setVideoPath(url);
                    });
              } catch (Exception e) {
                main.post(this::videoError);
              }
            });
  }

  private void videoError() {
    ready = false;
    status.setText(video_missing);
    status.setVisibility(View.VISIBLE);
    if (video != null) video.setVisibility(View.GONE);
  }

  private static File textFile(Activity a, Track t) {
    return new File(a.getFilesDir(), t.id + ".lrc");
  }

  static void importLyrics(Activity a, Track t, Uri uri) throws Exception {
    if (uri == null || !"content".equals(uri.getScheme())) throw new IOException();
    try (InputStream in = a.getContentResolver().openInputStream(uri);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
      if (in == null) throw new FileNotFoundException();
      byte[] buf = new byte[8192];
      int n;
      while ((n = in.read(buf)) != -1) {
        if (bytes.size() + n > 524288) throw new IOException("Too large");
        bytes.write(buf, 0, n);
      }
      if (TimedText.parse(bytes.toString("UTF-8")).isEmpty())
        throw new IOException("No timestamps");
      File target = textFile(a, t), tmp = File.createTempFile("lyrics", ".tmp", a.getFilesDir());
      try {
        Files.write(tmp.toPath(), bytes.toByteArray());
        if (!tmp.renameTo(target)) throw new IOException();
      } finally {
        tmp.delete();
      }
    }
  }

  private void loadLyrics() {
    request =
        io.submit(
            () -> {
              try {
                File file = textFile(host, item);
                String raw =
                    file.exists()
                        ? new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)
                        : item.privateTrack() ? Navidrome.require(item).lyrics(item) : "";
                List<TimedText> parsed = TimedText.parse(raw);
                main.post(
                    () -> {
                      if (isShowing()) display(parsed);
                    });
              } catch (Exception e) {
                main.post(() -> status.setText(lyrics_hint));
              }
            });
  }

  private void display(List<TimedText> data) {
    if (data.isEmpty()) {
      status.setText(lyrics_hint);
      return;
    }
    status.setVisibility(View.GONE);
    lines = data;
    list = new ListView(host);
    list.setDivider(null);
    list.setPadding(0, dp(26), 0, dp(26));
    list.setClipToPadding(false);
    list.setAdapter(
        new BaseAdapter() {
          public int getCount() {
            return data.size();
          }

          public Object getItem(int i) {
            return data.get(i);
          }

          public long getItemId(int i) {
            return i;
          }

          public View getView(int i, View recycled, ViewGroup parent) {
            TextView row = recycled == null ? label("", 21) : (TextView) recycled;
            row.setPadding(dp(24), dp(12), dp(24), dp(12));
            row.setText(data.get(i).text);
            row.setTextColor(i == highlighted ? 0xfff6b3c6 : 0xffbdb7ba);
            row.setTypeface(Typeface.DEFAULT, i == highlighted ? Typeface.BOLD : Typeface.NORMAL);
            return row;
          }
        });
    list.setOnItemClickListener((parent, row, i, id) -> player.seek(data.get(i).at));
    stage.addView(list, MATCH_PARENT, MATCH_PARENT);
  }

  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!isShowing()) return;
          if (player.track != item || host.isFinishing()) {
            dismiss();
            return;
          }
          int at = player.position();
          transport.setText(player.active() ? pause : play);
          if (!dragging) {
            seek.setMax(Math.max(1, player.duration));
            seek.setProgress(at);
          }
          if (ready && video != null) {
            if (Math.abs(at - video.getCurrentPosition()) > 650) video.seekTo(at);
            if (player.isPlaying() && !video.isPlaying()) video.start();
            if (!player.isPlaying() && video.isPlaying()) video.pause();
          }
          if (lines != null) {
            int next = TimedText.active(lines, at);
            if (next != highlighted) {
              highlighted = next;
              ((BaseAdapter) list.getAdapter()).notifyDataSetChanged();
              if (next >= 0) list.smoothScrollToPositionFromTop(next, stage.getHeight() / 3, 200);
            }
          }
          main.postDelayed(this, 250);
        }
      };
}
