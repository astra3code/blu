package site.astrapanel.blu;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import java.io.File;
import java.util.ArrayList;

final class Library extends SQLiteOpenHelper {
  private static Library instance;
  private final File files;
  final SharedPreferences prefs;

  static synchronized Library get(Context c) {
    if (instance == null) instance = new Library(c.getApplicationContext());
    return instance;
  }

  private Library(Context c) {
    super(c, "blu.db", null, 1);
    files = c.getFilesDir();
    prefs = c.getSharedPreferences("blu", Context.MODE_PRIVATE);
    // Only runs once per process, never when another Activity attaches.
    for (Track t : list("state='saving'", "attempt DESC")) {
      partial(t).delete();
      status(t, audio(t).exists() ? "saved" : "interrupted");
    }
  }

  @Override
  public void onCreate(SQLiteDatabase db) {
    db.execSQL(
        "CREATE TABLE audio(id TEXT PRIMARY KEY, title TEXT, artist TEXT, "
            + "played INTEGER DEFAULT 0, favorite INTEGER DEFAULT 0, later INTEGER DEFAULT 0, "
            + "attempt INTEGER DEFAULT 0, state TEXT DEFAULT '', position INTEGER DEFAULT 0)");
  }

  @Override
  public void onUpgrade(SQLiteDatabase db, int from, int to) {}

  File audio(Track t) {
    return new File(files, t.id + ".audio");
  }

  File partial(Track t) {
    return new File(files, t.id + ".part");
  }

  void remember(Track t) {
    getWritableDatabase()
        .execSQL(
            "INSERT OR IGNORE INTO audio(id,title,artist) VALUES(?,?,?)",
            new Object[] {t.id, t.title, t.artist});
  }

  private void update(Track t, String column, Object value) {
    remember(t);
    getWritableDatabase()
        .execSQL("UPDATE audio SET " + column + "=? WHERE id=?", new Object[] {value, t.id});
  }

  private String read(Track t, String column, String fallback) {
    try (Cursor c =
        getReadableDatabase()
            .rawQuery("SELECT " + column + " FROM audio WHERE id=?", new String[] {t.id})) {
      return c.moveToFirst() ? c.getString(0) : fallback;
    }
  }

  String status(Track t) {
    return read(t, "state", "");
  }

  long date(Track t) {
    return Long.parseLong(read(t, "attempt", "0"));
  }

  boolean marked(Track t, String flag) {
    return !"0".equals(read(t, flag, "0"));
  }

  void toggle(Track t, String flag) {
    update(t, flag, marked(t, flag) ? 0 : System.currentTimeMillis());
  }

  void played(Track t) {
    if (prefs.getBoolean("history", true)) update(t, "played", System.currentTimeMillis());
  }

  void position(Track t, int ms) {
    update(t, "position", ms);
  }

  int position(Track t) {
    return Integer.parseInt(read(t, "position", "0"));
  }

  void clearHistory() {
    getWritableDatabase().execSQL("UPDATE audio SET played=0, position=0");
  }

  void status(Track t, String status) {
    remember(t);
    getWritableDatabase()
        .execSQL(
            "UPDATE audio SET state=?,attempt=? WHERE id=?",
            new Object[] {status, System.currentTimeMillis(), t.id});
  }

  boolean remove(Track t) {
    if (audio(t).exists() && !audio(t).delete()) return false;
    status(t, "removed");
    if (t.local())
      getWritableDatabase()
          .execSQL("UPDATE audio SET played=0,favorite=0,later=0 WHERE id=?", new Object[] {t.id});
    return true;
  }

  ArrayList<Track> list(String where, String order) {
    ArrayList<Track> tracks = new ArrayList<>();
    try (Cursor c =
        getReadableDatabase()
            .query(
                "audio", new String[] {"id", "title", "artist"}, where, null, null, null, order)) {
      while (c.moveToNext()) tracks.add(new Track(c.getString(0), c.getString(1), c.getString(2)));
    }
    return tracks;
  }

  ArrayList<Track> saved() {
    ArrayList<Track> rows = list("state='saved'", "attempt DESC");
    rows.removeIf(t -> !audio(t).isFile());
    return rows;
  }

  ArrayList<Track> attempts() {
    return list("attempt>0", "attempt DESC");
  }

  ArrayList<Track> collection(String flag) {
    return list(flag + ">0", flag + " DESC");
  }
}
