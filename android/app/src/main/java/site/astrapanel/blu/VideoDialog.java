package site.astrapanel.blu;

import static android.view.ViewGroup.LayoutParams.*;
import static site.astrapanel.blu.R.string.*;

import android.app.*;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.TextUtils;
import android.view.*;
import android.view.accessibility.AccessibilityManager;
import android.widget.*;
import java.util.List;
import java.util.concurrent.ExecutorService;

/**
 * Full-window companion to the service player. Resizing moves controls around one video surface.
 */
final class VideoDialog extends Dialog implements Icons, VideoLoader.Output, VideoSurface.Listener {
  private static final int ROSE = 0xfff6b3c6,
      INK = 0xfffaf7f8,
      MUTED = 0xffd5cdd0,
      PANEL = 0xff393438;
  private final Activity host;
  private final Playback audio;
  private final Track item;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final VideoLoader loader;
  private final Typeface icons;
  private final int previousOrientation;
  private final FrameLayout root, stage;
  private final VideoSurface picture;
  private final ImageView cover;
  private final LinearLayout header, meta, timeline, actions, transport, notice, recovery;
  private final TextView heading,
      title,
      artist,
      positionLabel,
      durationLabel,
      toggle,
      status,
      retryButton,
      quality,
      sizing,
      expand;
  private final SeekBar seek;
  private final ProgressBar spinner;
  private AlertDialog picker;
  private boolean wide,
      controls = true,
      changedOrientation,
      fill,
      dragging,
      showingFrame,
      waiting,
      failed,
      running;
  private int resolution;
  private long hideAt;
  private final Rect safe = new Rect();

  VideoDialog(Activity a, Playback player, ExecutorService io) {
    this(a, player, io, () -> VideoSurface.create(a.getApplicationContext()));
  }

