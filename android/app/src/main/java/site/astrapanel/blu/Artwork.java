package site.astrapanel.blu;

import android.content.Context;
import android.graphics.*;
import android.media.MediaMetadataRetriever;
import android.os.*;
import android.util.LruCache;
import android.widget.ImageView;
import java.io.*;
import java.net.HttpURLConnection;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/** One artwork request per visible item. Play and transfer jobs use separate executors. */
final class Artwork {
  private static final int LIMIT = 4 * 1024 * 1024;
  private static final Handler ui = new Handler(Looper.getMainLooper());
  private static final ExecutorService workers = Executors.newFixedThreadPool(3);
  private static final Map<String, List<Consumer<Bitmap>>> pending = new HashMap<>();
  private static final LruCache<String, Long> retry = new LruCache<>(160);
  private static final LruCache<String, Bitmap> memory =
      new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        protected int sizeOf(String key, Bitmap value) {
          return value.getAllocationByteCount();
        }
      };

  static String thumbnail(Track item) {
    return item.publicTrack() ? "https://i.ytimg.com/vi/" + item.id + "/hqdefault.jpg" : null;
  }

  static Bitmap decode(byte[] bytes) {
    if (bytes == null || bytes.length > LIMIT) return null;
    BitmapFactory.Options opt = new BitmapFactory.Options();
    opt.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opt);
    if (opt.outWidth < 1 || opt.outHeight < 1 || opt.outWidth > 16384 || opt.outHeight > 16384)
      return null;
    opt.inJustDecodeBounds = false;
    opt.inSampleSize = 1;
    while (Math.max(opt.outWidth, opt.outHeight) / opt.inSampleSize > 900) opt.inSampleSize *= 2;
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opt);
  }

  static Bitmap embedded(File file) {
    MediaMetadataRetriever media = new MediaMetadataRetriever();
    try {
      media.setDataSource(file.getPath());
      return decode(media.getEmbeddedPicture());
    } catch (Exception ignored) {
      return null;
    } finally {
      try {
        media.release();
      } catch (Exception ignored) {
      }
    }
  }

  private static Bitmap load(Context c, Track item) throws Exception {
    File dir = new File(c.getCacheDir(), "artwork");
    File dest = new File(dir, item.id + ".jpg");
    if (dest.isFile() && dest.length() <= LIMIT) {
      Bitmap found = decode(Files.readAllBytes(dest.toPath()));
      if (found != null) {
        dest.setLastModified(System.currentTimeMillis());
        return found;
      }
    }
    File file = Library.get(c).audio(item);
    Bitmap image = file.isFile() ? embedded(file) : null;
    if (image == null && !item.local() && Catalog.online(c)) {
      String url = item.privateTrack() ? Navidrome.require(item).art(item) : thumbnail(item);
      image = fetch(url, !item.privateTrack());
      if (item.publicTrack() && image != null && image.getWidth() == 120 && image.getHeight() == 90)
        return null;
      if (item.publicTrack() && image != null && image.getWidth() * 3 == image.getHeight() * 4) {
        int side = image.getWidth() * 9 / 16;
        if (side > 0)
          image =
              Bitmap.createBitmap(
                  image, (image.getWidth() - side) / 2, (image.getHeight() - side) / 2, side, side);
      }
    }
    if (image != null) {
      try {
        dir.mkdirs();
        File partial = File.createTempFile("cover-", ".tmp", dir);
        try {
          try (FileOutputStream output = new FileOutputStream(partial)) {
            if (!image.compress(Bitmap.CompressFormat.JPEG, 91, output)) return image;
          }
          partial.renameTo(dest);
        } finally {
          partial.delete();
        }
        trim(dir);
      } catch (IOException ignored) {
      }
    }
    return image;
  }

  private static synchronized void trim(File dir) {
    File[] covers = dir.listFiles((folder, name) -> name.endsWith(".jpg"));
    if (covers == null) return;
    long bytes = 0;
    for (File f : covers) bytes += f.length();
    if (bytes <= 32L * 1024 * 1024) return;
    Arrays.sort(covers, Comparator.comparingLong(File::lastModified));
    for (File f : covers) {
      long length = f.length();
      if (f.delete()) bytes -= length;
      if (bytes <= 28L * 1024 * 1024) break;
    }
  }

  static Bitmap fetch(String url, boolean redirect) throws IOException {
    HttpURLConnection conn = Catalog.open(url, 7000, redirect);
    try (InputStream input = conn.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      if (conn.getContentLengthLong() > LIMIT) return null;
      int n;
      byte[] buffer = new byte[8192];
      while ((n = input.read(buffer)) != -1) {
        if (out.size() + n > LIMIT) return null;
        out.write(buffer, 0, n);
      }
      return decode(out.toByteArray());
    } finally {
      conn.disconnect();
    }
  }

  // Software canvases do not apply View outlines to the child image.
  static class Frame extends ImageView {
    Frame(Context c) {
      super(c);
    }

    private final Path path = new Path();

    @Override
    protected void onDraw(Canvas canvas) {
      if (canvas.isHardwareAccelerated()
          || !(getBackground() instanceof android.graphics.drawable.GradientDrawable)) {
        super.onDraw(canvas);
        return;
      }
      float radius =
          ((android.graphics.drawable.GradientDrawable) getBackground()).getCornerRadius();
      int token = canvas.save();
      path.reset();
      path.addRoundRect(0, 0, getWidth(), getHeight(), radius, radius, Path.Direction.CW);
      canvas.clipPath(path);
      super.onDraw(canvas);
      canvas.restoreToCount(token);
    }
  }

  static ImageView view(Context c, Track item) {
    Bitmap cached = memory.get(item.id);
    if (cached != null) {
      Frame frame = new Frame(c);
      frame.setImageBitmap(cached);
      return frame;
    }
    return new Frame(c) {
      boolean started;

      @Override
      protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (started) return;
        started = true;
        post(
            () ->
                request(
                    getContext(),
                    item,
                    b -> {
                      if (b != null && isAttachedToWindow()) {
                        setImageBitmap(b);
                        if (android.animation.ValueAnimator.areAnimatorsEnabled()) {
                          setAlpha(0.55f);
                          animate().alpha(1).setDuration(180).start();
                        }
                      }
                    }));
      }
    };
  }

  static ImageView chart(Context context, Chart entry) {
    Bitmap cached = entry.image == null ? null : memory.get(entry.image);
    if (cached != null) {
      Frame result = new Frame(context);
      result.setImageBitmap(cached);
      result.setScaleType(ImageView.ScaleType.CENTER_CROP);
      return result;
    }
    Frame view =
        new Frame(context) {
          boolean started;

          @Override
          protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (started || entry.image == null) return;
            started = true;
            post(
                () -> {
                  if (isAttachedToWindow()) releaseArt(entry.image, this);
                });
          }
        };
    view.setImageResource(R.drawable.blu);
    view.setScaleType(ImageView.ScaleType.CENTER_CROP);
    return view;
  }

  static void releaseArt(String url, ImageView view) {
    if (url == null || !url.matches("https://is[0-9]+(-ssl)?\\.mzstatic\\.com/image/thumb/.+"))
      return;
    request(
        url,
        () -> fetch(url, false),
        bitmap -> {
          if (bitmap != null) {
            view.setScaleType(ImageView.ScaleType.CENTER_CROP);
            view.setImageBitmap(bitmap);
          }
        });
  }

  static void request(Context context, Track item, Consumer<Bitmap> done) {
    Context app = context.getApplicationContext();
    request(item.id, () -> load(app, item), done);
  }

  private static void request(
      String id, java.util.concurrent.Callable<Bitmap> source, Consumer<Bitmap> done) {
    Bitmap cached = memory.get(id);
    Long until = retry.get(id);
    if (cached != null || (until != null && until > SystemClock.elapsedRealtime())) {
      done.accept(cached);
      return;
    }
    List<Consumer<Bitmap>> waiting = pending.get(id);
    if (waiting != null) {
      waiting.add(done);
      return;
    }
    pending.put(id, new ArrayList<>(Collections.singletonList(done)));

    workers.execute(
        () -> {
          Bitmap loaded = null;
          try {
            loaded = source.call();
          } catch (Exception ignored) {
          }
          Bitmap result = loaded;
          ui.post(
              () -> {
                if (result != null) memory.put(id, result);
                else retry.put(id, SystemClock.elapsedRealtime() + 30000);
                for (Consumer<Bitmap> callback : pending.remove(id)) callback.accept(result);
              });
        });
  }
}
