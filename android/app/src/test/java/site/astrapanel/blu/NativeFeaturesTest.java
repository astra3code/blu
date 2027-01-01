package site.astrapanel.blu;

import static org.junit.Assert.*;

import android.net.Uri;
import android.os.Looper;
import android.view.View;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MergingMediaSource;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "en-w360dp-h720dp")
public class NativeFeaturesTest {
  @Test
  public void artworkIsScopedToItsSource() throws Exception {
    Track t = new Track("12345678901", "Test", "Test");
    assertEquals("https://i.ytimg.com/vi/12345678901/hqdefault.jpg", Artwork.thumbnail(t));
    assertNull(Artwork.thumbnail(Track.imported("User", "Local")));
    assertNull(Artwork.thumbnail(new Track("nd-0123456789abcdef-NDI", "Private", "Me")));
    String url = "https://is1-ssl.mzstatic.com/image/thumb/music/100x100bb.jpg";
    JSONObject row =
        new JSONObject().put("name", "Title").put("artistName", "Artist").put("artworkUrl100", url);
    assertEquals(url, Chart.parse(new JSONArray().put(row)).get(0).image);
    row.put("artworkUrl100", url.replace(".com/", ".com.invalid/"));
    assertNull(Chart.parse(new JSONArray().put(row)).get(0).image);
    for (String id : new String[] {"diamond", "tems", "alikiba", "nandy", "ayra", "burna"}) {
      try (InputStream input =
          RuntimeEnvironment.getApplication().getAssets().open("artists/" + id + ".jpg")) {
        assertNotNull(android.graphics.BitmapFactory.decodeStream(input));
      }
    }
  }

  @Test
  public void offlinePlayerPanelsAndImport() throws Exception {
    ExecutorService io = Executors.newSingleThreadExecutor();
    android.app.Application app = RuntimeEnvironment.getApplication();
    Playback player = Robolectric.buildService(Playback.class).create().get();
    Shadows.shadowOf(app)
        .setComponentNameAndServiceForBindService(
            new android.content.ComponentName(app, Playback.class),
            player.onBind(new android.content.Intent()));
    try (org.robolectric.android.controller.ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = c.get();

      Track t = Track.imported("Offline fixture", "Test");
      player.track = t;
      Uri uri = Uri.parse("content://site.astrapanel.blu.tests/file");
      Shadows.shadowOf(a.getContentResolver())
          .registerInputStream(
              uri,
              new ByteArrayInputStream(
                  "[00:00]First marker\n[00:05]Second marker".getBytes(StandardCharsets.UTF_8)));
      PlayerExtras.importLyrics(a, t, uri);
      List<Track> selected = new ArrayList<>();
      PlayerExtras words = new PlayerExtras(a, player, io, selected::add);
      words.show();
      io.submit(() -> {}).get(5, TimeUnit.SECONDS);
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View screen = words.getWindow().getDecorView();
      assertNotNull(LibraryScreenTest.find(screen, "Lyrics"));
      assertNotNull(LibraryScreenTest.find(screen, "First marker"));
      LibraryScreenTest.find(screen, "Import LRC").performClick();
      assertEquals(Collections.singletonList(t), selected);
      assertFalse(words.isShowing());
      VideoDialog movie = new VideoDialog(a, player, io);
      movie.show();
      io.submit(() -> {}).get(5, TimeUnit.SECONDS);
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View view = movie.getWindow().getDecorView();
      assertNotNull(LibraryScreenTest.find(view, "Video"));
      assertNotNull(LibraryScreenTest.find(view, a.getString(R.string.video_missing)));
      LibraryScreenTest.find(view, "Close").performClick();
      assertFalse(movie.isShowing());
      assertSame(t, player.track);
    } finally {
      io.shutdownNow();
    }
  }

  @Test
  public void timedTextHonorsOffsetAndSeeking() {
    List<TimedText> lines =
        TimedText.parse(
            "[offset:+100]\n"
                + "[0:02.75]Second marker\n"
                + "[0:01.0][1:00.234]First marker\n"
                + "[99:82]Bad timestamp");
    assertEquals(3, lines.size());
    assertEquals(-1, TimedText.active(lines, 899));
    assertEquals(0, TimedText.active(lines, 900));
    assertEquals(1, TimedText.active(lines, 3000));
    assertEquals(2, TimedText.active(lines, 60134));
    assertEquals(0, TimedText.active(lines, 910));
    assertTrue(TimedText.parse("[ar:artist]").isEmpty());
  }

  @Test
  public void videoSelectionPrefersCompatibleStreams() throws Exception {
    JSONObject data =
        new JSONObject()
            .put(
                "adaptiveFormats",
                new JSONArray()
                    .put(
                        new JSONObject()
                            .put("type", "video/mp4")
                            .put("height", 720)
                            .put("url", "https://example.org/picture"))
                    .put(
                        new JSONObject()
                            .put("type", "video/mp4")
                            .put("height", 1080)
                            .put("url", "https://example.org/large"))
                    .put(
                        new JSONObject()
                            .put("type", "audio/mp4")
                            .put("url", "https://example.org/audio"))
                    .put(
                        new JSONObject()
                            .put("type", "video/mp4")
                            .put("height", 720)
                            .put("url", "http://example.org/insecure")));
    assertEquals(
        "https://example.org/picture",
        VideoSources.ranked(VideoSources.parse(data, ""), 0, 720).get(0).url);
    assertTrue(VideoSources.parse(new JSONObject(), "").isEmpty());
  }

