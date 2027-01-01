package site.astrapanel.blu;

import static android.view.ViewGroup.LayoutParams.*;
import static site.astrapanel.blu.R.string.*;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.*;
import android.text.format.Formatter;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import android.widget.LinearLayout.LayoutParams;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements Icons {
  private static final int BG = 0xff1c1c1d,
      PANEL = 0xff2b292c,
      INK = 0xfffaf7f8,
      MUTED = 0xffb9b5b8,
      ROSE = 0xfff6b3c6;
  private final Handler main = new Handler(Looper.getMainLooper());
  private final ExecutorService io = Executors.newFixedThreadPool(3);
  private final Map<Downloads.Job, TextView> counters = new HashMap<>();
  private final Map<Integer, Bitmap> tiles = new HashMap<>();
  private Bitmap sheet;
  private Typeface icons;
  private Library db;
  private List<Discovery.Artist> profiles;
  private Dialog overlay;
  private int wash;
  private Playback player;
  private LinearLayout root, body, bar;
  private ScrollView scroll;
  private int page = browse, last = browse, section = favorites;
  private String query = "", filterText = "";
  private boolean attempts, busy, seeking;
  private int problem;
  private SeekBar scrub;
  private TextView elapsed;
  private List<Track> results = new ArrayList<>();
  private Future<?> task;
  private int searchId;
  private boolean privateSearch;
  private Track lyricsTarget;
  private Dialog extras;
  private boolean syncing, connecting;
  private final ServiceConnection connection =
      new ServiceConnection() {
        public void onServiceConnected(ComponentName n, IBinder b) {
          player = ((Playback.Connection) b).player();
          player.listener = MainActivity.this::playerChanged;
          draw();
        }

        public void onServiceDisconnected(ComponentName n) {
          player = null;
          draw();
        }
      };

  @Override
  public void onCreate(Bundle state) {
    setTheme(R.style.Blu);
    super.onCreate(state);
    if (Build.VERSION.SDK_INT >= 31
        && state == null
        && Intent.ACTION_MAIN.equals(getIntent().getAction())
        && android.animation.ValueAnimator.areAnimatorsEnabled()) {
      getSplashScreen()
          .setOnExitAnimationListener(
              view ->
                  view.animate().alpha(0f).setDuration(240).withEndAction(view::remove).start());
    }
    db = Library.get(this);
    profiles = Discovery.load(this);
    icons = Typeface.createFromAsset(getAssets(), "remixicon.ttf");
    try (InputStream stream = getAssets().open("covers.webp")) {
      sheet = BitmapFactory.decodeStream(stream);
    } catch (IOException ignored) {
    }
    root = column();
    root.setBackgroundColor(BG);
    if (Build.VERSION.SDK_INT >= 30) {
      getWindow().setDecorFitsSystemWindows(false);
      root.setOnApplyWindowInsetsListener(
          (view, insets) -> {
            Insets i =
                insets.getInsets(
                    WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout()
                        | WindowInsets.Type.ime());
            view.setPadding(i.left, i.top, i.right, i.bottom);
            return insets;
          });
    }
    if (Build.VERSION.SDK_INT >= 33)
      getOnBackInvokedDispatcher()
          .registerOnBackInvokedCallback(
              android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
    setContentView(root);
    if (state != null) {
      page = state.getInt("page", browse);
      last = state.getInt("last", browse);
      section = state.getInt("section", favorites);
      attempts = state.getBoolean("attempts");
      lyricsTarget = (Track) state.getSerializable("lyricsTarget");
      privateSearch = state.getBoolean("privateSearch");
      query = state.getString("query", "");
      if (page == search && !query.isEmpty()) find(query);
    } else if (!Catalog.online(this) && !db.saved().isEmpty()) page = downloads;
    if (state == null) route(getIntent());
    bindService(new Intent(this, Playback.class), connection, BIND_AUTO_CREATE);
    draw();
  }

  @Override
  protected void onSaveInstanceState(Bundle s) {
    super.onSaveInstanceState(s);
    s.putInt("page", page);
    s.putInt("last", last);
    s.putInt("section", section);
    s.putBoolean("attempts", attempts);
    s.putString("query", query);
    s.putBoolean("privateSearch", privateSearch);
    s.putSerializable("lyricsTarget", lyricsTarget);
  }

  @Override
  public void onConfigurationChanged(android.content.res.Configuration configuration) {
    super.onConfigurationChanged(configuration);
    if (root != null) refresh();
  }

  @Override
  protected void onStart() {
    super.onStart();
    failedCharts.clear();
    Downloads.changed = this::refresh;
    main.post(tick);
    refresh();
  }

  @Override
  protected void onStop() {
    if (extras != null) extras.dismiss();
    Downloads.changed = null;
    main.removeCallbacks(tick);
    navigation++;
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    if (player != null) player.listener = null;
    unbindService(connection);
    if (overlay != null) overlay.dismiss();
    io.shutdownNow();
    super.onDestroy();
  }

  @Override
  protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    route(i);
    draw();
  }

  private void route(Intent i) {
    if ("showDownloads".equals(i.getAction())) {
      page = downloads;
      attempts = true;
    }
    if ("showPlayback".equals(i.getAction())) page = now;
    if (Intent.ACTION_SEND.equals(i.getAction())) {
      String shared = i.getStringExtra(Intent.EXTRA_TEXT);
      if (shared != null) {
        privateSearch = false;
        resetSearch();
        page = search;
        query = shared.substring(0, Math.min(400, shared.length()));
        Track t = Track.fromShare(query);
        results = t == null ? new ArrayList<>() : Collections.singletonList(t);
      }
    }
  }

  @Override
  public void onBackPressed() {
    back();
  }

  private void back() {
    if (page == now || page == settings || page == queue) go(last);
    else if (page != browse) go(browse);
    else moveTaskToBack(true);
  }

  private void go(int nextPage) {
    getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
    if (page != now && page != settings && page != queue) last = page;
    boolean animate = page == now || nextPage == now;
    navigation++;
    page = nextPage;
    draw();
    if (animate && android.animation.ValueAnimator.areAnimatorsEnabled()) {
      scroll.setAlpha(.68f);
      scroll.setTranslationY(dp(page == now ? 24 : -12));
      scroll.animate().translationY(0).alpha(1).setDuration(220).start();
    }
  }

  private int dp(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  private String s(int key) {
    return getString(key);
  }

  private void toast(int key) {
    Toast.makeText(this, key, Toast.LENGTH_SHORT).show();
  }

  private LinearLayout column() {
    LinearLayout v = new LinearLayout(this);
    v.setOrientation(LinearLayout.VERTICAL);
    return v;
  }

  private LinearLayout row() {
    LinearLayout v = new LinearLayout(this);
    v.setGravity(Gravity.CENTER_VERTICAL);
    return v;
  }

  private LayoutParams flex() {
    return new LayoutParams(0, WRAP_CONTENT, 1);
  }

  private void space(LinearLayout parent, int h) {
    parent.addView(new Space(this), 1, dp(h));
  }

  private void pad(View v, int x, int y) {
    v.setPadding(dp(x), dp(y), dp(x), dp(y));
  }

  private void round(View v, int color, int r) {
    GradientDrawable shape = new GradientDrawable();
    shape.setColor(color);
    shape.setCornerRadius(dp(r));
    v.setBackground(shape);
    v.setClipToOutline(true);
  }

  private TextView text(String str, int size, int color) {
    TextView v = new TextView(this);
    v.setText(str);
    v.setTextSize(size);
    v.setTextColor(color);
    if (size >= 15) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    v.setGravity(Gravity.CENTER_VERTICAL);
    v.setEllipsize(TextUtils.TruncateAt.END);
    return v;
  }

  private TextView button(String str, boolean selected, Runnable click) {
    TextView v = text(str, 14, selected ? BG : INK);
    v.setGravity(Gravity.CENTER);
    v.setMinHeight(dp(46));
    round(v, selected ? ROSE : PANEL, 26);
    pad(v, 14, 6);
    v.setOnClickListener(x -> click.run());
    return v;
  }

  private TextView icon(String code, int label, Runnable click) {
    TextView v = text(code, 24, INK);
    v.setTypeface(icons);
    v.setGravity(Gravity.CENTER);
    v.setMinWidth(dp(48));
    v.setMinHeight(dp(48));
    v.setContentDescription(s(label));
    v.setOnClickListener(x -> click.run());
    v.setFocusable(true);
    return v;
  }

  private LinearLayout meta(String title, String subtitle) {
    LinearLayout box = column();
    pad(box, 10, 0);
    TextView top = text(title, 16, INK);
    top.setMaxLines(1);
    box.addView(top);
    TextView sub = text(subtitle, 13, MUTED);
    sub.setMaxLines(1);
    box.addView(sub);
    return box;
  }

  private ImageView tile(int n, int size) {
    ImageView image = new Artwork.Frame(this);
    if (sheet != null) {
      int w = sheet.getWidth() / 3;
      if (!tiles.containsKey(n))
        tiles.put(n, Bitmap.createBitmap(sheet, w * (n % 3), w * (n / 3), w, w));
      image.setImageBitmap(tiles.get(n));
    }
    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
    round(image, PANEL, size > 100 ? 18 : 10);
    image.setLayoutParams(new LayoutParams(dp(size), dp(size)));
    return image;
  }

  private ImageView cover(Track t, int size) {
    ImageView view = Artwork.view(this, t);
    view.setLayoutParams(new LayoutParams(dp(size), dp(size)));
    if (view.getDrawable() == null) view.setImageResource(R.drawable.blu);
    view.setScaleType(ImageView.ScaleType.CENTER_CROP);
    round(view, PANEL, size > 100 ? 20 : 11);
    return view;
  }

  private LinearLayout strip() {
    HorizontalScrollView shelf = new HorizontalScrollView(this);
    shelf.setHorizontalScrollBarEnabled(false);
    shelf.setOverScrollMode(View.OVER_SCROLL_NEVER);
    LinearLayout cards = row();
    cards.setGravity(Gravity.TOP);
    shelf.addView(cards);
    body.addView(shelf);
    return cards;
  }

  private static final String[] NAMES = {
    "Diamond Platnumz", "Tems", "Alikiba", "Ayra Starr", "Nandy", "Burna Boy"
  };
  private static final String[] PHOTOS = {"diamond", "tems", "alikiba", "ayra", "nandy", "burna"};

  private ImageView portrait(int i, int size) {
    ImageView portrait = new Artwork.Frame(this);
    int key = 100 + i;
    if (!tiles.containsKey(key)) {
      try (InputStream in = getAssets().open("artists/" + PHOTOS[i] + ".jpg")) {
        tiles.put(key, BitmapFactory.decodeStream(in));
      } catch (IOException ignored) {
      }
    }
    Bitmap photo = tiles.get(key);
    portrait.setImageBitmap(photo);
    if (photo != null) {
      float zoom = (float) dp(size) / Math.min(photo.getWidth(), photo.getHeight());
      Matrix focus = new Matrix();
      focus.setScale(zoom, zoom);
      focus.postTranslate(
          (dp(size) - photo.getWidth() * zoom) * 0.5f,
          (dp(size) - photo.getHeight() * zoom) * 0.28f);
      portrait.setScaleType(ImageView.ScaleType.MATRIX);
      portrait.setImageMatrix(focus);
    }
    round(portrait, PANEL, size / 2 + 1);
    return portrait;
  }

  private void portraits() {
    heading(artists);
    LinearLayout cards = strip();
    int size =
        Math.min(100, Math.max(78, (getResources().getConfiguration().screenWidthDp - 80) / 4));
    for (int i = 0; i < NAMES.length; i++) {
      String artist = NAMES[i];
      LinearLayout card = column();
      card.setGravity(Gravity.CENTER_HORIZONTAL);
      card.setPadding(0, 0, dp(12), 0);
      ImageView portrait = portrait(i, size);
      card.addView(portrait, dp(size), dp(size));
      space(card, 8);
      TextView label = text(artist, 13, INK);
      label.setMaxLines(2);
      label.setGravity(Gravity.CENTER);
      card.addView(label, dp(size + 5), WRAP_CONTENT);
      card.setFocusable(true);
      card.setContentDescription(artist);
      card.setOnClickListener(v -> openProfile(artist));
      cards.addView(card);
    }
  }

  private void recentlyPlayed() {
    if (!db.prefs.getBoolean("history", true)) return;
    List<Track> played = db.collection("played");
    if (played.isEmpty()) return;
    shelf(recent, played);
  }

  private void shelf(int label, List<Track> played) {
    heading(label);
    LinearLayout cards = strip();
    List<Track> items = new ArrayList<>(played.subList(0, Math.min(played.size(), 8)));
    int size =
        Math.max(
            128, Math.min(184, (getResources().getConfiguration().screenWidthDp - 58) * 44 / 100));
    for (int i = 0; i < items.size(); i++) {
      int n = i;
      Track t = items.get(i);
      LinearLayout card = column();
      card.setPadding(0, 0, dp(16), 0);
      card.addView(cover(t, size));
      space(card, 9);
      TextView title = text(t.title, 16, INK);
      title.setMaxLines(1);
      card.addView(title, dp(size), WRAP_CONTENT);
      space(card, 2);
      TextView artist = text(t.artist, 13, MUTED);
      artist.setMaxLines(1);
      card.addView(artist, dp(size), WRAP_CONTENT);
      card.setFocusable(true);
      card.setOnClickListener(v -> start(items, n));
      cards.addView(card);
    }
  }

  private void credits() {
    try (Scanner scanner = new Scanner(getAssets().open("artists/credits.txt"), "UTF-8")) {
      String info = scanner.useDelimiter("\\A").next();
      TextView copy = text(info, 14, INK);
      pad(copy, 20, 12);
      copy.setTextIsSelectable(true);
      ScrollView pane = new ScrollView(this);
      pane.addView(copy);
      new AlertDialog.Builder(this)
          .setTitle(photos)
          .setView(pane)
          .setPositiveButton(android.R.string.ok, null)
          .show();
    } catch (IOException ignored) {
    }
  }

  private void heading(int title) {
    space(body, 22);
    body.addView(text(s(title), 20, INK));
    space(body, 10);
  }

  private void note(String str) {
    TextView v = text(str, 15, MUTED);
    v.setLineSpacing(dp(3), 1);
    pad(v, 0, 15);
    body.addView(v);
  }

  private void refresh() {
    int y = scroll == null ? 0 : scroll.getScrollY();
    draw();
    ScrollView target = scroll;
    target.post(() -> target.scrollTo(0, y));
  }

  private void playerChanged() {
    if (page == now && player.track == null) {
      go(last);
      return;
    }
    if (page == now && seeking && player.error == null && player.duration > 0) return;
    if (page == now || page == queue) refresh();
    else {
      mini();
      if (page == browse && player.track != lastMixTrack) fillMix();
    }
  }

  private void draw() {
    root.removeAllViews();
    chartArea = null;
    mixArea = null;
    mixScroll = null;
    counters.clear();
    scrub = null;
    seeking = false;
    boolean full = page == now && player != null && player.track != null;
    if (page == now && player != null && player.track == null) page = last;
    if (full) {
      int shade = db.prefs.getBoolean("tint", true) ? player.shade() : Ambient.DEFAULT;
      if (wash != shade) {
        if (wash != 0 && android.animation.ValueAnimator.areAnimatorsEnabled()) {
          android.graphics.drawable.TransitionDrawable fade =
              new android.graphics.drawable.TransitionDrawable(
                  new android.graphics.drawable.Drawable[] {
                    Ambient.background(wash), Ambient.background(shade)
                  });
          root.setBackground(fade);
          fade.startTransition(350);
        } else root.setBackground(Ambient.background(shade));
        wash = shade;
      }
    } else {
      root.setBackgroundColor(BG);
      wash = 0;
    }
    scroll = new ScrollView(this);
    scroll.setVerticalScrollBarEnabled(false);
    body = column();
    int width = getResources().getConfiguration().screenWidthDp;
    pad(body, Math.max(20, (width - 760) / 2), 14);
    scroll.addView(body);
    root.addView(scroll, new LayoutParams(MATCH_PARENT, 0, 1));
    LinearLayout top = row();
    body.addView(top);
    if (full || page == settings || page == queue) top.addView(icon(ARROW, back, this::back));
    if (page == browse) {
      ImageView mark = new ImageView(this);
      mark.setImageResource(R.drawable.blu);
      top.addView(mark, dp(38), dp(38));
      top.addView(new Space(this), dp(6), 1);
    }
    TextView title = text(s(page), full ? 18 : 30, INK);
    if (full) title.setGravity(Gravity.CENTER);
    else {
      title.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
      title.setLetterSpacing(-0.035f);
    }
    top.addView(title, flex());
    if (full) top.addView(icon(MORE, more, () -> actions(player.track)));
    else if (page != settings && page != queue)
      top.addView(icon(SETTINGS, settings, () -> go(settings)));
    space(body, 14);
    if (full) {
      playerView();
      return;
    }
    if (page == browse) home();
    else if (page == search) searchView();
    else if (page == downloads) downloadView();
    else if (page == library) libraryView();
    else if (page == settings) settingsView();
    else if (page == queue && player != null) rows(player.queue(), false);
    space(body, 20);
    bar = column();
    root.addView(bar);
    mini();
    LinearLayout nav = row();
    pad(nav, 4, 5);
    int[] tabs = {browse, search, library, downloads};
    String[] codes = {HOME, SEARCH, LIST, DOWNLOAD};
    for (int i = 0; i < tabs.length; i++) {
      int tab = tabs[i], tint = tab == page ? ROSE : MUTED;
      LinearLayout group = column();
      group.setGravity(Gravity.CENTER);
      pad(group, 0, 5);
      TextView sym = text(codes[i], 23, tint);
      sym.setTypeface(icons);
      group.addView(sym, WRAP_CONTENT, WRAP_CONTENT);
      TextView label = text(s(tab), 12, tint);
      label.setMaxLines(1);
      group.addView(label, WRAP_CONTENT, WRAP_CONTENT);
      group.setContentDescription(s(tab));
      group.setSelected(tab == page);
      group.setOnClickListener(v -> go(tab));
      nav.addView(group, flex());
    }
    root.addView(nav);
  }

  private LinearLayout chartArea, mixArea;
  private List<Chart> globalChart, localChart;
  private boolean localTab;
  private int rotation;
  private final Set<String> fetching = new HashSet<>(), failedCharts = new HashSet<>();

  private void discover() {
    mixArea = column();
    body.addView(mixArea);
    if (globalChart == null) {
      globalChart = Chart.cached(db.prefs, Chart.WORLD_KEY);
      localChart = Chart.cached(db.prefs, Chart.LOCAL_KEY);
    }
    boolean online = Catalog.online(this);
    if (online && !privateSearch) {
      chartArea = column();
      body.addView(chartArea);
      loadChart(Chart.WORLD_KEY);
      loadChart(Chart.LOCAL_KEY);
      fillChart();
    }
    fillMix();
  }

  private void loadChart(String key) {
    if (Chart.fresh(db.prefs, key) || failedCharts.contains(key) || !fetching.add(key)) return;
    io.execute(
        () -> {
          List<Chart> found;
          try {
            found = Chart.fetch(db.prefs, key);
          } catch (Exception failure) {
            found = null;
          }
          List<Chart> data = found;
          main.post(
              () -> {
                if (isDestroyed()) return;
                fetching.remove(key);
                if (data == null) failedCharts.add(key);
                else if (key.equals(Chart.WORLD_KEY)) globalChart = data;
                else localChart = data;
                if (page == browse && chartArea != null && !privateSearch) {
                  fillChart();
                  fillMix();
                }
              });
        });
  }

  private LinearLayout sectionHeader(LinearLayout parent, int label, int count, Runnable open) {
    space(parent, 14);
    LinearLayout line = row();
    parent.addView(line);
    TextView heading = text(s(label), 21, INK);
    heading.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
    heading.setLetterSpacing(-0.02f);
    line.addView(heading, flex());
    if (open != null) {
      TextView all = text(s(view_all) + " (" + count + ")", 14, ROSE);
      all.setMinHeight(dp(46));
      pad(all, 8, 0);
      all.setOnClickListener(v -> open.run());
      line.addView(all);
    }
    return line;
  }

  private void fillMix() {
    if (mixArea == null) return;
    int previousX = mixScroll == null ? 0 : mixScroll.getScrollX();
    mixArea.removeAllViews();
    if (!db.prefs.getBoolean("personalized", true)) return;
    boolean connected = Catalog.online(this);
    Track active = player == null ? null : player.track;
    lastMixTrack = active;
    List<Track> personal =
        Discovery.picks(
            db.collection("favorite"),
            db.collection("later"),
            db.prefs.getBoolean("history", true)
                ? db.collection("played")
                : Collections.emptyList(),
            db.saved(),
            active == null ? "" : active.id,
            !connected);
    boolean includeCharts = connected && !privateSearch;
    List<Discovery.Pick> picks =
        Discovery.mix(personal, globalChart, localChart, profiles, active, includeCharts, rotation);
    if (picks.isEmpty()) return;
    List<Track> playable = new ArrayList<>();
    for (Discovery.Pick item : picks) if (item.track != null) playable.add(item.track);
    LinearLayout line =
        sectionHeader(
            mixArea, for_you, picks.size(), () -> showPicks(for_you, picks, playable, false));
    if (includeCharts) {
      TextView refresh =
          icon(
              "\uF064",
              new_mix,
              () -> {
                rotation++;
                mixScroll = null;
                fillMix();
              });
      refresh.setTextColor(ROSE);
      refresh.setTextSize(19);
      line.addView(refresh, 1, new LayoutParams(dp(44), dp(46)));
      mixArea.addView(text(s(personal.isEmpty() ? editor_picks : fresh_mix), 13, MUTED));
    }
    space(mixArea, 12);
    HorizontalScrollView shelf = mixScroll = new HorizontalScrollView(this);
    shelf.setHorizontalScrollBarEnabled(false);
    LinearLayout cards = row();
    cards.setGravity(Gravity.TOP);
    shelf.addView(cards);
    mixArea.addView(shelf);
    if (previousX > 0) shelf.post(() -> shelf.scrollTo(previousX, 0));
    int side =
        Math.max(
            123, Math.min(178, (getResources().getConfiguration().screenWidthDp - 48) * 44 / 100));
    for (Discovery.Pick pick : picks) {
      LinearLayout card = column();
      card.setPadding(0, 0, dp(14), 0);
      FrameLayout art = new FrameLayout(this);
      art.addView(pickImage(pick, side), dp(side), dp(side));
      TextView symbol = text(PLAY, 17, INK);
      symbol.setGravity(Gravity.CENTER);
      symbol.setTypeface(icons);
      round(symbol, 0xd21c1c1d, 20);
      FrameLayout.LayoutParams params =
          new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.END | Gravity.BOTTOM);
      params.setMargins(0, 0, dp(9), dp(9));
      art.addView(symbol, params);
      card.addView(art, dp(side), dp(side));
      space(card, 8);
      TextView title = text(pick.entry.name, 16, INK);
      title.setMaxLines(1);
      card.addView(title, dp(side), WRAP_CONTENT);
      TextView by = text(pick.entry.artist, 13, MUTED);
      by.setMaxLines(1);
      card.addView(by, dp(side), WRAP_CONTENT);
      card.setFocusable(true);
      card.setContentDescription(s(play) + " · " + pick.entry.name + " · " + pick.entry.artist);
      card.setOnClickListener(v -> choosePick(pick, playable));
      cards.addView(card);
    }
  }

  private HorizontalScrollView mixScroll;
  private Track lastMixTrack;

  private ImageView pickImage(Discovery.Pick item, int side) {
    if (item.track != null) return cover(item.track, side);
    ImageView art = Artwork.chart(this, item.entry);
    round(art, PANEL, side > 90 ? 16 : 10);
    return art;
  }

  private void choosePick(Discovery.Pick pick, List<Track> playable) {
    if (pick.track != null) start(playable, playable.indexOf(pick.track));
    else find(pick.entry.artist + " " + pick.entry.name, pick.entry);
  }

  private void pickLine(
      LinearLayout parent, Discovery.Pick pick, int rank, List<Track> playable, Dialog dialog) {
    LinearLayout entry = row();
    pad(entry, 0, 6);
    if (rank > 0) {
      TextView number = text(Integer.toString(rank), 14, rank < 4 ? ROSE : MUTED);
      entry.addView(number, dp(32), WRAP_CONTENT);
    }
    entry.addView(pickImage(pick, 51), dp(51), dp(51));
    entry.addView(meta(pick.entry.name, pick.entry.artist), flex());
    TextView action = text(PLAY, 20, MUTED);
    action.setTypeface(icons);
    action.setGravity(Gravity.CENTER);
    entry.addView(action, dp(36), dp(44));
    entry.setContentDescription(s(play) + " · " + pick.entry.name + " · " + pick.entry.artist);
    entry.setFocusable(true);
    entry.setOnClickListener(
        v -> {
          if (dialog != null) dialog.dismiss();
          choosePick(pick, playable);
        });
    parent.addView(entry);
  }

  private void showPicks(
      int label, List<Discovery.Pick> items, List<Track> playable, boolean ranked) {
    LinearLayout content = column();
    Dialog dialog = panel(content, s(label), Ambient.DEFAULT);
    if (ranked) content.addView(text(s(chart_credit), 13, MUTED));
    if (playable.size() > 1)
      content.addView(
          button(
              s(play_all) + " · " + playable.size(),
              true,
              () -> {
                dialog.dismiss();
                start(playable, 0);
              }));
    space(content, 10);
    for (int i = 0; i < items.size(); i++)
      pickLine(content, items.get(i), ranked ? i + 1 : 0, playable, dialog);
    dialog.show();
  }

  private void fillChart() {
    chartArea.removeAllViews();
    String key = localTab ? Chart.LOCAL_KEY : Chart.WORLD_KEY;
    List<Chart> entries = localTab ? localChart : globalChart;
    int title = localTab ? charts : global_hits;
    List<Discovery.Pick> items = new ArrayList<>();
    for (Chart entry : entries) items.add(new Discovery.Pick(entry));
    sectionHeader(
        chartArea,
        title,
        items.size(),
        items.isEmpty() ? null : () -> showPicks(title, items, Collections.emptyList(), true));
    space(chartArea, 5);
    LinearLayout filters = row();
    filters.addView(
        button(
            s(chart_global),
            !localTab,
            () -> {
              localTab = false;
              fillChart();
            }));
    filters.addView(new Space(this), dp(8), 1);
    filters.addView(
        button(
            s(chart_local),
            localTab,
            () -> {
              localTab = true;
              fillChart();
            }));
    TextView credit =
        text(
            failedCharts.contains(key) && !items.isEmpty() ? s(from_cache) : "Apple Music",
            12,
            MUTED);
    credit.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
    filters.addView(credit, flex());
    chartArea.addView(filters);
    space(chartArea, 10);
    if (items.isEmpty()) {
      if (fetching.contains(key)) chartArea.addView(text(s(chart_loading), 14, MUTED));
      else {
        chartArea.addView(text(s(chart_empty), 14, MUTED));
        space(chartArea, 8);
        chartArea.addView(
            button(
                s(retry),
                false,
                () -> {
                  failedCharts.remove(key);
                  loadChart(key);
                  fillChart();
                }));
      }
    }
    for (int i = 0; i < Math.min(5, items.size()); i++)
      pickLine(chartArea, items.get(i), i + 1, Collections.emptyList(), null);
  }

  private void home() {
    LinearLayout field = row();
    round(field, PANEL, 18);
    TextView glass = text(SEARCH, 21, MUTED);
    glass.setTypeface(icons);
    glass.setGravity(Gravity.CENTER);
    field.addView(glass, dp(46), dp(50));
    TextView prompt = text(s(search_hint), 14, MUTED);
    prompt.setMaxLines(1);
    field.addView(prompt, flex());
    field.setContentDescription(s(search_hint));
    field.setFocusable(true);
    field.setOnClickListener(v -> go(search));
    body.addView(field);
    discover();
    recentlyPlayed();
    if (!Catalog.online(this)) {
      space(body, 14);
      LinearLayout offlineRow = row();
      round(offlineRow, 0xff392d33, 16);
      pad(offlineRow, 14, 10);
      TextView message = text(s(offline), 14, INK);
      offlineRow.addView(message, flex());
      TextView open = text(DOWNLOAD, 22, ROSE);
      open.setTypeface(icons);
      open.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
      offlineRow.addView(open, dp(40), dp(36));
      offlineRow.setContentDescription(s(offline) + " " + s(downloads));
      offlineRow.setFocusable(true);
      offlineRow.setOnClickListener(
          v -> {
            attempts = false;
            filterText = "";
            go(downloads);
          });
      body.addView(offlineRow);
    }
    heading(genres);
    String[] labels = {"Bongo Flava", "Afrobeats", "Amapiano", "R&B", "Hip-hop"};
    String[] cities = {"Dar es Salaam", "Lagos", "Johannesburg", "Soul", "Rap"};
    int[] pics = {1, 0, 2, 3, 5};
    LinearLayout albums = strip();
    int tileSize =
        Math.min(
            180, Math.max(122, (getResources().getConfiguration().screenWidthDp - 42) * 43 / 100));
    for (int i = 0; i < labels.length; i++) {
      String name = labels[i];
      LinearLayout card = column();
      card.setPadding(0, 0, dp(14), 0);
      card.addView(tile(pics[i], tileSize));
      space(card, 10);
      card.addView(text(name, 16, INK));
      card.addView(text(cities[i], 13, MUTED));
      card.setOnClickListener(v -> find(name + " hits"));
      albums.addView(card);
    }
    portraits();
    heading(picks);
    String[] names = {s(hits), s(pods), s(jazz), s(drive)};
    String[] terms = {"Bongo Flava · Singeli", "Kiswahili", "Live sessions", "Chill · Electronic"};
    int[] art = {6, 7, 4, 8};
    for (int i = 0; i < names.length; i++) {
      int n = i;
      LinearLayout line = row();
      pad(line, 0, 6);
      line.addView(tile(art[i], 54));
      line.addView(meta(names[i], terms[i]), flex());
      TextView icon = text(SEARCH, 20, MUTED);
      icon.setTypeface(icons);
      pad(icon, 10, 0);
      line.addView(icon);
      line.setOnClickListener(v -> find(names[n] + " " + terms[n]));
      body.addView(line);
    }
  }

  private EditText input(String value, int hint) {
    EditText box = new EditText(this);
    box.setSingleLine();
    box.setHint(hint);
    box.setText(value);
    box.setTextSize(15);
    box.setTextColor(INK);
    box.setHintTextColor(MUTED);
    round(box, PANEL, 20);
    pad(box, 16, 12);
    box.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
    return box;
  }

  private void find(String phrase) {
    find(phrase, null);
  }

  private int navigation;

  private void find(String phrase, Chart playMatch) {
    query = phrase.trim();
    if (query.isEmpty()) return;
    if (task != null) task.cancel(true);
    int id = ++searchId;
    Navidrome account = privateSearch ? Navidrome.session : null;
    if (privateSearch && account == null) {
      busy = false;
      problem = connect_first;
      results = new ArrayList<>();
      go(search);
      return;
    }
    Track shared = privateSearch ? null : Track.fromShare(query);
    results = shared == null ? new ArrayList<>() : Collections.singletonList(shared);
    problem = 0;
    busy = shared == null;
    go(search);
    if (!busy) return;
    int screen = navigation;
    String value = query;
    task =
        io.submit(
            () -> {
              List<Track> found = null;
              try {
                found = account == null ? Catalog.search(this, value) : account.search(value);
              } catch (Exception ignored) {
              }
              List<Track> rows = found;
              main.post(
                  () -> {
                    if (id != searchId || isDestroyed()) return;
                    busy = false;
                    if (rows != null) results = rows;
                    else problem = Catalog.online(this) ? search_failed : offline;
                    if (playMatch != null
                        && account == null
                        && screen == navigation
                        && page == search
                        && player != null
                        && hasWindowFocus()) {
                      Track matched = Discovery.match(playMatch, results);
                      if (matched != null) {
                        last = browse;
                        player.start(Collections.singletonList(matched), 0);
                        page = browse;
                        go(now);
                        return;
                      }
                    }
                    if (page == search) draw();
                  });
            });
  }

  private void resetSearch() {
    if (task != null) task.cancel(true);
    searchId++;
    results = new ArrayList<>();
    query = "";
    busy = false;
    problem = 0;
  }

  private void source(boolean personal) {
    privateSearch = personal;
    resetSearch();
    go(search);
  }

  private void searchView() {
    if (Navidrome.session != null || privateSearch) {
      LinearLayout sources = row();
      sources.addView(button(s(public_search), !privateSearch, () -> source(false)), flex());
      sources.addView(new Space(this), dp(8), 1);
      sources.addView(
          button(
              "Navidrome",
              privateSearch,
              () -> {
                if (Navidrome.session == null) connect(true);
                else source(true);
              }),
          flex());
      body.addView(sources);
      space(body, 10);
    }
    LinearLayout line = row();
    EditText box = input(query, privateSearch ? private_hint : search_hint);
    line.addView(box, flex());
    line.addView(icon(SEARCH, search, () -> find(box.getText().toString())));
    box.setOnEditorActionListener(
        (v, a, e) -> {
          find(v.getText().toString());
          return true;
        });
    body.addView(line);
    space(body, 12);
    if (query.isEmpty()) {
      box.requestFocus();
      box.post(() -> getSystemService(InputMethodManager.class).showSoftInput(box, 0));
      if (privateSearch) {
        note(s(private_hint));
        return;
      }
      for (String phrase :
          new String[] {"Bongo Flava", "Afrobeats", "Amapiano", "Kiswahili podcast"}) {
        body.addView(button(phrase, false, () -> find(phrase)));
        space(body, 8);
      }
    } else if (busy) body.addView(new ProgressBar(this));
    else if (problem != 0) {
      note(s(problem));
      body.addView(button(s(retry), false, () -> find(query)));
    } else if (results.isEmpty()) note(s(empty_search));
    else rows(results, false);
  }

  private void libraryView() {
    HorizontalScrollView strip = new HorizontalScrollView(this);
    LinearLayout tabs = row();
    strip.addView(tabs);
    body.addView(strip);
    for (int key : new int[] {favorites, later, history}) {
      tabs.addView(
          button(
              s(key),
              key == section,
              () -> {
                section = key;
                draw();
              }));
      tabs.addView(new Space(this), dp(6), 1);
    }
    space(body, 18);
    rows(
        db.collection(section == history ? "played" : section == later ? "later" : "favorite"),
        false);
    space(body, 16);
    body.addView(button(s(import_audio), false, this::pick));
  }

  private void downloadView() {
    LinearLayout tabs = row();
    body.addView(tabs);
    tabs.addView(
        button(
            s(device),
            !attempts,
            () -> {
              attempts = false;
              draw();
            }),
        flex());
    tabs.addView(new Space(this), dp(8), 1);
    tabs.addView(
        button(
            s(history),
            attempts,
            () -> {
              attempts = true;
              draw();
            }),
        flex());
    space(body, 12);
    List<Track> items = attempts ? db.attempts() : db.saved();
    if (!attempts)
      for (Track t : db.attempts()) {
        if (Downloads.job(t) != null) items.add(0, t);
      }
    if (!items.isEmpty() || !filterText.isEmpty()) {
      EditText box = input(filterText, filter);
      box.setOnEditorActionListener(
          (v, a, e) -> {
            filterText = v.getText().toString().trim();
            go(downloads);
            return true;
          });
      LinearLayout fields = row();
      fields.addView(box, flex());
      if (!filterText.isEmpty())
        fields.addView(
            icon(
                CLOSE,
                back,
                () -> {
                  filterText = "";
                  draw();
                }));
      body.addView(fields);
      space(body, 12);
      items.removeIf(
          t ->
              !(t.title + " " + t.artist)
                  .toLowerCase(Locale.ROOT)
                  .contains(filterText.toLowerCase(Locale.ROOT)));
    }
    if (items.isEmpty() && !attempts && filterText.isEmpty()) note(s(empty_download));
    else rows(items, attempts);
    space(body, 16);
    body.addView(button(s(import_audio), false, this::pick));
  }

  private void rows(List<Track> list, boolean log) {
    if (list.isEmpty()) {
      note(s(empty));
      return;
    }
    List<Track> playable = new ArrayList<>(list);
    if (page == downloads) playable.removeIf(t -> !db.audio(t).isFile());
    if (!log && playable.size() > 1 && page != browse && page != queue) {
      body.addView(button(s(play_all), true, () -> start(playable, 0)));
      space(body, 8);
    }
    for (int i = 0; i < list.size(); i++) {
      int n = i;
      Track t = list.get(n);
      LinearLayout line = row();
      pad(line, 0, 6);
      line.addView(cover(t, 50));
      Downloads.Job job = Downloads.job(t);
      String status = db.status(t), info = t.artist;
      if (log) {
        int label =
            status.equals("removed")
                ? removed
                : status.equals("saved")
                    ? saved
                    : status.equals("saving")
                        ? saving
                        : status.equals("cancelled")
                            ? cancelled
                            : status.equals("interrupted") ? interrupted : failed;
        info =
            s(label)
                + " · "
                + java.text.DateFormat.getDateInstance(java.text.DateFormat.SHORT)
                    .format(new Date(db.date(t)));
      }
      LinearLayout details = meta(t.title, info);
      line.addView(details, flex());
      if (job != null) {
        counters.put(job, (TextView) details.getChildAt(1));
        line.addView(icon(CLOSE, android.R.string.cancel, () -> job.cancelled = true));
      } else if (log && !db.audio(t).exists()) {
        line.addView(button(s(t.local() ? import_audio : retry), false, () -> saveTrack(t)));
      } else {
        line.setOnClickListener(
            v ->
                start(
                    log ? Collections.singletonList(t) : playable, log ? 0 : playable.indexOf(t)));
        line.addView(icon(MORE, more, () -> actions(t)));
      }
      body.addView(line);
    }
  }

  private void start(List<Track> list, int index) {
    if (player == null || index < 0 || index >= list.size()) return;
    player.start(list, index);
    go(now);
  }

  private void actions(Track t) {
    boolean kept = db.audio(t).exists();
    List<String> choices = new ArrayList<>();
    List<Runnable> actions = new ArrayList<>();
    if (!privateSearch && t.publicTrack() && Discovery.lookup(profiles, t.artist) != null) {
      choices.add(s(artist_page));
      actions.add(() -> openProfile(t.artist));
    }
    choices.add(s(kept ? remove : save));
    actions.add(
        () -> {
          if (!kept) saveTrack(t);
          else
            new AlertDialog.Builder(this)
                .setMessage(remove_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(
                    remove,
                    (d, k) -> {
                      if (player != null && player.track != null && player.track.id.equals(t.id))
                        player.stop();
                      if (!db.remove(t)) toast(failed);
                      refresh();
                    })
                .show();
        });
    choices.add(s(db.marked(t, "favorite") ? remove_fav : favorites));
    actions.add(
        () -> {
          db.toggle(t, "favorite");
          refresh();
        });
    choices.add(s(db.marked(t, "later") ? remove_later : later));
    actions.add(
        () -> {
          db.toggle(t, "later");
          refresh();
        });
    if (player != null && player.track != null) {
      choices.add(s(play_next));
      actions.add(
          () -> {
            if (player != null) {
              player.playNext(t);
              toast(added);
            }
          });
    }
    choices.add(s(enqueue));
    actions.add(
        () -> {
          if (player != null) {
            player.enqueue(t);
            toast(added);
          }
        });
    if (t.publicTrack()) {
      choices.add(s(share));
      actions.add(
          () ->
              startActivity(
                  Intent.createChooser(
                      new Intent(Intent.ACTION_SEND)
                          .setType("text/plain")
                          .putExtra(Intent.EXTRA_TEXT, t.title + " https://youtu.be/" + t.id),
                      s(share))));
    }
    new AlertDialog.Builder(this)
        .setTitle(t.title)
        .setItems(choices.toArray(new String[0]), (d, k) -> actions.get(k).run())
        .show();
  }

  private void askNotifications() {
    if (Build.VERSION.SDK_INT >= 33 && !db.prefs.getBoolean("asked", false)) {
      db.prefs.edit().putBoolean("asked", true).apply();
      requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 44);
    }
  }

  private void saveTrack(Track t) {
    if (t.local()) {
      pick();
      return;
    }
    askNotifications();
    Downloads.save(this, t, null);
    attempts = true;
    filterText = "";
    go(downloads);
  }

  private void pick() {
    startActivityForResult(
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(
                Intent.EXTRA_MIME_TYPES,
                new String[] {
                  "audio/*", "video/mp4", "video/webm", "video/quicktime", "application/ogg"
                })
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true),
        7);
  }

  @Override
  public void onActivityResult(int request, int result, Intent data) {
    super.onActivityResult(request, result, data);
    if (request == 9) {
      Track target = lyricsTarget;
      lyricsTarget = null;
      if (target == null || result != RESULT_OK || data == null) return;
      io.submit(
          () -> {
            try {
              PlayerExtras.importLyrics(this, target, data.getData());
              main.post(
                  () -> {
                    if (isDestroyed()) return;
                    if (player != null
                        && player.track != null
                        && player.track.id.equals(target.id)
                        && hasWindowFocus()) showExtra(false);
                    else toast(lyrics_saved);
                  });
            } catch (Exception e) {
              main.post(() -> toast(bad_lrc));
            }
          });
      return;
    }
    if (request != 7 || result != RESULT_OK || data == null) return;
    askNotifications();
    ClipData clip = data.getClipData();
    for (int i = 0; i < (clip == null ? 1 : clip.getItemCount()); i++) {
      Uri uri = clip == null ? data.getData() : clip.getItemAt(i).getUri();
      if (uri == null || !"content".equals(uri.getScheme())) continue;
      String name = s(local);
      try (Cursor c =
          getContentResolver()
              .query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
        if (c != null && c.moveToFirst() && !c.isNull(0)) name = c.getString(0);
      } catch (RuntimeException ignored) {
      }
      Downloads.save(this, Track.imported(name.replaceFirst("\\.[^.]+$", ""), s(local)), uri);
    }
    attempts = false;
    filterText = "";
    go(downloads);
  }

  private void showExtra(boolean watch) {
    if (player == null || player.track == null) return;
    extras =
        watch
            ? new VideoDialog(this, player, io)
            : new PlayerExtras(
                this,
                player,
                io,
                t -> {
                  lyricsTarget = t;
                  startActivityForResult(
                      new Intent(Intent.ACTION_OPEN_DOCUMENT)
                          .setType("*/*")
                          .addCategory(Intent.CATEGORY_OPENABLE),
                      9);
                });
    extras.setOnDismissListener(
        d -> {
          if (extras == d) extras = null;
        });
    extras.show();
  }

  private void connect(boolean personal) {
    LinearLayout form = column();
    pad(form, 20, 12);
    EditText url = input("", nd_url),
        name = input("", personal ? username : email),
        pass = input("", password);
    pass.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
    pass.setSaveEnabled(false);
    name.setInputType(
        InputType.TYPE_CLASS_TEXT
            | (personal
                ? InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                : InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS));
    url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
    if (personal) {
      form.addView(url);
      space(form, 10);
    }
    form.addView(name);
    space(form, 10);
    form.addView(pass);
    new AlertDialog.Builder(this)
        .setTitle(personal ? "Navidrome" : s(cloud))
        .setMessage(personal ? nd_hint : cloud_hint)
        .setView(form)
        .setNegativeButton(android.R.string.cancel, null)
        .setPositiveButton(
            personal ? connect_server : review,
            (d, i) -> {
              String user = name.getText().toString().trim(),
                  secret = pass.getText().toString(),
                  address = url.getText().toString().trim();
              pass.setText("");
              if (secret.isEmpty()
                  || user.isEmpty()
                  || (!personal && !android.util.Patterns.EMAIL_ADDRESS.matcher(user).matches())) {
                toast(invalid_login);
                return;
              }
              if (personal) connectServer(address, user, secret);
              else reviewSync(Cloud.account(user, secret));
            })
        .show();
  }

  private void connectServer(String address, String user, String secret) {
    if (connecting) return;
    connecting = true;
    refresh();
    io.submit(
        () -> {
          try {
            Navidrome connection = new Navidrome(address, user, secret);
            connection.ping();
            main.post(
                () -> {
                  if (isDestroyed()) return;
                  connecting = false;
                  Navidrome.session = connection;
                  if (page == settings || page == search) source(true);
                });
          } catch (Exception e) {
            main.post(
                () -> {
                  connecting = false;
                  if (!isDestroyed()) {
                    toast(nd_failed);
                    refresh();
                  }
                });
          }
        });
  }

  private void reviewSync(String account) {
    if (syncing) return;
    syncing = true;
    refresh();
    io.submit(
        () -> {
          try {
            Cloud plan = new Cloud(db, account, Cloud::request);
            main.post(
                () -> {
                  syncing = false;
                  if (isDestroyed() || page != settings) return;
                  refresh();
                  if (plan.imports + plan.exports == 0) {
                    toast(up_to_date);
                    return;
                  }
                  new AlertDialog.Builder(this)
                      .setTitle(cloud)
                      .setMessage(getString(merge_summary, plan.imports, plan.exports))
                      .setNegativeButton(android.R.string.cancel, null)
                      .setPositiveButton(
                          merge,
                          (d, i) -> {
                            syncing = true;
                            refresh();
                            io.submit(
                                () -> {
                                  try {
                                    plan.merge();
                                    main.post(() -> syncResult(merged));
                                  } catch (Exception e) {
                                    main.post(() -> syncResult(sync_failed));
                                  }
                                });
                          })
                      .show();
                });
          } catch (Exception e) {
            main.post(() -> syncResult(sync_failed));
          }
        });
  }

  private void syncResult(int result) {
    syncing = false;
    if (!isDestroyed()) {
      toast(result);
      if (page == settings) refresh();
    }
  }

  private void settingsView() {
    body.addView(text(s(connections), 20, INK));
    space(body, 12);
    body.addView(
        button(
            s(syncing ? preparing : cloud),
            false,
            () -> {
              if (!syncing) connect(false);
            }));
    space(body, 8);
    if (Navidrome.session == null)
      body.addView(
          button(
              connecting ? s(preparing) : "Navidrome",
              false,
              () -> {
                if (!connecting) connect(true);
              }));
    else {
      body.addView(button(s(nd_search), true, () -> source(true)));
      space(body, 8);
      body.addView(
          button(
              s(disconnect),
              false,
              () -> {
                Navidrome.session = null;
                if (privateSearch) {
                  privateSearch = false;
                  resetSearch();
                }
                if (player != null
                    && player.track != null
                    && player.track.privateTrack()
                    && !db.audio(player.track).exists()) player.stop();
                refresh();
              }));
    }
    heading(playback);
    body.addView(button(s(sound), false, this::soundPanel));
    preference(personalize, "personalized");
    preference(art_tint, "tint");
    Switch historySwitch = new Switch(this);
    historySwitch.setText(remember);
    historySwitch.setTextColor(INK);
    historySwitch.setMinHeight(dp(56));
    historySwitch.setChecked(db.prefs.getBoolean("history", true));
    historySwitch.setOnCheckedChangeListener(
        (v, on) -> db.prefs.edit().putBoolean("history", on).apply());
    body.addView(historySwitch);
    body.addView(
        button(
            s(clear),
            false,
            () ->
                new AlertDialog.Builder(this)
                    .setMessage(clear_note)
                    .setPositiveButton(clear, (d, k) -> db.clearHistory())
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()));
    heading(storage);
    long bytes = 0;
    for (Track t : db.saved()) bytes += db.audio(t).length();
    body.addView(
        button(
            s(downloads) + "   ·   " + Formatter.formatFileSize(this, bytes),
            false,
            () -> go(downloads)));
    heading(server);
    note(s(server_help));
    EditText box = input(db.prefs.getString("server", ""), server);
    body.addView(box);
    space(body, 10);
    body.addView(
        button(
            s(android.R.string.ok),
            true,
            () -> {
              try {
                String origin = Catalog.origin(box.getText().toString().trim());
                db.prefs.edit().putString("server", origin).apply();
                back();
              } catch (IOException e) {
                box.setError(s(invalid));
              }
            }));
    space(body, 18);
    body.addView(button(s(photos), false, this::credits));
  }

  private void swipeTrack(int direction) {
    if (player != null && player.queue().size() > 1) player.skip(direction);
  }

  private void preference(int label, String key) {
    Switch opt = new Switch(this);
    opt.setText(label);
    opt.setTextColor(INK);
    opt.setMinHeight(dp(54));
    opt.setChecked(db.prefs.getBoolean(key, true));
    opt.setOnCheckedChangeListener((v, on) -> db.prefs.edit().putBoolean(key, on).apply());
    body.addView(opt);
  }

  private Dialog panel(LinearLayout content, String label, int color) {
    if (overlay != null) overlay.dismiss();
    Dialog window = new Dialog(this, android.R.style.Theme_Material_NoActionBar);
    overlay = window;
    window.setTitle(label);
    ScrollView wrapper = new ScrollView(this);
    wrapper.setFitsSystemWindows(true);
    wrapper.setBackground(Ambient.background(color));
    int width = getResources().getConfiguration().screenWidthDp;
    pad(content, Math.max(18, (width - 560) / 2), 20);
    LinearLayout top = row();
    top.addView(icon(ARROW, back, window::dismiss));
    TextView header = text(label, 21, INK);
    pad(header, 6, 0);
    top.addView(header, flex());
    content.addView(top);
    space(content, 18);
    wrapper.addView(content);
    window.setContentView(wrapper);
    window.setOnDismissListener(
        d -> {
          if (overlay == window) overlay = null;
        });
    return window;
  }

  private void sectionTitle(LinearLayout parent, int label) {
    space(parent, 22);
    parent.addView(text(s(label), 19, INK));
    space(parent, 10);
  }

  private void openProfile(String name) {
    Discovery.Artist artist = Discovery.lookup(profiles, name);
    if (privateSearch || artist == null) {
      find(name);
      return;
    }
    int index = Arrays.asList(PHOTOS).indexOf(artist.key);
    if (index < 0) {
      find(artist.name);
      return;
    }
    boolean online = Catalog.online(this);
    LinearLayout content = column();
    Dialog window = panel(content, s(artists), Ambient.color(tiles.get(100 + index)));
    LinearLayout identity = row();
    identity.addView(portrait(index, 92), dp(92), dp(92));
    LinearLayout bio = column();
    pad(bio, 14, 0);
    bio.addView(text(artist.name, 24, INK));
    space(bio, 7);
    if (online)
      bio.addView(
          button(
              s(artist_find),
              true,
              () -> {
                window.dismiss();
                find(artist.name);
              }));
    else bio.addView(text(s(offline_picks), 14, MUTED));
    identity.addView(bio, flex());
    content.addView(identity);
    List<Track> mine = Discovery.collection(db);
    mine.removeIf(
        t ->
            Discovery.lookup(profiles, t.artist) != artist
                || ((!online || !t.publicTrack()) && !db.audio(t).isFile()));
    if (!mine.isEmpty()) {
      sectionTitle(content, from_library);
      for (int i = 0; i < Math.min(mine.size(), 5); i++) {
        int n = i;
        Track t = mine.get(i);
        LinearLayout local = row();
        pad(local, 0, 6);
        local.addView(cover(t, 46));
        local.addView(meta(t.title, t.artist), flex());
        local.addView(
            icon(
                PLAY,
                play,
                () -> {
                  window.dismiss();
                  start(mine, n);
                }));
        local.setOnClickListener(
            v -> {
              window.dismiss();
              start(mine, n);
            });
        content.addView(local);
      }
    }
    sectionTitle(content, artist_albums);
    LinearLayout albums = row();
    albums.setGravity(Gravity.TOP);
    content.addView(albums);
    int size =
        Math.min(
            148,
            (Math.min(600, getResources().getConfiguration().screenWidthDp) - 60)
                / artist.albums.size());
    for (Discovery.Release r : artist.albums) {
      LinearLayout card = column();
      ImageView art = portrait(index, size);
      round(art, PANEL, 14);
      card.addView(art, dp(size), dp(size));
      space(card, 8);
      TextView title = text(r.title, 15, INK);
      title.setMaxLines(2);
      card.addView(title);
      card.addView(text(r.year, 13, MUTED));
      if (online) {
        Artwork.releaseArt(r.art, art);
        card.setOnClickListener(
            v -> {
              window.dismiss();
              find(artist.name + " " + r.title);
            });
      }
      albums.addView(card, flex());
    }
    sectionTitle(content, artist_tracks);
    if (online) {
      content.addView(text(s(catalog_note), 13, MUTED));
      space(content, 6);
    }
    for (Discovery.Release r : artist.tracks) {
      LinearLayout entry = row();
      pad(entry, 0, 6);
      ImageView art = portrait(index, 50);
      round(art, PANEL, 10);
      entry.addView(art, dp(50), dp(50));
      entry.addView(meta(r.title, r.year), flex());
      if (online) {
        Artwork.releaseArt(r.art, art);
        Runnable open =
            () -> {
              window.dismiss();
              find(artist.name + " " + r.title);
            };
        entry.addView(icon(SEARCH, search, open));
        entry.setOnClickListener(v -> open.run());
      }
      content.addView(entry);
    }
    window.show();
  }

  private LinearLayout chips(LinearLayout content) {
    HorizontalScrollView strip = new HorizontalScrollView(this);
    strip.setHorizontalScrollBarEnabled(false);
    LinearLayout buttons = row();
    strip.addView(buttons);
    content.addView(strip);
    return buttons;
  }

  private void soundPanel() {
    if (player == null) {
      toast(failed);
      return;
    }
    Playback source = player;
    SoundProfile p = source.profile;
    LinearLayout content = column();
    Dialog dialog = panel(content, s(sound), 0xff533441);
    Switch enabled = new Switch(this);
    enabled.setText(equalizer);
    enabled.setTextColor(INK);
    enabled.setTextSize(20);
    enabled.setMinHeight(dp(48));
    enabled.setChecked(p.enabled);
    content.addView(enabled);
    TextView status = text("", 14, MUTED);
    content.addView(status);
    space(content, 18);
    LinearLayout presets = chips(content);
    int[] names = {flat, bass, vocal, bright};
    TextView[] tabs = new TextView[names.length];
    SeekBar[] bars = new SeekBar[p.gains.length];
    TextView[] levels = new TextView[bars.length];
    Runnable sync =
        () -> {
          status.setText(
              !p.enabled ? eq_off : p.unavailable ? eq_missing : p.applied() ? eq_ready : eq_wait);
          for (int i = 0; i < tabs.length; i++) {
            boolean selected = Arrays.equals(SoundProfile.PRESETS[i], p.gains);
            round(tabs[i], selected ? ROSE : PANEL, 26);
            tabs[i].setTextColor(selected ? BG : INK);
          }
          for (int i = 0; i < bars.length; i++) {
            int db = p.gains[i];
            levels[i].setText((db > 0 ? "+" : "") + db + " dB");
            if (bars[i].getProgress() != db + 9) bars[i].setProgress(db + 9);
          }
        };
    for (int i = 0; i < names.length; i++) {
      int n = i;
      tabs[i] =
          button(
              s(names[i]),
              false,
              () -> {
                p.preset(n);
                enabled.setChecked(true);
                sync.run();
              });
      presets.addView(tabs[i]);
      presets.addView(new Space(this), dp(6), 1);
    }
    space(content, 12);
    for (int i = 0; i < bars.length; i++) {
      int n = i, hz = SoundProfile.HZ[i];
      String frequency = hz >= 1000 ? hz / 1000 + " kHz" : hz + " Hz";
      LinearLayout band = row();
      band.addView(text(frequency, 14, INK), dp(62), WRAP_CONTENT);
      SeekBar slider = bars[i] = new SeekBar(this);
      slider.setMax(18);
      slider.setProgressTintList(android.content.res.ColorStateList.valueOf(ROSE));
      slider.setThumbTintList(android.content.res.ColorStateList.valueOf(ROSE));
      slider.setContentDescription(frequency);
      slider.setOnSeekBarChangeListener(
          new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) {}

            public void onStopTrackingTouch(SeekBar bar) {}

            public void onProgressChanged(SeekBar bar, int value, boolean user) {
              if (user) {
                p.set(n, value - 9);
                enabled.setChecked(true);
                sync.run();
              }
            }
          });
      band.addView(slider, new LayoutParams(0, dp(52), 1));
      levels[i] = text("", 14, INK);
      levels[i].setGravity(Gravity.END);
      band.addView(levels[i], dp(58), WRAP_CONTENT);
      content.addView(band);
    }
    enabled.setOnCheckedChangeListener(
        (v, on) -> {
          p.toggle(on);
          sync.run();
        });
    sync.run();
    sectionTitle(content, sleep_timer);
    TextView remaining = text("", 15, ROSE);
    content.addView(remaining);
    space(content, 12);
    LinearLayout timers = chips(content);
    Runnable update =
        () -> {
          long mins = source.remainingMinutes();
          remaining.setText(
              source.track == null
                  ? s(start_timer)
                  : mins == 0 ? s(no_timer) : getString(pause_in, mins));
          for (int i = 0; i < timers.getChildCount(); i++) {
            View child = timers.getChildAt(i);
            child.setEnabled(source.track != null);
            child.setAlpha(source.track != null ? 1 : .5f);
          }
        };
    for (int mins : new int[] {15, 30, 60, 0}) {
      timers.addView(
          button(
              mins == 0 ? s(off) : getString(minutes, mins),
              false,
              () -> {
                if (source.track != null && player == source) source.timer(mins);
                update.run();
              }));
      timers.addView(new Space(this), dp(6), 1);
    }
    update.run();
    dialog.setOnDismissListener(
        d -> {
          if (overlay == dialog) overlay = null;
          if (!isDestroyed() && page == now && player != null) refresh();
        });
    dialog.show();
    main.postDelayed(
        new Runnable() {
          public void run() {
            if (!dialog.isShowing()) return;
            update.run();
            sync.run();
            main.postDelayed(this, 2000);
          }
        },
        2000);
  }

  private void toggle() {
    if (player.active()) player.pause();
    else player.play();
  }

  private void mini() {
    if (bar == null) return;
    bar.removeAllViews();
    if (player == null || player.track == null) return;
    Track t = player.track;
    LinearLayout box = row();
    round(box, PANEL, 14);
    pad(box, 10, 7);
    box.addView(cover(t, 42));
    box.addView(meta(t.title, player.status().isEmpty() ? t.artist : player.status()), flex());
    box.addView(icon(player.active() ? PAUSE : PLAY, player.active() ? pause : play, this::toggle));
    box.addView(icon(NEXT, next, () -> player.skip(1)));
    box.setOnClickListener(v -> go(now));
    box.setOnTouchListener(new PlayerGestures(this::swipeTrack, () -> go(now), true));
    pad(bar, 10, 4);
    bar.addView(box);
  }

  private void playerView() {
    Track t = player.track;
    int width = getResources().getConfiguration().screenWidthDp;
    int height = getResources().getConfiguration().screenHeightDp;
    int size = Math.max(136, Math.min(380, Math.min(width - 82, height - 430)));
    ImageView cover = cover(t, size);
    cover.setContentDescription(t.title + ". " + s(player_hint));
    cover.setOnClickListener(v -> actions(t));
    cover.setOnTouchListener(new PlayerGestures(this::swipeTrack, this::back, false));
    LinearLayout center = row();
    center.setGravity(Gravity.CENTER);
    center.addView(cover);
    body.addView(center);
    space(body, 20);
    LinearLayout line = row();
    LinearLayout title = column();
    TextView heading = text(t.title, 21, INK);
    heading.setMaxLines(2);
    title.addView(heading);
    space(title, 5);
    TextView artist = text(t.artist, 15, MUTED);
    artist.setMaxLines(1);
    if (!privateSearch && t.publicTrack() && Discovery.lookup(profiles, t.artist) != null) {
      artist.setTextColor(ROSE);
      title.setOnClickListener(v -> openProfile(t.artist));
      title.setContentDescription(t.title + " · " + t.artist + " · " + s(artist_page));
    }
    title.addView(artist);
    line.addView(title, flex());
    boolean fav = db.marked(t, "favorite");
    TextView heart =
        icon(
            fav ? LIKE : HEART,
            fav ? remove_fav : favorites,
            () -> {
              db.toggle(t, "favorite");
              refresh();
            });
    heart.setTextColor(fav ? ROSE : INK);
    line.addView(heart);
    body.addView(line);
    if (player.error != null) {
      space(body, 14);
      LinearLayout failure = column();
      pad(failure, 13, 13);
      round(failure, 0xff382a30, 17);
      failure.addView(text(player.error, 15, INK));
      space(failure, 10);
      LinearLayout buttons = row();
      buttons.addView(
          button(
              s(retry),
              true,
              () -> {
                if (player != null && player.track == t && !player.active()) player.play();
              }),
          flex());
      buttons.addView(new Space(this), dp(8), 1);
      if (!Catalog.online(this) || db.audio(t).isFile() || t.local())
        buttons.addView(
            button(
                s(downloads),
                false,
                () -> {
                  attempts = false;
                  go(downloads);
                }),
            flex());
      else if (t.privateTrack() || !db.prefs.getString("server", "").isEmpty())
        buttons.addView(button(s(settings), false, () -> go(settings)), flex());
      else
        buttons.addView(
            button(
                s(open_source),
                false,
                () -> {
                  try {
                    startActivity(
                        new Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://www.youtube.com/watch?v=" + t.id)));
                  } catch (ActivityNotFoundException | SecurityException ex) {
                    toast(no_handler);
                  }
                }),
            flex());
      failure.addView(buttons);
      body.addView(failure);
    } else if (!player.status().isEmpty()) {
      LinearLayout loading = row();
      loading.addView(
          new ProgressBar(this, null, android.R.attr.progressBarStyleSmall), dp(24), dp(24));
      TextView label = text(player.status(), 14, INK);
      pad(label, 10, 8);
      loading.addView(label, flex());
      body.addView(loading);
    }
    space(body, 10);
    scrub = new SeekBar(this);
    scrub.setEnabled(player.duration > 0);
    scrub.setMax(Math.max(1, player.duration));
    scrub.setContentDescription(s(position));
    scrub.setProgress(player.position());
    scrub.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onStartTrackingTouch(SeekBar b) {
            seeking = true;
          }

          public void onStopTrackingTouch(SeekBar b) {
            seeking = false;
            player.seek(b.getProgress());
          }

          public void onProgressChanged(SeekBar b, int ms, boolean touch) {
            if (touch && elapsed != null) elapsed.setText(Track.clock(ms));
          }
        });
    if (player.error == null) body.addView(scrub, MATCH_PARENT, dp(42));
    LinearLayout timing = row();
    elapsed = text(Track.clock(player.position()), 13, MUTED);
    timing.addView(elapsed, flex());
    timing.addView(text(Track.clock(player.duration), 13, MUTED));
    if (player.error == null) body.addView(timing);
    space(body, 12);
    LinearLayout controls = row();
    controls.setGravity(Gravity.CENTER);
    TextView equal = icon("\uEC9D", equalizer, this::soundPanel);
    if (player.profile.enabled && !player.profile.unavailable) equal.setTextColor(ROSE);
    TextView shuffleIcon =
        icon(
            "\uF124",
            shuffle,
            () -> {
              if (player.queue().size() < 2) toast(need_queue);
              else player.toggleShuffle();
            });
    shuffleIcon.setSelected(player.shuffled);
    shuffleIcon.setTextColor(player.shuffled ? ROSE : MUTED);
    controls.addView(shuffleIcon, flex());
    controls.addView(icon(PREV, previous, () -> player.skip(-1)), flex());
    TextView action =
        icon(player.active() ? PAUSE : PLAY, player.active() ? pause : play, this::toggle);
    action.setTextSize(36);
    action.setTextColor(BG);
    round(action, INK, 40);
    controls.addView(action, dp(70), dp(70));
    controls.addView(icon(NEXT, next, () -> player.skip(1)), flex());
    TextView moon = icon("\uEF75", sleep_timer, this::soundPanel);
    if (player.remainingMinutes() > 0) moon.setTextColor(ROSE);
    int mode = player.repeatMode;
    TextView repeat =
        icon(
            mode == 2 ? "\uF076" : "\uF074",
            new int[] {repeat_off, repeat_all, repeat_one}[mode],
            () -> {
              player.cycleRepeat();
              toast(new int[] {repeat_off, repeat_all, repeat_one}[player.repeatMode]);
            });
    repeat.setTextColor(mode == 0 ? MUTED : ROSE);
    repeat.setSelected(mode != 0);
    controls.addView(repeat, flex());
    body.addView(controls);
    space(body, 20);
    LinearLayout actions = row();
    actions.addView(button(s(queue), false, () -> go(queue)), flex());
    actions.addView(new Space(this), dp(8), 1);
    boolean stored = db.audio(t).isFile();
    actions.addView(
        button(
            s(stored ? saved : Downloads.job(t) != null ? saving : save),
            false,
            () -> {
              if (stored) go(downloads);
              else saveTrack(t);
            }),
        flex());
    body.addView(actions);
    space(body, 10);
    LinearLayout tools = row();
    tools.addView(equal);
    tools.addView(button(s(lyrics), false, () -> showExtra(false)), flex());
    if (!t.privateTrack()) {
      tools.addView(new Space(this), dp(8), 1);
      tools.addView(button(s(video_title), false, () -> showExtra(true)), flex());
    }
    tools.addView(moon);
    body.addView(tools);
  }

  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (player != null && scrub != null && !seeking) {
            scrub.setProgress(player.position());
            elapsed.setText(Track.clock(player.position()));
          }
          for (Map.Entry<Downloads.Job, TextView> e : counters.entrySet())
            e.getValue().setText(e.getKey().label(MainActivity.this));
          main.postDelayed(this, 500);
        }
      };
}