  VideoDialog(
      Activity a,
      Playback player,
      ExecutorService io,
      java.util.function.Supplier<androidx.media3.exoplayer.ExoPlayer> factory) {
    super(a, R.style.Blu);
    host = a;
    audio = player;
    item = player.track;
    previousOrientation = a.getRequestedOrientation();
    icons = Typeface.createFromAsset(a.getAssets(), "remixicon.ttf");
    loader =
        new VideoLoader(
            item, VideoSources.target(a), io, url -> Catalog.json(url, true, 3000), this);
    root =
        new FrameLayout(a) {
          @Override
          protected void onMeasure(int w, int h) {
            arrange(MeasureSpec.getSize(w), MeasureSpec.getSize(h));
            super.onMeasure(w, h);
          }
        };
    root.setBackground(Ambient.background(player.shade()));
    stage = new FrameLayout(a);
    stage.setClipToOutline(true);
    stage.setBackground(round(Color.BLACK, 16));
    picture = new VideoSurface(a, audio, this, factory);
    stage.addView(picture, MATCH_PARENT, MATCH_PARENT);
    cover = Artwork.view(a, item);
    cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
    cover.setBackgroundColor(0xff30282d);
    stage.addView(cover, MATCH_PARENT, MATCH_PARENT);
    notice = column();
    notice.setGravity(Gravity.CENTER);
    notice.setPadding(dp(12), 0, dp(12), 0);
    notice.setBackgroundColor(0x98000000);
    spinner = new ProgressBar(a);
    spinner.setIndeterminateTintList(ColorStateList.valueOf(ROSE));
    notice.addView(spinner, dp(30), dp(30));
    status = label("", 15, INK);
    status.setGravity(Gravity.CENTER);
    status.setMaxLines(3);
    status.setPadding(0, dp(8), 0, dp(9));
    status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    notice.addView(status);
    recovery = row();
    retryButton = pill(s(retry), this::restart);
    retryButton.setTextColor(0xff281c21);
    retryButton.setBackground(round(ROSE, 24));
    retryButton.setPadding(dp(12), 0, dp(12), 0);
    recovery.addView(retryButton);
    recovery.addView(new Space(a), dp(8), 1);
    TextView backToAudio = pill(s(video_audio), this::dismiss);
    backToAudio.setPadding(dp(12), 0, dp(12), 0);
    recovery.addView(backToAudio);
    notice.addView(recovery);
    stage.addView(notice, MATCH_PARENT, MATCH_PARENT);
    stage.setOnClickListener(
        v -> {
          if (wide && showingFrame && !waiting) showControls(!controls);
        });
    stage.setContentDescription(s(video_show));

    header = row();
    heading = label(s(video_title), 19, INK);
    heading.setTypeface(Typeface.DEFAULT_BOLD);
    header.addView(heading, flex());
    TextView done = pill(s(close), this::dismiss);
    done.setTextColor(ROSE);
    header.addView(done);

    meta = column();
    meta.setGravity(Gravity.CENTER_VERTICAL);
    title = label(item.title, 21, INK);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    title.setMaxLines(2);
    meta.addView(title);
    artist = label(item.artist, 15, MUTED);
    artist.setPadding(0, dp(4), 0, 0);
    meta.addView(artist);

    timeline = row();
    positionLabel = label("0:00", 13, INK);
    durationLabel = label(Track.clock(audio.duration), 13, INK);
    timeline.addView(positionLabel);
    seek = new SeekBar(a);
    seek.setContentDescription(s(position));
    seek.setProgressTintList(ColorStateList.valueOf(ROSE));
    seek.setThumbTintList(ColorStateList.valueOf(ROSE));
    seek.setProgressBackgroundTintList(ColorStateList.valueOf(0x66ffffff));
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onProgressChanged(SeekBar bar, int ms, boolean user) {
            if (user) {
              positionLabel.setText(Track.clock(ms));
              if (!dragging) jump(ms);
            }
          }

          public void onStartTrackingTouch(SeekBar bar) {
            dragging = true;
          }

          public void onStopTrackingTouch(SeekBar bar) {
            dragging = false;
            jump(bar.getProgress());
          }
        });
    timeline.addView(seek, new LinearLayout.LayoutParams(0, dp(48), 1));
    timeline.addView(durationLabel);
    transport = row();
    transport.addView(
        icon("\uF352", video_rewind, () -> jump(audio.position() - 10000)), dp(56), dp(56));
    transport.addView(new Space(a), dp(18), 1);
    toggle =
        icon(
            PLAY,
            play,
            () -> {
              if (audio.active()) audio.pause();
              else audio.play();
              refreshTransport();
            });
    toggle.setTextSize(36);
    toggle.setTextColor(0xff201c1e);
    toggle.setBackground(round(INK, 40));
    transport.addView(toggle, dp(72), dp(72));
    transport.addView(new Space(a), dp(18), 1);
    transport.addView(
        icon("\uF32B", video_forward, () -> jump(audio.position() + 10000)), dp(56), dp(56));
    actions = row();
    quality = pill(s(video_auto), this::choose);
    quality.setTextColor(ROSE);
    quality.setPadding(dp(11), 0, dp(11), 0);
    actions.addView(quality);
    actions.addView(new Space(a), dp(8), 1);
    sizing =
        pill(
            s(video_fit),
            () -> {
              fill = !fill;
              picture.fit(fill);
              updateSizing();
            });
    sizing.setPadding(dp(12), 0, dp(12), 0);
    actions.addView(sizing);
    actions.addView(new Space(a), dp(8), 1);
    expand = icon("\uED9C", video_landscape, this::rotate);
    actions.addView(expand, dp(48), dp(48));

    for (View v : new View[] {stage, header, meta, timeline, transport, actions}) root.addView(v);
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      root.setOnApplyWindowInsetsListener(
          (v, insets) -> {
            Insets i =
                insets.getInsets(
                    WindowInsets.Type.displayCutout() | WindowInsets.Type.systemBars());
            if (safe.left != i.left
                || safe.top != i.top
                || safe.right != i.right
                || safe.bottom != i.bottom) {
              safe.set(i.left, i.top, i.right, i.bottom);
              root.requestLayout();
            }
            return insets;
          });
    } else root.setFitsSystemWindows(true);
    setContentView(root);
    getWindow().setLayout(MATCH_PARENT, MATCH_PARENT);
    refreshTransport();
  }

  private String s(int id) {
    return host.getString(id);
  }

  private int dp(int n) {
    return Math.round(n * host.getResources().getDisplayMetrics().density);
  }

  private LinearLayout column() {
    LinearLayout box = new LinearLayout(host);
    box.setOrientation(LinearLayout.VERTICAL);
    return box;
  }

  private LinearLayout row() {
    LinearLayout box = new LinearLayout(host);
    box.setGravity(Gravity.CENTER);
    return box;
  }

  private LinearLayout.LayoutParams flex() {
    return new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
  }

  private GradientDrawable round(int color, int radius) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(color);
    g.setCornerRadius(dp(radius));
    return g;
  }

  private TextView label(String text, int size, int color) {
    TextView v = new TextView(host);
    v.setText(text);
    v.setTextSize(size);
    v.setTextColor(color);
    v.setMaxLines(1);
    v.setEllipsize(TextUtils.TruncateAt.END);
    return v;
  }

  private TextView pill(String text, Runnable click) {
    TextView v = label(text, 14, INK);
    v.setGravity(Gravity.CENTER);
    v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    v.setMinHeight(dp(46));
    v.setPadding(dp(16), 0, dp(16), 0);
    v.setBackground(round(PANEL, 24));
    v.setOnClickListener(
        b -> {
          deferHide();
          click.run();
        });
    return v;
  }

  private TextView icon(String glyph, int description, Runnable click) {
    TextView v = pill(glyph, click);
    v.setPadding(0, 0, 0, 0);
    v.setTextSize(25);
    v.setTypeface(icons);
    v.setContentDescription(s(description));
    v.setBackground(round(0x7f171417, 32));
    return v;
  }

  // Size the same children in place. In landscape the stage runs behind both toolbars.
  private void place(View v, int x, int y, int w, int h) {
    FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
    lp.gravity = Gravity.LEFT | Gravity.TOP;
    lp.leftMargin = x;
    lp.topMargin = y;
    lp.width = Math.max(1, w);
    lp.height = Math.max(1, h);
  }

  private boolean arranged;

  private void arrange(int width, int height) {
    int w = width - safe.left - safe.right, h = height - safe.top - safe.bottom;
    if (w <= 0 || h <= 0) return;
    boolean landscape = width > height;
    if (!arranged || landscape != wide) {
      arranged = true;
      wide = landscape;
      stage.setBackground(round(Color.BLACK, wide ? 0 : 16));
      heading.setText(wide ? item.title : s(video_title));
      heading.setTextSize(wide ? 16 : 19);
      header.setBackground(wide ? fade(false) : null);
      timeline.setBackground(wide ? fade(true) : null);
      meta.setVisibility(wide ? View.GONE : View.VISIBLE);
      expand.setText(wide ? "\uED9A" : "\uED9C");
      expand.setContentDescription(s(wide ? video_exit : video_landscape));
      stage.setClickable(wide);
      stage.setImportantForAccessibility(
          wide ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
      showControls(true);
      root.post(
          () -> {
            if (running) bars();
          });
    }
    int pad = Math.min(dp(20), w / 18), left = safe.left + pad, top = safe.top;
    if (wide) {
      place(stage, 0, 0, width, height);
      int tools = Math.min(dp(280), w - dp(78));
      actions.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
      header.setPadding(left, top, safe.right + pad + tools, 0);
      place(header, 0, 0, width, top + dp(64));
      place(actions, width - safe.right - pad - tools, top + dp(8), tools, dp(48));
      place(transport, safe.left, top + (h - dp(76)) / 2, w, dp(76));
      timeline.setPadding(left, 0, pad + safe.right, safe.bottom);
      place(timeline, 0, height - safe.bottom - dp(64), width, safe.bottom + dp(64));
    } else {
      int content = Math.min(w - 2 * pad, dp(720)), x = safe.left + (w - content) / 2;
      boolean compact = h < dp(580);
      int detail = compact ? dp(62) : dp(92);
      int deck = detail + dp(48 + 80 + 48);
      int gap = Math.max(0, Math.min(dp(26), (h - dp(56) - deck - content * 9 / 16) / 6));
      int video = Math.max(dp(100), Math.min(content * 9 / 16, h - dp(56) - deck - 3 * gap));
      int y = top + dp(56) + Math.max(0, h - dp(56) - deck - video - 2 * gap) / 3;
      actions.setGravity(Gravity.CENTER);
      header.setPadding(0, 0, 0, 0);
      timeline.setPadding(0, 0, 0, 0);
      title.setMaxLines(compact ? 1 : 2);
      place(header, x, top + dp(4), content, dp(52));
      place(stage, x, y, content, video);
      y += video + gap;
      place(meta, x, y, content, detail);
      y += detail;
      place(timeline, x, y, content, dp(48));
      y += dp(48) + gap / 2;
      place(transport, x, y, content, dp(80));
      place(actions, x, y + dp(80) + gap, content, dp(48));
    }
  }

  private GradientDrawable fade(boolean bottom) {
    return new GradientDrawable(
        bottom ? GradientDrawable.Orientation.BOTTOM_TOP : GradientDrawable.Orientation.TOP_BOTTOM,
        new int[] {0xcc000000, 0x00000000});
  }

  private void bars() {
    Window window = getWindow();
    if (Build.VERSION.SDK_INT >= 30) {
      WindowInsetsController c = window.getInsetsController();
      if (c == null) return;
      c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
      if (wide) c.hide(WindowInsets.Type.systemBars());
      else c.show(WindowInsets.Type.systemBars());
    } else
      window
          .getDecorView()
          .setSystemUiVisibility(
              wide
                  ? View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                      | View.SYSTEM_UI_FLAG_FULLSCREEN
                      | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                  : 0);
  }

  private void rotate() {
    changedOrientation = true;
    host.setRequestedOrientation(
        wide
            ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
  }

  @Override
  public void onBackPressed() {
    if (wide && host.getRequestedOrientation() != ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
      rotate();
    else dismiss();
  }

  private void deferHide() {
    hideAt = SystemClock.uptimeMillis() + 3200;
  }

  private void showControls(boolean show) {
    controls = show || !wide;
    deferHide();
    int visibility = controls ? View.VISIBLE : View.INVISIBLE;
    header.setVisibility(visibility);
    actions.setVisibility(visibility);
    timeline.setVisibility(visibility);
    transport.setVisibility(
        controls && (!wide || (showingFrame && !waiting)) ? View.VISIBLE : View.INVISIBLE);
  }

  private void choose() {
    List<Integer> heights = loader.heights();
    if (heights.isEmpty()) return;
    heights.add(0, 0);
    String[] labels = new String[heights.size()];
    labels[0] = s(video_auto);
    for (int i = 1; i < labels.length; i++) labels[i] = heights.get(i) + "p";
    picker =
        new AlertDialog.Builder(host, R.style.Blu_VideoPicker)
            .setTitle(video_quality)
            .setSingleChoiceItems(
                labels,
                heights.indexOf(loader.selected()),
                (dialog, index) -> {
                  dialog.dismiss();
                  int selected = heights.get(index);
                  if (selected != loader.selected() || failed) loader.select(selected);
                })
            .setNegativeButton(android.R.string.cancel, null)
            .create();
    picker.setOnDismissListener(
        d -> {
          picker = null;
          deferHide();
          if (running) bars();
        });
    picker.show();
  }

  private void updateSizing() {
    String text;
    if (item.local()) text = s(video_original);
    else if (loader.selected() > 0) text = loader.selected() + "p";
    else text = s(video_auto) + (resolution > 0 ? " · " + resolution + "p" : "");
    boolean enabled = !loader.heights().isEmpty();
    quality.setText(text + (enabled ? "  ▾" : ""));
    quality.setEnabled(enabled);
    quality.setContentDescription(s(video_quality) + ", " + text);
    sizing.setText(s(fill ? video_fill : video_fit));
    sizing.setContentDescription(s(fill ? video_fit : video_fill));
  }

  private void jump(int at) {
    if (audio.duration <= 0) return;
    at = Math.max(0, Math.min(audio.duration, at));
    audio.seek(at);
    deferHide();
  }

  private void refreshTransport() {
    boolean active = audio.active();
    String glyph = active ? PAUSE : PLAY;
    if (!glyph.contentEquals(toggle.getText())) {
      deferHide();
      toggle.setText(glyph);
      toggle.setContentDescription(s(active ? pause : play));
    }
    seek.setEnabled(audio.duration > 0);
    if (!dragging) {
      int at = audio.position();
      seek.setMax(Math.max(1, audio.duration));
      seek.setProgress(at);
      if (!Track.clock(at).contentEquals(positionLabel.getText()))
        positionLabel.setText(Track.clock(at));
      if (!Track.clock(audio.duration).contentEquals(durationLabel.getText()))
        durationLabel.setText(Track.clock(audio.duration));
    }
    root.setKeepScreenOn(active && !failed);
  }

  @Override
  public void restart() {
    if (loader.selected() != 0) loader.select(0);
    else loader.start(host, null);
  }

  @Override
  public void message(int text) {
    picture.clear();
    audio.videoWaiting(picture, true, 0);
    showingFrame = waiting = failed = false;
    resolution = 0;
    cover.setVisibility(View.VISIBLE);
    recovery.setVisibility(View.GONE);
    spinner.setVisibility(View.VISIBLE);
    status.setText(text);
    notice.setVisibility(View.VISIBLE);
    updateSizing();
    showControls(true);
  }

  @Override
  public void open(VideoSources.Clip clip) {
    // A resolved address is only a candidate. Auto displays the decoded height after first frame.
    picture.open(clip);
  }

  @Override
  public void failed(int reason) {
    message(reason);
    failed = true;
    audio.videoFailed(picture);
    refreshTransport();
    spinner.setVisibility(View.GONE);
    if (reason != video_missing || item.publicTrack()) {
      recovery.setVisibility(View.VISIBLE);
      retryButton.setText(loader.selected() == 0 ? retry : video_try_auto);
    }
    root.setKeepScreenOn(false);
  }

  @Override
  public void rejected(int reason) {
    loader.reject(reason);
  }

  @Override
  public void tracksReady() {
    if (running && !failed && !showingFrame) {
      loader.tracksReady();
      status.setText(video_preparing_picture);
    }
  }

  @Override
  public void frame(int height) {
    if (!running || failed) return;
    loader.frame();
    resolution = height;
    updateSizing();
    showingFrame = true;
    cover.setVisibility(View.GONE);
    buffering(false);
  }

  @Override
  public void buffering(boolean stalled) {
    if (!showingFrame || failed) return;
    waiting = stalled;
    audio.videoWaiting(picture, stalled, picture.duration());
    loader.buffering(stalled);
    status.setText(video_buffer);
    spinner.setVisibility(stalled ? View.VISIBLE : View.GONE);
    notice.setVisibility(stalled ? View.VISIBLE : View.GONE);
    showControls(true);
  }

  @Override
  public void ended() {
    if (!running || !audio.owns(picture)) return;
    audio.videoEnded(picture);
    dismiss();
  }

  private final Runnable tick =
      new Runnable() {
        public void run() {
          if (!running) return;
          if (audio.track != item || !audio.owns(picture) || host.isFinishing()) {
            dismiss();
            return;
          }
          refreshTransport();
          if (wide && showingFrame && !waiting && !dragging && picker == null) {
            if (!audio.isPlaying() && !controls) showControls(true);
            if (controls
                && audio.isPlaying()
                && SystemClock.uptimeMillis() >= hideAt
                && !host.getSystemService(AccessibilityManager.class).isTouchExplorationEnabled())
              showControls(false);
          }
          main.postDelayed(this, 250);
        }
      };

  @Override
  protected void onStart() {
    super.onStart();
    running = true;
    VideoSources recent = audio.videoSources(item);
    audio.enterVideo(picture);
    loader.start(host, recent);
    main.post(tick);
  }

  @Override
  protected void onStop() {
    running = false;
    main.removeCallbacksAndMessages(null);
    if (picker != null) picker.dismiss();
    loader.stop();
    audio.leaveVideo(picture);
    if (changedOrientation && !host.isFinishing())
      host.setRequestedOrientation(previousOrientation);
    super.onStop();
  }
}