  @Test
  public void accountIsolationAndCloudMerge() throws Exception {
    Library db = Library.get(RuntimeEnvironment.getApplication());
    Navidrome a = new Navidrome("https://example.org/music", "me", "test-only");
    Track nd =
        a.songs(
                new JSONArray()
                    .put(new JSONObject().put("id", "folder:34").put("title", "Private")))
            .get(0);
    assertTrue(nd.privateTrack());
    assertFalse(nd.local());
    assertFalse(a.stream(nd).contains("test-only"));
    assertTrue(a.stream(nd).contains("id=folder%3A34"));
    try {
      new Navidrome("https://example.org/music", "other", "example").stream(nd);
      fail("Shared account");
    } catch (IOException expected) {
    }
    Track local = Track.imported("Private", "Local");
    db.toggle(nd, "favorite");
    db.toggle(local, "later");
    Track mine = new Track("12345678901", "Public", "A");
    db.toggle(mine, "favorite");
    JSONObject source =
        new JSONObject(
            "{\"meta\":{\"version\":5,\"tracks\":3},\"tracks\":{},\"favorites\":[\"abcdefgh123\"],\"listenLater\":[],\"history\":[\"doNotUpload\"]}");
    List<JSONObject> posts = new ArrayList<>();
    Cloud.Endpoint api =
        (path, body) -> {
          if (path.equals("tracks/batch"))
            return new JSONObject("{\"tracks\":{\"abcdefgh123\":{\"title\":\"Test item\"}}}");
          if (body != null) posts.add(body);
          return source;
        };
    Cloud plan = new Cloud(db, "fixture", api);
    assertTrue(posts.isEmpty());
    assertEquals(1, plan.imports);
    assertEquals(1, plan.exports);
    plan.merge();
    assertEquals(1, posts.size());
    String raw = posts.get(0).toString();
    assertFalse(
        raw.contains("Private")
            || raw.contains("doNotUpload")
            || raw.contains(nd.id)
            || raw.contains(local.id));
    assertTrue(raw.contains(mine.id));
    assertEquals(
        2, posts.get(0).getJSONObject("updatedCollections").getJSONArray("favorites").length());
    assertEquals(
        "Test item",
        db.collection("favorite").stream()
            .filter(t -> t.id.equals("abcdefgh123"))
            .findFirst()
            .get()
            .title);
    assertTrue(db.marked(local, "later"));
    Cloud stale =
        new Cloud(
            db,
            "fixture",
            (path, body) ->
                path.equals("tracks/batch")
                    ? api.call(path, body)
                    : new JSONObject(source.toString()));
    source.getJSONArray("favorites").put("ZYXWVUTSRQP");
    try {
      stale.merge();
      fail("Overwrote concurrent edits");
    } catch (IOException expected) {
    }
  }

  @Test
  public void profilesAndEditorialPicks() {
    List<Discovery.Artist> artists = Discovery.load(RuntimeEnvironment.getApplication());
    assertEquals(6, artists.size());
    int count = 0;
    for (Discovery.Artist artist : artists) {
      assertEquals(4, artist.tracks.size());
      count += artist.albums.size();
    }
    assertEquals(17, count);
    assertEquals("tems", Discovery.lookup(artists, "Tems - Topic").key);
    assertNull(Discovery.lookup(artists, "Tems Tribute"));
  }

  @Test
  public void recommendationsOnlyUsePlayableChoices() {
    Track saved = Track.imported("My song", "Artist");
    Track missing = Track.imported("Missing", "Artist");
    Track a = new Track("aaaaaaaaaaa", "A", "Artist"), b = new Track("bbbbbbbbbbb", "B", "B");
    List<Track> favorites = Arrays.asList(a, b, missing);
    List<Track> later = Arrays.asList(b, a);
    assertEquals(
        Arrays.asList(saved, b),
        Discovery.picks(
            favorites,
            later,
            Collections.singletonList(b),
            Collections.singletonList(saved),
            a.id,
            false));
    assertEquals(
        Collections.singletonList(saved),
        Discovery.picks(favorites, later, later, Collections.singletonList(saved), "", true));
  }

  @Test
  public void gesturesRespectDirection() {
    assertEquals(1, PlayerGestures.action(-85, 12, false));
    assertEquals(-1, PlayerGestures.action(80, 2, false));
    assertEquals(0, PlayerGestures.action(30, 30, true));
    assertEquals(0, PlayerGestures.action(65, 60, false));
    assertEquals(2, PlayerGestures.action(2, 75, false));
    assertEquals(2, PlayerGestures.action(2, -75, true));
    assertEquals(0, PlayerGestures.action(2, -75, false));
  }

  @Test
  public void equalizerPersistsAndNeverUsesGlobalMix() {
    SoundProfile profile = new SoundProfile(Library.get(RuntimeEnvironment.getApplication()).prefs);
    profile.attach(0);
    profile.toggle(true);
    profile.preset(1);
    assertFalse(profile.applied());
    assertEquals(
        400, SoundProfile.level(profile.gains, Math.sqrt(60 * 250), (short) -900, (short) 900));
    assertEquals(200, SoundProfile.level(profile.gains, 30, (short) -200, (short) 200));
    profile.set(0, 12);
    SoundProfile loaded = new SoundProfile(Library.get(RuntimeEnvironment.getApplication()).prefs);
    assertTrue(loaded.enabled);
    assertEquals(9, loaded.gains[0]);
  }

