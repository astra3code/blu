package site.astrapanel.blu;

import android.content.Context;
import android.graphics.*;
import android.media.MediaPlayer;
import android.os.SystemClock;
import android.view.*;
import java.io.*;

/** Muted picture only. Playback continues to own audio, focus, the clock and the queue. */
final class VideoSurface extends TextureView implements TextureView.SurfaceTextureListener {
  interface Listener {
    void frame();

    void buffering(boolean waiting);

    void rejected();
  }

  private final Playback audio;
  private final Listener listener;
  private Surface surface;
  private MediaPlayer decoder;
  private VideoSources.Clip source;
  private boolean prepared, playing, stalled, visible, fill, seeking;
  private long lastSeek, lastFrame;
  private int width, height;

  VideoSurface(Context c, Playback audio, Listener listener) {
    super(c);
    this.audio = audio;
    this.listener = listener;
    setOpaque(false);
    setSurfaceTextureListener(this);
  }

  void fit(boolean crop) {
    fill = crop;
    if (width == 0 || height == 0 || getWidth() == 0 || getHeight() == 0) return;
    float ratio = (float) width / height * getHeight() / getWidth();
    Matrix m = new Matrix();
    if ((ratio > 1) == fill) m.setScale(ratio, 1, getWidth() / 2f, getHeight() / 2f);
    else m.setScale(1, 1 / ratio, getWidth() / 2f, getHeight() / 2f);
    setTransform(m);
  }

  @Override
  public void onSurfaceTextureAvailable(SurfaceTexture texture, int w, int h) {
    surface = new Surface(texture);
    if (decoder != null) {
      try {
        decoder.setSurface(surface);
        fit(fill);
      } catch (IllegalStateException e) {
        reject(decoder);
      }
    } else if (source != null) prepare();
  }

  @Override
  public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
    if (decoder != null) {
      try {
        decoder.setSurface(null);
      } catch (IllegalStateException ignored) {
      }
    }
    if (surface != null) surface.release();
    surface = null;
    return true;
  }

  @Override
  public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int w, int h) {
    fit(fill);
  }

  @Override
  public void onSurfaceTextureUpdated(SurfaceTexture texture) {
    markFrame();
  }

  private void markFrame() {
    lastFrame = SystemClock.elapsedRealtime();
    if (prepared && !visible && decoder != null && width > 0 && height > 0) {
      visible = true;
      listener.frame();
      if (stalled) listener.buffering(true);
    }
  }

  void open(VideoSources.Clip clip) {
    clear();
    source = clip;
    if (surface != null) prepare();
  }

  private void prepare() {
    try {
      MediaPlayer next = new MediaPlayer();
      decoder = next;
      next.setSurface(surface);
      next.setVolume(0f, 0f);
      next.setOnErrorListener(
          (p, what, extra) -> {
            reject(p);
            return true;
          });
      next.setOnVideoSizeChangedListener(
          (p, w, h) -> {
            if (p != decoder || w == 0 || h == 0) return;
            width = w;
            height = h;
            fit(fill);
          });
      next.setOnInfoListener(
          (p, what, extra) -> {
            if (p != decoder) return true;
            if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) markFrame();
            if (what == MediaPlayer.MEDIA_INFO_BUFFERING_START
                || what == MediaPlayer.MEDIA_INFO_BUFFERING_END) {
              boolean waiting = what == MediaPlayer.MEDIA_INFO_BUFFERING_START;
              if (stalled != waiting) {
                stalled = waiting;
                lastFrame = SystemClock.elapsedRealtime();
                listener.buffering(stalled);
              }
            }
            return true;
          });
      next.setOnSeekCompleteListener(
          p -> {
            if (p == decoder) seeking = false;
          });
      next.setOnCompletionListener(
          p -> {
            if (p != decoder) return;
            playing = false;
            if (audio.duration - audio.position() > 1800 && audio.isPlaying()) reject(p);
          });
      next.setOnPreparedListener(
          p -> {
            if (p != decoder) return;
            try {
              p.setVolume(0f, 0f);
              width = p.getVideoWidth();
              height = p.getVideoHeight();
              if (width == 0 || height == 0) {
                boolean picture = false;
                for (MediaPlayer.TrackInfo info : p.getTrackInfo())
                  if (info.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO)
                    picture = true;
                if (!picture) {
                  reject(p);
                  return;
                }
              }
              prepared = true;
              fit(fill);
              int at = audio.position();
              if (at > 0 || !audio.isPlaying()) seek(at);
              sync();
            } catch (RuntimeException e) {
              reject(p);
            }
          });
      if (source.url.startsWith("/")) {
        try (FileInputStream in = new FileInputStream(source.url)) {
          next.setDataSource(in.getFD());
        }
      } else next.setDataSource(source.url);
      next.prepareAsync();
    } catch (IOException | RuntimeException invalid) {
      reject(decoder);
    }
  }

  private void reject(MediaPlayer broken) {
    if (broken != decoder) return;
    prepared = false;
    post(
        () -> {
          if (broken != decoder || source == null) return;
          clear();
          listener.rejected();
        });
  }

  void seek(int at) {
    if (!prepared) return;
    try {
      lastSeek = SystemClock.elapsedRealtime();
      seeking = true;
      decoder.seekTo(at, MediaPlayer.SEEK_CLOSEST);
    } catch (IllegalStateException e) {
      reject(decoder);
    }
  }

  void sync() {
    if (!prepared) return;
    try {
      boolean requested = audio.isPlaying();
      if (requested != playing) {
        if (requested) decoder.start();
        else decoder.pause();
        playing = requested;
        lastFrame = SystemClock.elapsedRealtime();
      }
      // A decoder can stop producing frames without reporting a buffering event.
      // Pauses and an explicitly reported stall use their own state transitions.
      long now = SystemClock.elapsedRealtime();
      if (playing && visible && !stalled && now - lastFrame > 8000) {
        reject(decoder);
        return;
      }
      long since = now - lastSeek;
      if (visible
          && !stalled
          && (!seeking || since > 6000)
          && since > 2500
          && Math.abs(audio.position() - decoder.getCurrentPosition()) > 850)
        seek(audio.position());
    } catch (IllegalStateException e) {
      reject(decoder);
    }
  }

  void clear() {
    source = null;
    prepared = playing = visible = stalled = seeking = false;
    width = height = 0;
    lastSeek = 0;
    MediaPlayer old = decoder;
    decoder = null;
    if (old != null) old.release();
  }
}
