package site.astrapanel.blu;

import android.content.SharedPreferences;
import android.media.audiofx.AudioEffect;
import android.media.audiofx.Equalizer;

/** The five UI sliders map to the bands reported by the current playback device. */
final class SoundProfile {
  static final int[] HZ = {60, 250, 1000, 4000, 14000};
  static final int[][] PRESETS = {
    {0, 0, 0, 0, 0}, {5, 3, 0, -1, 0}, {-3, -1, 3, 4, 0}, {2, 0, -1, 2, 4}
  };
  private final SharedPreferences prefs;
  final int[] gains = new int[HZ.length];
  private int session;
  private Equalizer effect;
  boolean enabled, unavailable;

  SoundProfile(SharedPreferences prefs) {
    this.prefs = prefs;
    enabled = prefs.getBoolean("sound.enabled", false);
    for (int i = 0; i < gains.length; i++) gains[i] = clamp(prefs.getInt("sound." + i, 0));
  }

  private static int clamp(int db) {
    return Math.max(-9, Math.min(9, db));
  }

  static short level(int[] profile, double hz, short lo, short hi) {
    double db = profile[0];
    for (int i = 1; i < HZ.length; i++) {
      if (hz >= HZ[i]) db = profile[i];
      else if (hz > HZ[i - 1]) {
        double mix = Math.log(hz / HZ[i - 1]) / Math.log((double) HZ[i] / HZ[i - 1]);
        db = profile[i - 1] + mix * (profile[i] - profile[i - 1]);
        break;
      } else break;
    }
    return (short) Math.max(lo, Math.min(hi, Math.round(100 * db)));
  }

  void attach(int sessionId) {
    detach();
    session = sessionId;
    unavailable = false;
    apply();
  }

  void toggle(boolean value) {
    enabled = value;
    prefs.edit().putBoolean("sound.enabled", value).apply();
    unavailable = false;
    apply();
  }

  void set(int index, int value) {
    gains[index] = clamp(value);
    prefs.edit().putInt("sound." + index, gains[index]).apply();
    apply();
  }

  void preset(int index) {
    SharedPreferences.Editor edit = prefs.edit();
    for (int i = 0; i < gains.length; i++) {
      gains[i] = PRESETS[index][i];
      edit.putInt("sound." + i, gains[i]);
    }
    edit.apply();
    apply();
  }

  private void apply() {
    if (!enabled) {
      release();
      return;
    }
    // Never attach to session zero (the global output mix).
    if (session <= 0 || unavailable) return;
    try {
      if (effect == null) effect = new Equalizer(0, session);
      short[] range = effect.getBandLevelRange();
      short bands = effect.getNumberOfBands();
      if (!effect.hasControl() || bands < 1) throw new IllegalStateException();
      for (short i = 0; i < bands; i++) {
        double hz = effect.getCenterFreq(i) / 1000.0;
        effect.setBandLevel(i, level(gains, hz, range[0], range[1]));
      }
      if (!effect.getEnabled() && effect.setEnabled(true) != AudioEffect.SUCCESS)
        throw new IllegalStateException();
    } catch (RuntimeException unsupported) {
      unavailable = true;
      release();
    }
  }

  boolean applied() {
    return effect != null;
  }

  void detach() {
    release();
    session = 0;
  }

  private void release() {
    if (effect == null) return;
    try {
      effect.release();
    } catch (RuntimeException ignored) {
    }
    effect = null;
  }
}