  @Test
  public void timerCanBeReplacedAndCancelled() {
    Playback service = Robolectric.buildService(Playback.class).create().get();
    service.timer(30);
    assertEquals(30L, service.remainingMinutes());
    service.timer(15);
    assertEquals(15L, service.remainingMinutes());
    service.timer(0);
    assertEquals(0L, service.remainingMinutes());
    service.onDestroy();
  }

  @Test
  public void smallLibraryGetsDiscoveryWithoutLeakingOffline() {
    List<Discovery.Artist> artists = Discovery.load(RuntimeEnvironment.getApplication());
    Track a = new Track("abcdefgh123", "First", "Singer");
    Track b = new Track("abcdefgh124", "Second", "Singer");
    List<Track> mine = Arrays.asList(a, b);
    List<Chart> world =
        Arrays.asList(
            new Chart("New hit", "Another", null), new Chart("First", "Singer - Topic", null));
    List<Discovery.Pick> mix =
        Discovery.mix(mine, world, Collections.emptyList(), artists, null, true, 0);
    assertEquals(24, mix.size());
    assertSame(a, mix.get(0).track);
    assertSame(b, mix.get(1).track);
    assertEquals("New hit", mix.get(2).entry.name);
    assertEquals(
        2, Discovery.mix(mine, world, Collections.emptyList(), artists, null, false, 0).size());
    assertEquals(
        1, Discovery.mix(mine, world, Collections.emptyList(), artists, a, false, 0).size());
    assertEquals(
        24,
        Discovery.mix(
                Collections.emptyList(),
                Collections.emptyList(),
                Collections.emptyList(),
                artists,
                null,
                true,
                0)
            .size());
    Set<String> unique = new HashSet<>();
    for (Discovery.Pick p : mix)
      assertTrue(unique.add(Discovery.songKey(p.entry.name, p.entry.artist)));
  }

  @Test
  public void globalChartPreservesRankAndRestrictsCovers() throws Exception {
    JSONArray rows = new JSONArray();
    for (int i = 0; i < 100; i++)
      rows.put(
          new JSONObject()
              .put("artistName", "Singer")
              .put("title", "Track " + i)
              .put(
                  "artwork",
                  new JSONObject()
                      .put(
                          "dictionary",
                          new JSONObject()
                              .put(
                                  "url",
                                  i == 0
                                      ? "https://is1-ssl.mzstatic.com/image/thumb/album/{w}x{h}bb.{f}"
                                      : "https://other.example/bad.jpg"))));
    String page =
        "<script id=\"serialized-server-data\">{\"data\":[{\"data\":{\"sections\":[{}, {\"items\":"
            + rows
            + "}]}}]}</script>";
    List<Chart> tracks = Chart.global(page);
    assertEquals(100, tracks.size());
    assertEquals("Track 99", tracks.get(99).name);
    assertEquals(
        "https://is1-ssl.mzstatic.com/image/thumb/album/300x300bb.jpg", tracks.get(0).image);
    assertNull(tracks.get(1).image);
    assertThrows(JSONException.class, () -> Chart.global("<html>Unavailable</html>"));
  }

  private static final String FIXTURE =
      "{\"adaptiveFormats\":[null,"
          + "{\"type\":\"audio/mp4\",\"url\":\"http://invalid/stream\"},"
          + "{\"type\":\"audio/webm\",\"url\":\"https://audio.example/second\"},"
          + "{\"type\":\"audio/mp4; codecs=aac\",\"url\":\"/first\"}]}";

