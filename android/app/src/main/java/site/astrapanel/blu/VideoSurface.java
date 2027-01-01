package site.astrapanel.blu;

import android.content.Context;
import android.graphics.Matrix;
import android.net.Uri;
import android.view.TextureView;
import androidx.media3.common.*;
import androidx.media3.datasource.*;
import androidx.media3.exoplayer.*;
import androidx.media3.exoplayer.source.*;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import java.io.File;

/** One player owns the video clock, audio output and the surface, including split renditions. */
@androidx.media3.common.util.UnstableApi
final class VideoSurface extends TextureView implements Playback.Video {
  interface Listener {
    default void tracksReady() {}

    void frame(int height);

    void buffering(boolean waiting);

    void rejected(int reason);

    void ended();

    void restart();
  }

  private final Listener listener;
  private final Playback session;
  private ExoPlayer decoder;
  private final java.util.function.Supplier<ExoPlayer> factory;
  private boolean started, ready, rendered, wantsPlay, fill;
  private int at;
  private float ratio;

  VideoSurface(
      Context c,
      Playback session,
      Listener listener,
      java.util.function.Supplier<ExoPlayer> factory) {
    super(c);
    this.factory = factory;
    this.session = session;
    this.listener = listener;
    setOpaque(false);
  }

  static MediaSource source(Context context, VideoSources.Clip clip) {
    DefaultHttpDataSource.Factory http =
        new DefaultHttpDataSource.Factory()
            .setUserAgent("Blu/1.6 (Android)")
            .setConnectTimeoutMs(4000)
            .setReadTimeoutMs(6500)
            .setAllowCrossProtocolRedirects(false);
    ProgressiveMediaSource.Factory factory =
        new ProgressiveMediaSource.Factory(new DefaultDataSource.Factory(context, http))
            .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(0));
    Uri uri = clip.url.startsWith("/") ? Uri.fromFile(new File(clip.url)) : Uri.parse(clip.url);
    MediaSource picture = factory.createMediaSource(MediaItem.fromUri(uri));
    if (clip.soundtrack == null) return picture;
    MediaSource sound = factory.createMediaSource(MediaItem.fromUri(clip.soundtrack));
    return new MergingMediaSource(true, true, picture, sound);
  }

  static ExoPlayer create(Context context) {
    return new ExoPlayer.Builder(
            context, new DefaultRenderersFactory(context).setEnableDecoderFallback(true))
        .setUsePlatformDiagnostics(false)
        .setLoadControl(
            new DefaultLoadControl.Builder().setBufferDurationsMs(5000, 22000, 550, 1500).build())
        .build();
  }

  void open(VideoSources.Clip clip) {
    clear();
    if (!session.owns(this)) return;
    try {
      Context context = getContext().getApplicationContext();
      ExoPlayer next = factory.get();
      decoder = next;
      // The service handles audio focus, system controls and unplug events in both modes.
      next.setAudioAttributes(AudioAttributes.DEFAULT, false);
      next.setVideoTextureView(this);
      next.addListener(
          new Player.Listener() {
            @Override
            public void onVideoSizeChanged(VideoSize size) {
              if (next != decoder || size.height <= 0) return;
              ratio = size.width * size.pixelWidthHeightRatio / size.height;
              fit(fill);
            }

            @Override
            public void onTracksChanged(Tracks tracks) {
              if (next == decoder
                  && !started
                  && tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)
                  && tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) listener.tracksReady();
            }

            @Override
            public void onRenderedFirstFrame() {
              if (next != decoder) return;
              rendered = true;
              startIfReady(next);
            }

            @Override
            public void onPlaybackStateChanged(int state) {
              if (next != decoder) return;
              ready = state == Player.STATE_READY;
              if (state == Player.STATE_ENDED) {
                if (!started) reject(next, R.string.video_stream_failed);
                else listener.ended();
              } else if (ready) {
                if (started) listener.buffering(false);
                else startIfReady(next);
              } else if (state == Player.STATE_BUFFERING && started) listener.buffering(true);
            }

            @Override
            public void onPlayerError(PlaybackException error) {
              if (next != decoder) return;
              int reason = R.string.video_stream_failed;
              if (error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                  || error.errorCode == PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE)
                reason = R.string.video_link_failed;
              else if (error.errorCode >= 4000 && error.errorCode < 5000)
                reason = R.string.video_decode_failed;
              else if (error.errorCode
                  == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)
                reason = R.string.video_timed_out;
              reject(next, reason);
            }
          });
      next.setMediaSource(source(context, clip), at);
      // Prepare paused. Audio cannot start behind the poster, even on a slow decoder.
      next.prepare();
    } catch (RuntimeException badSource) {
      reject(decoder, R.string.video_stream_failed);
    }
  }

  private void startIfReady(ExoPlayer next) {
    if (started || !ready || next != decoder) return;
    Tracks tracks = next.getCurrentTracks();
    if (!tracks.isTypeSelected(C.TRACK_TYPE_VIDEO)) {
      reject(next, R.string.video_decode_failed);
      return;
    }
    if (!tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)) {
      reject(next, R.string.video_no_sound);
      return;
    }
    if (!rendered) return;
    started = true;
    listener.frame(next.getVideoSize().height);
    if (next == decoder) next.setPlayWhenReady(wantsPlay);
  }

  private void reject(ExoPlayer broken, int reason) {
    if (broken != decoder) return;
    // Let Media3 finish delivering the event before replacing the source.
    post(
        () -> {
          if (broken != decoder || !session.owns(this)) return;
          clear();
          listener.rejected(reason);
        });
  }

  @Override
  public void retry() {
    listener.restart();
  }

  @Override
  public void setPlaying(boolean play) {
    wantsPlay = play;
    if (started && decoder != null) decoder.setPlayWhenReady(play);
  }

  @Override
  public int position() {
    if (started && decoder != null)
      at = (int) Math.min(Integer.MAX_VALUE, Math.max(0, decoder.getCurrentPosition()));
    return at;
  }

  int duration() {
    long ms = decoder == null ? 0 : decoder.getDuration();
    return ms > 0 && ms <= Integer.MAX_VALUE ? (int) ms : 0;
  }

  @Override
  public void seek(int ms) {
    at = ms;
    if (decoder != null) decoder.seekTo(ms);
  }

  @Override
  public void clear() {
    position();
    ExoPlayer old = decoder;
    decoder = null;
    ready = started = rendered = false;
    if (old != null) {
      old.clearVideoTextureView(this);
      old.release();
    }
  }

  @Override
  protected void onSizeChanged(int w, int h, int oldW, int oldH) {
    super.onSizeChanged(w, h, oldW, oldH);
    fit(fill);
  }

  void fit(boolean crop) {
    fill = crop;
    if (ratio <= 0 || getWidth() == 0 || getHeight() == 0) return;
    float scale = ratio * getHeight() / getWidth();
    Matrix m = new Matrix();
    if ((scale > 1) == fill) m.setScale(scale, 1, getWidth() / 2f, getHeight() / 2f);
    else m.setScale(1, 1 / scale, getWidth() / 2f, getHeight() / 2f);
    setTransform(m);
  }
}
