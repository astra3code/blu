package site.astrapanel.blu;

import static org.junit.Assert.*;

import android.app.*;
import android.content.*;
import android.view.*;
import android.widget.*;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, qualifiers = "en-w360dp-h720dp")
public class LibraryScreenTest {
  static TextView find(View view, String name) {
    if (view instanceof TextView && name.equals(((TextView) view).getText().toString()))
      return (TextView) view;
    if (view instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
        TextView child = find(((ViewGroup) view).getChildAt(i), name);
        if (child != null) return child;
      }
    return null;
  }

  @Test
  public void browseDownloadsAndHistory() {
    Application app = RuntimeEnvironment.getApplication();
    Playback player = Robolectric.buildService(Playback.class).create().get();
    Shadows.shadowOf(app)
        .setComponentNameAndServiceForBindService(
            new ComponentName(app, Playback.class), player.onBind(new Intent()));
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = c.get();
      View decor = a.getWindow().getDecorView();
      assertNotNull(find(decor, "Bongo Flava"));
      assertNotNull(find(decor, "Featured artists"));
      assertNotNull(find(decor, "Diamond Platnumz"));
      assertNotNull(find(decor, "Tems"));
      ((View) find(decor, "Diamond Platnumz").getParent()).performClick();
      Dialog profile = org.robolectric.shadows.ShadowDialog.getLatestDialog();
      assertTrue(profile.isShowing());
      assertNotNull(find(profile.getWindow().getDecorView(), "First Of All"));
      assertNotNull(find(profile.getWindow().getDecorView(), "Jeje"));
      profile.dismiss();
      TextView d = find(decor, "Downloads");
      assertNotNull(d);
      ((View) d.getParent()).performClick();
      assertNotNull(find(decor, "On device"));
      assertNotNull(find(decor, "Import audio"));
      find(decor, "History").performClick();
      assertNotNull(find(decor, "Nothing here yet"));
      Library db = Library.get(a);
      Track demo = Track.imported("Demo", "Artist");
      db.status(demo, "failed");
      assertEquals(1, db.attempts().size());
      assertTrue(db.saved().isEmpty());
      db.toggle(demo, "favorite");
      assertEquals("Demo", db.collection("favorite").get(0).title);
    }
  }

  private ImageView art(View view) {
    if (view instanceof ImageView
        && view.getContentDescription() != null
        && view.getContentDescription().toString().startsWith("Saved.")) return (ImageView) view;
    if (view instanceof ViewGroup)
      for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
        ImageView image = art(((ViewGroup) view).getChildAt(i));
        if (image != null) return image;
      }
    return null;
  }

  @Test
  public void cachedPlayerCoverSurvivesRedraw() throws Exception {
    Application app = RuntimeEnvironment.getApplication();
    Playback player = Robolectric.buildService(Playback.class).create().get();
    Shadows.shadowOf(app)
        .setComponentNameAndServiceForBindService(
            new ComponentName(app, Playback.class), player.onBind(new Intent()));
    try (ActivityController<MainActivity> c =
        Robolectric.buildActivity(MainActivity.class).setup()) {
      MainActivity a = c.get();
      Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
      Track demo = Track.imported("Saved", "Artist");
      java.lang.reflect.Field field = Artwork.class.getDeclaredField("memory");
      field.setAccessible(true);
      @SuppressWarnings("unchecked")
      android.util.LruCache<String, android.graphics.Bitmap> memory =
          (android.util.LruCache<String, android.graphics.Bitmap>) field.get(null);
      android.graphics.Bitmap image =
          android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888);
      memory.put(demo.id, image);
      player.track = demo;
      a.onNewIntent(new Intent("showPlayback"));
      View title = find(a.getWindow().getDecorView(), "Saved");
      assertNotNull(title);
      ImageView poster = art(a.getWindow().getDecorView());
      assertNotNull(poster);
      assertSame(
          image, ((android.graphics.drawable.BitmapDrawable) poster.getDrawable()).getBitmap());
      memory.remove(demo.id);
    }
  }
}