  @Test
  public void providerRecoveryAndAccountIsolation() throws Exception {
    List<String> requests = new ArrayList<>();
    AudioSources sources =
        new AudioSources(
            new Track("abcdefgh123", "A", "B"),
            address -> {
              requests.add(address);
              return address.startsWith("https://unavailable.example") ? "" : FIXTURE;
            },
            true,
            "https://unavailable.example",
            "https://audio.example");
    assertEquals("https://audio.example/first", sources.next());
    assertEquals("https://audio.example/second", sources.next());
    assertThrows(IOException.class, sources::next);
    assertTrue(requests.size() <= 4);
    assertThrows(
        IllegalArgumentException.class,
        () -> new AudioSources(Track.imported("A", "B"), address -> FIXTURE, false));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new AudioSources(
                new Track("nd-0123456789abcdef-NDI", "A", "B"), address -> FIXTURE, false));
    assertTrue(
        AudioSources.formats(
                new JSONObject(
                    "{\"adaptiveFormats\":[{\"type\":\"video/mp4\",\"url\":\"https://audio.example/movie\"}]}"),
                "https://audio.example")
            .isEmpty());
  }

  private Playback playbackFixture(Track... tracks) throws Exception {
    android.app.Application app = RuntimeEnvironment.getApplication();
    android.net.ConnectivityManager cm =
        app.getSystemService(android.net.ConnectivityManager.class);
    android.net.NetworkCapabilities caps =
        org.robolectric.shadows.ShadowNetworkCapabilities.newInstance();
    Shadows.shadowOf(caps).addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
    Shadows.shadowOf(cm).setNetworkCapabilities(cm.getActiveNetwork(), caps);
    Library.get(app).prefs.edit().putString("server", "https://audio.example").commit();
    File dir = new File(app.getCacheDir(), "artwork");
    dir.mkdirs();
    for (Track t : tracks)
      try (InputStream in = app.getAssets().open("artists/tems.jpg")) {
        java.nio.file.Files.copy(
            in,
            new File(dir, t.id + ".jpg").toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      }
    Playback service = Robolectric.buildService(Playback.class).create().get();
    service.metadata =
        url -> {
          assertTrue(url.startsWith("https://audio.example/"));
          return FIXTURE;
        };
    return service;
  }

  private void pump(java.util.function.BooleanSupplier done) throws Exception {
    for (int i = 0; i < 120 && !done.getAsBoolean(); i++) {
      Thread.sleep(8);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS);
    }
    assertTrue(done.getAsBoolean());
  }

  @Test
  public void mediaFailureTriesSecondSourceAndQueueModes() throws Exception {
    Track a = new Track("fixture1111", "One", "Singer");
    Track b = new Track("abcdefgh124", "Two", "Singer");
    Track c = new Track("abcdefgh125", "Three", "Singer");
    Playback service = playbackFixture(a, b, c);
    List<org.robolectric.shadows.ShadowMediaPlayer> players = new ArrayList<>();
    org.robolectric.shadows.ShadowMediaPlayer.setCreateListener((p, shadow) -> players.add(shadow));
    org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
        org.robolectric.shadows.util.DataSource.toDataSource("https://audio.example/first"),
        new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(61000, -1));
    org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
        org.robolectric.shadows.util.DataSource.toDataSource("https://audio.example/second"),
        new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(60000, 0));
    try {
      service.start(Arrays.asList(a, b), 0);
      pump(() -> players.size() == 1);
      players.get(0).invokeErrorListener(1, -1004);
      pump(() -> service.isPlaying());
      assertEquals(2, players.size());
      assertEquals(60000, service.duration);
      assertNull(service.error);
      assertSame(a, service.track);
      service.playNext(c);
      assertEquals(Arrays.asList(a, c, b), service.queue());
      service.toggleShuffle();
      assertSame(a, service.queue().get(0));
      service.toggleShuffle();
      assertEquals(Arrays.asList(a, c, b), service.queue());
      service.cycleRepeat();
      service.cycleRepeat();
      assertEquals(0, service.afterCompletion());
      service.pause();
      assertFalse(service.active());
    } finally {
      service.onDestroy();
    }
  }

  @Test
  public void cancellingStartupIgnoresLateResult() throws Exception {
    Track a = new Track("abcdefg1234", "One", "Artist");
    Playback service = playbackFixture(a);
    CountDownLatch entered = new CountDownLatch(1),
        allow = new CountDownLatch(1),
        finished = new CountDownLatch(1);
    service.metadata =
        url -> {
          entered.countDown();
          try {
            allow.await(3, TimeUnit.SECONDS);
          } catch (InterruptedException ignored) {
          }
          finished.countDown();
          return FIXTURE;
        };
    try {
      service.start(Collections.singletonList(a), 0);
      assertTrue(entered.await(3, TimeUnit.SECONDS));
      service.pause();
      allow.countDown();
      assertTrue(finished.await(3, TimeUnit.SECONDS));
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(45, TimeUnit.SECONDS);
      assertFalse(service.active());
      assertNull(service.error);
    } finally {
      service.onDestroy();
    }
  }

  @Test
  public void catalogRequiresMatchingArtistAndRecording() {
    Chart pick = new Chart("Title", "Artist", null);
    Track different = new Track("abcdefg1011", "Title", "Someone");
    Track remix = new Track("abcdefg1012", "Title (Remix)", "Artist - Topic");
    Track song =
        new Track("abcdefg1013", "Artist - Title (Official Music Video)", "ArtistOfficial");
    assertNull(Discovery.match(pick, Arrays.asList(different, remix)));
    assertSame(song, Discovery.match(pick, Arrays.asList(different, remix, song)));
  }

  @Test
  public void allSourcesFailWithoutLeavingPlayerStuck() throws Exception {
    Track track = new Track("fixture2222", "Broken", "Artist");
    Playback service = playbackFixture(track);
    try {
      service.metadata = url -> "{}";
      service.start(Collections.singletonList(track), 0);
      pump(() -> service.error != null);
      assertFalse(service.active());
      assertEquals(0, service.duration);
      assertEquals(service.getString(R.string.custom_failed), service.error);
      assertSame(track, service.track);
    } finally {
      service.onDestroy();
    }
  }

  @Test
  public void savedAudioUsesFileBeforeAnyProvider() throws Exception {
    Track track = new Track("fixture3333", "Saved", "Artist");
    Playback service = playbackFixture(track);
    File file = Library.get(service).audio(track);
    try {
      try (FileOutputStream out = new FileOutputStream(file)) {
        out.write(new byte[256]);
      }
      java.util.concurrent.atomic.AtomicInteger calls =
          new java.util.concurrent.atomic.AtomicInteger();
      service.metadata =
          url -> {
            calls.incrementAndGet();
            return FIXTURE;
          };
      org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider(
          source -> new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(42000, 0));
      service.start(Collections.singletonList(track), 0);
      pump(service::isPlaying);
      assertEquals(42000, service.duration);
      assertEquals(0, calls.get());
    } finally {
      service.onDestroy();
      file.delete();
    }
  }

  @Test
  public void prepareTimeoutAdvancesAndStopCancelsDeadline() throws Exception {
    Track track = new Track("fixture4444", "Stalled", "Artist");
    Playback service = playbackFixture(track);
    List<org.robolectric.shadows.ShadowMediaPlayer> players = new ArrayList<>();
    org.robolectric.shadows.ShadowMediaPlayer.setCreateListener((p, shadow) -> players.add(shadow));
    org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider(
        source ->
            new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(
                60000, players.size() == 1 ? -1 : 0));
    try {
      service.start(Collections.singletonList(track), 0);
      pump(() -> players.size() == 1);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(10, TimeUnit.SECONDS);
      pump(service::isPlaying);
      assertEquals(2, players.size());
      service.stop();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(35, TimeUnit.SECONDS);
      assertNull(service.track);
      assertNull(service.error);
    } finally {
      service.onDestroy();
    }
  }

  private static final String MOVIE =
      "{\"adaptiveFormats\":[{\"type\":\"audio/mp4\",\"url\":\"/first\"},"
          + "{\"type\":\"video/mp4\",\"url\":\"/big\",\"height\":1080},"
          + "{\"type\":\"video/webm\",\"url\":\"/web\",\"qualityLabel\":\"720p60\"},"
          + "{\"type\":\"video/mp4\",\"url\":\"/hd\",\"height\":720},"
          + "{\"type\":\"video/mp4\",\"url\":\"http://invalid.example/bad\",\"height\":2160},"
          + "{\"type\":\"video/mp4\",\"url\":\"//invalid.example/bad\",\"height\":1440},"
          + "{\"type\":\"video/mp4\",\"url\":\"https://user:pass@invalid.example/\",\"height\":240}],"
          + "\"formatStreams\":[null,{\"mimeType\":\"video/mp4\",\"url\":\"/small\",\"quality\":\"360p\"}]}";
  private static final String PROVIDER = "https://audio.example";

  private static final class Output implements VideoLoader.Output {
    final List<String> opened = new ArrayList<>();
    int error;

    public void message(int text) {}

    public void open(VideoSources.Clip clip) {
      opened.add(clip.url);
    }

    public void failed(int reason) {
      error = reason;
    }
  }

  @Test
  public void videoReusesAudioResponseAndShowsOnlyRealChoices() throws Exception {
    Track item = new Track("fixture5555", "Title", "Test");
    AudioSources audio = new AudioSources(item, url -> MOVIE, true, PROVIDER);
    assertEquals(PROVIDER + "/first", audio.next());
    assertTrue(audio.video.usable(Collections.singletonList(PROVIDER)));
    assertFalse(audio.video.usable(Collections.singletonList("https://other.example")));
    assertEquals(4, audio.video.clips.size());
    assertEquals(360, VideoSources.ranked(audio.video.clips, 0, 480).get(0).height);
    Output out = new Output();
    ExecutorService io = Executors.newSingleThreadExecutor();
    VideoLoader loader =
        new VideoLoader(
            item,
            720,
            io,
            url -> {
              throw new AssertionError("unexpected lookup");
            },
            out);
    try {
      loader.begin(Collections.singletonList(PROVIDER), audio.video);
      assertEquals(Arrays.asList(1080, 720, 360), loader.heights());
      assertEquals(Collections.singletonList(PROVIDER + "/small"), out.opened);
      loader.reject();
      assertEquals(PROVIDER + "/hd", out.opened.get(1));
      loader.select(1080);
      assertEquals(PROVIDER + "/big", out.opened.get(2));
      loader.frame();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.SECONDS);
      assertEquals(0, out.error);
      assertEquals(3, out.opened.size());
      assertFalse(audio.video.usable(Collections.singletonList("https://other.example")));
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(180, TimeUnit.SECONDS);
      assertFalse(audio.video.usable(Collections.singletonList(PROVIDER)));
    } finally {
      loader.stop();
      io.shutdownNow();
    }
  }

  @Test
  public void videoDeadlineAndCancellationIgnoreLateResponses() throws Exception {
    Track item = new Track("fixture6666", "Title", "Test");
    ExecutorService io = Executors.newFixedThreadPool(2);
    CountDownLatch entered = new CountDownLatch(2), release = new CountDownLatch(1);
    Output out = new Output();
    VideoLoader loader =
        new VideoLoader(
            item,
            720,
            io,
            url -> {
              entered.countDown();
              try {
                release.await(3, TimeUnit.SECONDS);
              } catch (InterruptedException ignored) {
              }
              return MOVIE;
            },
            out);
    try {
      loader.begin(Collections.singletonList(PROVIDER), null);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(1300, TimeUnit.MILLISECONDS);
      assertTrue(entered.await(2, TimeUnit.SECONDS));
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(16, TimeUnit.SECONDS);
      assertEquals(R.string.video_timed_out, out.error);
      release.countDown();
      io.shutdown();
      assertTrue(io.awaitTermination(3, TimeUnit.SECONDS));
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      assertTrue(out.opened.isEmpty());
    } finally {
      release.countDown();
      loader.stop();
      io.shutdownNow();
    }
  }

  @Test
  public void videoDecoderStallsAndPinnedQualityRecover() throws Exception {
    Track item = new Track("fixture7777", "Title", "Test");
    ExecutorService io = Executors.newSingleThreadExecutor();
    Output out = new Output();
    List<String> urls = new CopyOnWriteArrayList<>();
    VideoLoader loader =
        new VideoLoader(
            item,
            720,
            io,
            url -> {
              urls.add(url);
              return url.endsWith("local=true") ? MOVIE : "{}";
            },
            out);
    try {
      loader.begin(Collections.singletonList(PROVIDER), null);
      pump(() -> !out.opened.isEmpty());
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(5600, TimeUnit.MILLISECONDS);
      assertEquals(Arrays.asList(PROVIDER + "/small", PROVIDER + "/hd"), out.opened);
      loader.frame();
      loader.buffering(true);
      loader.buffering(false);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(9, TimeUnit.SECONDS);
      assertEquals(2, out.opened.size());
      loader.select(1080);
      loader.reject(R.string.video_stream_failed);
      pump(() -> out.error != 0);
      assertEquals(R.string.video_stream_failed, out.error);
      assertEquals(3, out.opened.size());
      assertEquals(2, urls.size());
      for (String url : urls) assertTrue(url.startsWith(PROVIDER + "/api/v1/videos/fixture7777"));
      loader.select(0);
      assertEquals(PROVIDER + "/small", out.opened.get(3));
      loader.stop();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(40, TimeUnit.SECONDS);
      assertEquals(4, out.opened.size());
    } finally {
      loader.stop();
      io.shutdownNow();
    }
  }

  @Test
  public void videoPrivateAndMismatchedItemsNeverReachTheDecoder() throws Exception {
    Track item = new Track("fixture8888", "Title", "Test");
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoSources.requests(
                Track.imported("Private", "Me"), Collections.singletonList(PROVIDER), null));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            VideoSources.requests(
                new Track("nd-0123456789abcdef-NDI", "Private", "Me"),
                Collections.singletonList(PROVIDER),
                null));
    assertThrows(
        IOException.class,
        () ->
            VideoSources.fetch(
                item,
                PROVIDER + "/api/v1/videos/" + item.id,
                url -> "{\"videoId\":\"fixture9999\"}"));
  }

  private static View byDescription(View v, String desc) {
    if (v.getContentDescription() != null && v.getContentDescription().toString().startsWith(desc))
      return v;
    if (v instanceof android.view.ViewGroup) {
      android.view.ViewGroup g = (android.view.ViewGroup) v;
      for (int i = 0; i < g.getChildCount(); i++) {
        View found = byDescription(g.getChildAt(i), desc);
        if (found != null) return found;
      }
    }
    return null;
  }

  @Test
  public void videoDialogRotationQualityAndHandbackKeepOneClock() throws Exception {
    Track item = new Track("fixture9999", "Test landscape", "Artist");
    Playback audio = playbackFixture(item);
    audio.metadata = url -> MOVIE;
    org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
        org.robolectric.shadows.util.DataSource.toDataSource(PROVIDER + "/first"),
        new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(60000, 0));
    ExecutorService io = Executors.newSingleThreadExecutor();
    try (org.robolectric.android.controller.ActivityController<android.app.Activity> c =
        Robolectric.buildActivity(android.app.Activity.class).setup()) {
      audio.start(Collections.singletonList(item), 0);
      pump(audio::isPlaying);
      android.app.Activity host = c.get();
      int initial = host.getRequestedOrientation();
      List<TestDecoder> decoders = new ArrayList<>();
      VideoDialog movie =
          new VideoDialog(
              host,
              audio,
              io,
              () -> {
                TestDecoder decoder = new TestDecoder();
                decoders.add(decoder);
                return decoder.build();
              });
      audio.seek(23000);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
      movie.show();
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View decor = movie.getWindow().getDecorView();
      android.view.ViewGroup content = movie.findViewById(android.R.id.content);
      View root = content.getChildAt(0);
      assertNotNull(LibraryScreenTest.find(decor, "Loading video…"));
      assertNull(LibraryScreenTest.find(decor, host.getString(R.string.preparing)));
      assertNull(org.robolectric.util.ReflectionHelpers.getField(audio, "media"));
      assertFalse(audio.isPlaying());
      TestDecoder first = decoders.get(0);
      assertFalse(first.playing);
      assertFalse(first.merged);
      assertEquals(23000, first.at, 250);
      assertNotNull(byDescription(root, "Video quality, Auto"));
      assertNull(byDescription(root, "Video quality, Auto · "));
      movie.tracksReady();
      assertNotNull(LibraryScreenTest.find(root, "Preparing picture and sound…"));
      first.listener.onPlaybackStateChanged(Player.STATE_READY);
      assertFalse(first.playing);
      first.listener.onRenderedFirstFrame();
      assertNotNull(byDescription(root, "Video quality, Auto · 720p"));
      assertTrue(first.playing);
      assertTrue(audio.isPlaying());
      first.at = 34500;
      View display = byDescription(root, "Full screen");
      display.performClick();
      assertEquals(
          android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
          host.getRequestedOrientation());
      root.measure(
          View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
          View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY));
      root.layout(0, 0, 780, 360);
      assertSame(display, byDescription(root, "Exit full screen"));
      LibraryScreenTest.find(root, "Fit").performClick();
      assertNotNull(LibraryScreenTest.find(root, "Fill"));
      byDescription(root, "Video quality").performClick();
      android.app.AlertDialog menu =
          org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
      assertEquals(4, menu.getListView().getCount());
      assertEquals("1080p", menu.getListView().getItemAtPosition(1));
      org.robolectric.Shadows.shadowOf(menu).clickOnItem(1);
      assertNotNull(byDescription(root, "Video quality, 1080p"));
      assertTrue(first.closed);
      assertEquals(2, decoders.size());
      TestDecoder selected = decoders.get(1);
      assertTrue(selected.merged);
      assertEquals(34500, selected.at);
      assertFalse(selected.playing);
      first.listener.onPlaybackStateChanged(Player.STATE_ENDED);
      assertTrue(movie.isShowing());
      selected.listener.onRenderedFirstFrame();
      selected.listener.onPlaybackStateChanged(Player.STATE_READY);
      assertTrue(selected.playing);
      audio.pause();
      assertFalse(selected.playing);
      audio.seek(45000);
      assertEquals(45000, selected.at);
      audio.play();
      assertTrue(selected.playing);
      assertNull(org.robolectric.util.ReflectionHelpers.getField(audio, "media"));
      movie.onBackPressed();
      assertEquals(
          android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
          host.getRequestedOrientation());
      movie.dismiss();
      assertEquals(initial, host.getRequestedOrientation());
      assertTrue(selected.closed);
      pump(audio::isPlaying);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
      assertEquals(45000, audio.position(), 300);
      assertSame(item, audio.track);
    } finally {
      audio.stop();
      audio.onDestroy();
      io.shutdownNow();
    }
  }

  @Test
  public void videoTriesFreshHostBeforeExhaustingOneSetOfLinks() throws Exception {
    Track item = new Track("testvideo02", "Test", "Artist");
    AudioSources audio = new AudioSources(item, url -> MOVIE, false, PROVIDER);
    audio.next();
    ExecutorService io = Executors.newSingleThreadExecutor();
    Output out = new Output();
    List<String> calls = new CopyOnWriteArrayList<>();
    VideoLoader loader =
        new VideoLoader(
            item,
            720,
            io,
            url -> {
              calls.add(url);
              return "{\"formatStreams\":[{\"container\":\"mp4\",\"resolution\":\"480p\",\"url\":\"/fresh\"}]}";
            },
            out);
    try {
      loader.begin(Arrays.asList(PROVIDER, "https://backup.example"), audio.video);
      loader.reject();
      loader.reject();
      pump(() -> out.opened.size() == 3);
      assertEquals("https://backup.example/fresh", out.opened.get(2));
      assertEquals(
          Collections.singletonList("https://backup.example/api/v1/videos/testvideo02?local=true"),
          calls);
      loader.frame();
      loader.buffering(true);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(8100, TimeUnit.MILLISECONDS);
      assertEquals(4, out.opened.size());
    } finally {
      loader.stop();
      io.shutdownNow();
    }
  }

  @Test
  public void videoRetryReadsFreshMetadataWithoutChangingTheAudio() throws Exception {
    Track item = new Track("testvideo03", "Test", "Artist");
    Playback player = playbackFixture(item);
    player.track = item;
    ExecutorService io = Executors.newSingleThreadExecutor();
    Output out = new Output();
    java.util.concurrent.atomic.AtomicInteger calls =
        new java.util.concurrent.atomic.AtomicInteger();
    VideoLoader loader =
        new VideoLoader(
            item,
            720,
            io,
            url -> {
              if (calls.incrementAndGet() <= 2) throw new IOException("provider unavailable");
              return MOVIE;
            },
            out);
    try {
      loader.start(player, null);
      pump(() -> out.error != 0);
      assertEquals(R.string.video_server_failed, out.error);
      loader.start(player, null);
      pump(() -> !out.opened.isEmpty());
      assertEquals(PROVIDER + "/small", out.opened.get(0));
      assertSame(item, player.track);
      assertEquals(3, calls.get());
    } finally {
      loader.stop();
      io.shutdownNow();
      player.stop();
      player.onDestroy();
    }
  }

  // Only simulate decoder events, leaving the real Media3 source and handoff logic in use.
  private static final class TestDecoder implements java.lang.reflect.InvocationHandler {
    boolean playing, closed, merged, audio = true;
    long at;
    Player.Listener listener;

    ExoPlayer build() {
      return (ExoPlayer)
          java.lang.reflect.Proxy.newProxyInstance(
              ExoPlayer.class.getClassLoader(), new Class<?>[] {ExoPlayer.class}, this);
    }

    private Tracks.Group group(String mime) {
      TrackGroup group = new TrackGroup(new Format.Builder().setSampleMimeType(mime).build());
      return new Tracks.Group(group, false, new int[] {C.FORMAT_HANDLED}, new boolean[] {true});
    }

    public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
      switch (method.getName()) {
        case "addListener":
          listener = (Player.Listener) args[0];
          break;
        case "setMediaSource":
          merged = args[0] instanceof MergingMediaSource;
          at = (long) args[1];
          break;
        case "getCurrentPosition":
          return at;
        case "seekTo":
          at = (long) args[0];
          break;
        case "getDuration":
          return 60000L;
        case "getVideoSize":
          return new VideoSize(1280, 720);
        case "getCurrentTracks":
          List<Tracks.Group> groups = new ArrayList<>();
          groups.add(group("video/avc"));
          if (audio) groups.add(group("audio/mp4a-latm"));
          return new Tracks(groups);
        case "setPlayWhenReady":
          playing = (boolean) args[0];
          break;
        case "release":
          closed = true;
          playing = false;
          break;
        case "prepare":
        case "clearVideoTextureView":
        case "setVideoTextureView":
        case "setAudioAttributes":
          break;
        default:
          throw new AssertionError(method.getName());
      }
      return null;
    }
  }

  @Test
  public void videoDoesNotListSilentAdaptiveStreamsAndUsesTheWorkingAudio() throws Exception {
    Track t = new Track("testvideo04", "Test", "Artist");
    JSONObject response = new JSONObject(MOVIE);
    JSONArray adaptive = response.getJSONArray("adaptiveFormats");
    adaptive.remove(0);
    assertEquals(1, VideoSources.parse(response, PROVIDER).size());
    adaptive.put(new JSONObject().put("type", "audio/mp4").put("url", "/first"));
    adaptive.put(new JSONObject().put("type", "audio/webm").put("url", "/second"));
    AudioSources sources = new AudioSources(t, url -> response.toString(), true, PROVIDER);
    sources.next();
    assertEquals(PROVIDER + "/second", sources.next());
    for (VideoSources.Clip clip : sources.video.clips) {
      if (clip.height == 360) assertNull(clip.soundtrack);
      else assertEquals(PROVIDER + "/second", clip.soundtrack);
    }
  }

  @Test
  public void silentDecoderFailsOverAndPausedVideoRemainsPausedOnReturn() throws Exception {
    Track item = new Track("testvideo05", "Test", "Artist");
    Playback audio = playbackFixture(item);
    audio.metadata = url -> MOVIE;
    org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
        org.robolectric.shadows.util.DataSource.toDataSource(PROVIDER + "/first"),
        new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(60000, 0));
    ExecutorService io = Executors.newSingleThreadExecutor();
    try (org.robolectric.android.controller.ActivityController<android.app.Activity> c =
        Robolectric.buildActivity(android.app.Activity.class).setup()) {
      audio.start(Collections.singletonList(item), 0);
      pump(audio::isPlaying);
      List<TestDecoder> decoders = new ArrayList<>();
      VideoDialog movie =
          new VideoDialog(
              c.get(),
              audio,
              io,
              () -> {
                TestDecoder decoder = new TestDecoder();
                decoders.add(decoder);
                return decoder.build();
              });
      movie.show();
      TestDecoder silent = decoders.get(0);
      silent.audio = false;
      silent.listener.onRenderedFirstFrame();
      silent.listener.onPlaybackStateChanged(Player.STATE_READY);
      pump(() -> decoders.size() == 2);
      assertTrue(silent.closed);
      assertFalse(silent.playing);
      TestDecoder alternative = decoders.get(1);
      alternative.listener.onPlaybackStateChanged(Player.STATE_READY);
      alternative.listener.onRenderedFirstFrame();
      assertTrue(alternative.playing);
      alternative.at = 17000;
      audio.pause();
      movie.dismiss();
      assertFalse(audio.active());
      assertTrue(alternative.closed);
      assertEquals(17000, audio.position());
      audio.play();
      pump(audio::isPlaying);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
      assertEquals(17000, audio.position(), 300);
    } finally {
      audio.stop();
      audio.onDestroy();
      io.shutdownNow();
    }
  }

  @Test
  public void videoProgressGivesDeepSeekTimeOnlyOnce() throws Exception {
    Track item = new Track("testvideo06", "Test", "Artist");
    AudioSources sources = new AudioSources(item, url -> MOVIE, true, PROVIDER);
    sources.next();
    ExecutorService io = Executors.newSingleThreadExecutor();
    Output out = new Output();
    VideoLoader loader = new VideoLoader(item, 720, io, url -> "{}", out);
    try {
      loader.begin(Collections.singletonList(PROVIDER), sources.video);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
      loader.tracksReady();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(4, TimeUnit.SECONDS);
      assertEquals(1, out.opened.size());
      loader.tracksReady();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(2, TimeUnit.SECONDS);
      assertEquals(2, out.opened.size());
    } finally {
      loader.stop();
      io.shutdownNow();
    }
  }

  @Test
  public void skipDuringVideoLoadCannotBringBackThePreviousTrack() throws Exception {
    Track item = new Track("testvideo07", "Test", "Artist");
    Track next = new Track("testvideo08", "Next", "Artist");
    Playback audio = playbackFixture(item, next);
    audio.metadata = url -> MOVIE;
    org.robolectric.shadows.ShadowMediaPlayer.addMediaInfo(
        org.robolectric.shadows.util.DataSource.toDataSource(PROVIDER + "/first"),
        new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(60000, 0));
    ExecutorService io = Executors.newSingleThreadExecutor();
    try (org.robolectric.android.controller.ActivityController<android.app.Activity> c =
        Robolectric.buildActivity(android.app.Activity.class).setup()) {
      audio.start(Arrays.asList(item, next), 0);
      pump(audio::isPlaying);
      TestDecoder decoder = new TestDecoder();
      VideoDialog movie = new VideoDialog(c.get(), audio, io, decoder::build);
      movie.show();
      int at = audio.position();
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(2500, TimeUnit.MILLISECONDS);
      assertEquals(at, audio.position());
      assertFalse(decoder.playing);
      audio.skip(1);
      assertTrue(decoder.closed);
      decoder.listener.onPlaybackStateChanged(Player.STATE_READY);
      decoder.listener.onRenderedFirstFrame();
      assertFalse(decoder.playing);
      pump(audio::isPlaying);
      Shadows.shadowOf(Looper.getMainLooper()).idleFor(300, TimeUnit.MILLISECONDS);
      assertFalse(movie.isShowing());
      assertSame(next, audio.track);
    } finally {
      audio.stop();
      audio.onDestroy();
      io.shutdownNow();
    }
  }
}
