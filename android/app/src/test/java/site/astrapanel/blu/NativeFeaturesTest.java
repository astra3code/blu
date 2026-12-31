package site.astrapanel.blu;

import static org.junit.Assert.*;

import android.net.Uri;
import android.os.Looper;
import android.view.View;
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
      PlayerExtras words = new PlayerExtras(a, player, io, false, selected::add);
      words.show();
      io.submit(() -> {}).get(5, TimeUnit.SECONDS);
      Shadows.shadowOf(Looper.getMainLooper()).idle();
      View screen = words.getWindow().getDecorView();
      assertNotNull(LibraryScreenTest.find(screen, "Lyrics"));
      assertNotNull(LibraryScreenTest.find(screen, "First marker"));
      LibraryScreenTest.find(screen, "Import LRC").performClick();
      assertEquals(Collections.singletonList(t), selected);
      assertFalse(words.isShowing());
      PlayerExtras movie = new PlayerExtras(a, player, io, true, selected::add);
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
    assertEquals("https://example.org/picture", Catalog.videoFormat(data));
    assertNull(Catalog.videoFormat(new JSONObject()));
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
}
