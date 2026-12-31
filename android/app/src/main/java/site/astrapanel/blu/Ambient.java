package site.astrapanel.blu;

import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

final class Ambient {
  static final int DEFAULT = 0xff78515e;

  // Favor vivid midtones. Keep the upper wash dark enough for the white toolbar.
  static int color(Bitmap cover) {
    if (cover == null || cover.isRecycled()) return DEFAULT;
    int[] samples = new int[18];
    float[] hue = new float[3];
    int best = 0;
    for (int y = 1; y < 20; y += 2)
      for (int x = 1; x < 20; x += 2) {
        int pixel = cover.getPixel(cover.getWidth() * x / 20, cover.getHeight() * y / 20);
        if (Color.alpha(pixel) < 128) continue;
        Color.colorToHSV(pixel, hue);
        if (hue[2] < 0.18f || hue[1] < 0.13f) continue;
        int bin = (int) (hue[0] / 20) % samples.length;
        samples[bin] += Math.round(hue[1] * hue[2] * 100);
        if (samples[bin] > samples[best]) best = bin;
      }
    if (samples[best] < 80) return DEFAULT;
    // Keep blue artwork in the app's mauve family.
    float h = best * 20 + 10;
    if (h >= 180 && h <= 260) h = 324;
    return Color.HSVToColor(new float[] {h, 0.46f, 0.43f});
  }

  static GradientDrawable background(int shade) {
    final int dark = 0xff1c1c1d;
    int middle =
        Color.rgb(
            (Color.red(shade) + 56) / 3,
            (Color.green(shade) + 56) / 3,
            (Color.blue(shade) + 58) / 3);
    return new GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM, new int[] {shade, middle, dark});
  }
}
