import {
  createSignal,
  For,
  createEffect,
  createMemo,
  onCleanup,
  onSettled,
  Show,
} from "solid-js";
import { convertSStoHHMMSS, generateImageUrl } from "@utils";
import { store, setStore, setConfig, t } from "@stores";
import { playOrRetry, proxyHandler } from "@modules/playback";
import "./Video.css";

function resolveCaptionUrl(rawUrl: string, proxy: string): string | null {
  if (!rawUrl) return null;
  if (/^https?:\/\//i.test(rawUrl)) return rawUrl;
  if (!proxy) return null;
  return `${proxy}${rawUrl.startsWith("/") ? "" : "/"}${rawUrl}`;
}

export default function Video() {
  const [formats, setFormats] = createSignal<[string, string][]>([]);
  const [selectedUrl, setSelectedUrl] = createSignal("");
  const [selectedCaption, setSelectedCaption] = createSignal("");
  const [fill, setFill] = createSignal(false);
  const [fullscreen, setFullscreen] = createSignal(false);
  const [hidden, setHidden] = createSignal(false);
  const [buffering, setBuffering] = createSignal(true);
  const audio = store.player.audio;
  let watcher!: HTMLDivElement;
  let video!: HTMLVideoElement;
  let idle: ReturnType<typeof setTimeout>;
  let mounted = true;

  const playing = () => store.player.playbackState === "playing";
  const captionTracks = createMemo(() => {
    const raw = store.player.data as Invidious;
    if (!Array.isArray(raw.captions)) return [];
    return raw.captions.flatMap((c) => {
      const url = resolveCaptionUrl(c.url, raw.proxy || store.player.proxy);
      const code =
        c.language_code || (c as { languageCode?: string }).languageCode || "";
      return url
        ? [{ url, code, label: c.label || code || t("player_captions") }]
        : [];
    });
  });
  const positioned = new WeakSet<VTTCue>();
  function syncCaptions() {
    video.querySelectorAll("track").forEach((el) => {
      if (el.getAttribute("src") !== selectedCaption()) {
        el.track.mode = "disabled";
        return;
      }
      // Load without painting until the cue positions are ready.
      el.track.mode = "hidden";
      if (el.readyState !== HTMLTrackElement.LOADED) return;
      // Leave explicitly positioned WebVTT cues alone. Lift default subtitles
      // above our own controls, which the browser cannot account for.
      for (const cue of Array.from(el.track.cues || [])) {
        if (typeof VTTCue === "undefined" || !(cue instanceof VTTCue)) continue;
        if (cue.line !== "auto" && !positioned.has(cue)) continue;
        positioned.add(cue);
        cue.line = fullscreen() ? -6 : -4;
      }
      el.track.mode = "showing";
    });
  }

  // Audio owns transport, including the lock screen, queue and saved position.
  // Replacing a video source must never seek, pause or start the audio.
  function followAudio() {
    if (!mounted) return;
    if (audio.paused || audio.ended || document.hidden || audio.readyState < 3)
      video.pause();
    if (video.readyState < 1 || document.hidden) return;
    if (Math.abs(video.currentTime - audio.currentTime) > 0.08) {
      video.currentTime = audio.currentTime;
    }
    video.playbackRate = audio.playbackRate;
    if (
      video.paused &&
      !audio.paused &&
      !audio.ended &&
      audio.readyState >= 3
    ) {
      video.play().catch((error) => {
        if (mounted && error.name === "NotAllowedError") audioOnly();
      });
    }
  }

  function correctDrift() {
    if (video.paused || video.seeking || audio.paused || video.readyState < 2)
      return;
    const drift = audio.currentTime - video.currentTime;
    if (Math.abs(drift) > 0.6) {
      video.currentTime = audio.currentTime;
      return;
    }
    const rate = audio.playbackRate;
    const correction =
      Math.abs(drift) < 0.06 ? 0 : Math.max(-0.08, Math.min(0.08, drift / 2));
    const target = Math.min(16, Math.max(0.25, rate * (1 + correction)));
    if (Math.abs(video.playbackRate - target) > 0.005)
      video.playbackRate = target;
  }

  function togglePlay() {
    if (audio.paused) void playOrRetry();
    else audio.pause();
  }

  function reveal() {
    setHidden(false);
    clearTimeout(idle);
    idle = setTimeout(() => {
      if (
        mounted &&
        fullscreen() &&
        !audio.paused &&
        !watcher.matches(":focus-visible, :has(:focus-visible)")
      )
        setHidden(true);
    }, 3000);
  }

  function audioOnly() {
    if (!mounted) return;
    setStore((s) => {
      s.player.isWatching = false;
      s.snackbar = t("player_no_video");
    });
  }

  async function toggleFullscreen() {
    reveal();
    if (document.fullscreenElement === watcher) {
      await document.exitFullscreen().catch(() => {});
    } else if (fullscreen()) {
      setFullscreen(false);
    } else {
      try {
        await watcher.requestFullscreen();
      } catch {
        // Phones without the element fullscreen API can still expand in-app.
        if (mounted) setFullscreen(true);
      }
    }
  }

  function loadVideo(url: string) {
    if (!url) return;
    setBuffering(true);
    setSelectedUrl(url);
    delete video.dataset.retried;
    video.src = proxyHandler(url, true);
  }

  onSettled(() => {
    const events = [
      "playing",
      "pause",
      "seeking",
      "seeked",
      "ratechange",
      "waiting",
      "ended",
    ];
    const fullscreenChanged = () => {
      setFullscreen(document.fullscreenElement === watcher);
      reveal();
    };
    const escape = (e: KeyboardEvent) => {
      if (e.key === "Escape" && fullscreen() && !document.fullscreenElement)
        setFullscreen(false);
    };
    for (const name of events) audio.addEventListener(name, followAudio);
    audio.addEventListener("timeupdate", correctDrift);
    document.addEventListener("visibilitychange", followAudio);
    document.addEventListener("fullscreenchange", fullscreenChanged);
    document.addEventListener("keydown", escape);
    return () => {
      for (const name of events) audio.removeEventListener(name, followAudio);
      audio.removeEventListener("timeupdate", correctDrift);
      document.removeEventListener("visibilitychange", followAudio);
      document.removeEventListener("fullscreenchange", fullscreenChanged);
      document.removeEventListener("keydown", escape);
    };
  });
  onCleanup(() => {
    mounted = false;
    clearTimeout(idle);
    video.pause();
    video.removeAttribute("src");
    video.load();
  });

  createEffect(
    () => [selectedCaption(), fullscreen()],
    () => syncCaptions(),
  );
  createEffect(
    () => store.player.stream.id,
    () => {
      const raw = store.player.data as Invidious;
      const available =
        raw.adaptiveFormats?.filter(
          (f) => f.type.startsWith("video/") && f.url,
        ) || [];
      const playable = available.filter((f) => video.canPlayType(f.type));
      const sources = playable.length ? playable : available;
      const byQuality = new Map<string, string>();
      for (const f of sources) {
        const level = f.resolution || f.quality || "Auto";
        if (!byQuality.has(level)) byQuality.set(level, f.url);
      }
      const choices = Array.from(byQuality);
      setFormats(choices);
      setSelectedCaption("");
      const preferred =
        store.config.watchMode ||
        { worst: "144p", low: "240p", medium: "360p", high: "720p" }[
          store.config.quality
        ];
      const initial = byQuality.get(preferred) || choices[0]?.[1];
      if (initial) loadVideo(initial);
      else audioOnly();
    },
  );

  return (
    <div
      ref={watcher}
      class={[
        "watcher",
        {
          "video-full": fullscreen(),
          "controls-hidden": hidden() && playing(),
        },
      ]}
      onPointerMove={reveal}
      onFocusIn={reveal}
    >
      <video
        ref={video}
        muted
        playsinline
        preload="auto"
        crossorigin="anonymous"
        data-fit={fill() ? "cover" : "contain"}
        poster={
          store.config.loadImage
            ? generateImageUrl(store.player.stream.id, "mq")
            : undefined
        }
        onLoadedMetadata={() => {
          syncCaptions();
          followAudio();
        }}
        onCanPlay={() => {
          setBuffering(false);
          followAudio();
        }}
        onWaiting={() => setBuffering(true)}
        onPlaying={() => {
          setBuffering(false);
          reveal();
        }}
        onError={async () => {
          if (!mounted || !video.error || !video.src) return;
          const url = video.src;
          const { default: recover } =
            await import("@modules/audioErrorHandler");
          if (!mounted || video.src !== url) return;
          const retried = await recover(video);
          if (!retried && mounted && video.src === url) audioOnly();
        }}
      >
        <For each={captionTracks()}>
          {(c) => (
            <track
              kind="subtitles"
              src={c.url}
              srclang={c.code}
              label={c.label}
              onLoad={syncCaptions}
            />
          )}
        </For>
      </video>
      <button
        type="button"
        class="video-surface"
        tabindex="-1"
        aria-hidden="true"
        onClick={() => {
          if (!hidden() || !playing()) togglePlay();
          reveal();
        }}
      />
      <Show when={buffering()}>
        <i
          role="status"
          aria-label={t("loading")}
          class="video-loading ri-loader-3-line loading-spinner"
        />
      </Show>
      <div class="watcher-controls">
        <Show when={fullscreen()}>
          <div class="full-transport">
            <button
              type="button"
              class={playing() ? "ri-pause-circle-fill" : "ri-play-circle-fill"}
              aria-label={t(playing() ? "player_pause" : "player_play_button")}
              onClick={togglePlay}
            />
            <span>{convertSStoHHMMSS(store.player.currentTime)}</span>
            <input
              type="range"
              aria-label={t("player_position")}
              value={store.player.currentTime}
              max={store.player.fullDuration || 0}
              disabled={!store.player.fullDuration}
              onInput={(e) => {
                audio.currentTime = e.currentTarget.valueAsNumber;
                reveal();
              }}
            />
            <span>{convertSStoHHMMSS(store.player.fullDuration)}</span>
          </div>
        </Show>
        <label class="quality">
          <span>{formats().find((f) => f[1] === selectedUrl())?.[0]}</span>
          <i aria-hidden="true" class="ri-arrow-right-s-line" />
          <select
            aria-label={t("player_video_resolution")}
            value={selectedUrl()}
            onChange={(e) => {
              const select = e.currentTarget;
              if (select.value === selectedUrl()) return;
              if (store.config.watchMode)
                setConfig("watchMode", select.selectedOptions[0].text);
              loadVideo(select.value);
            }}
          >
            <For each={formats()}>
              {(f) => <option value={f[1]}>{f[0]}</option>}
            </For>
          </select>
        </label>
        <Show when={captionTracks().length}>
          <label class={["subtitles", { enabled: Boolean(selectedCaption()) }]}>
            <span aria-hidden="true">CC</span>
            <select
              aria-label={t("player_captions")}
              value={selectedCaption()}
              onChange={(e) => setSelectedCaption(e.currentTarget.value)}
            >
              <option value="">{t("player_captions_off")}</option>
              <For each={captionTracks()}>
                {(c) => <option value={c.url}>{c.label}</option>}
              </For>
            </select>
          </label>
        </Show>
        <button
          type="button"
          aria-pressed={fill() ? "true" : "false"}
          aria-label={t(fill() ? "player_fit" : "player_fill")}
          onClick={() => setFill(!fill())}
        >
          <svg aria-hidden="true" viewBox="0 0 24 24">
            <rect x="2" y="5" width="20" height="14" rx="2" />
            <path
              d={
                fill()
                  ? "M6 12h12m-9-3 3 3-3 3m6-6-3 3 3 3"
                  : "M6 12h12m-9-3-3 3 3 3m6-6 3 3-3 3"
              }
            />
          </svg>
        </button>
        <button
          type="button"
          class="tooltip-right"
          aria-label={t(
            fullscreen() ? "player_exit_fullscreen" : "player_fullscreen",
          )}
          onClick={toggleFullscreen}
        >
          <svg aria-hidden="true" viewBox="0 0 24 24">
            <path
              d={
                fullscreen()
                  ? "M3 8h5V3m13 5h-5V3M3 16h5v5m13-5h-5v5"
                  : "M3 8V3h5m13 5V3h-5M3 16v5h5m13-5v5h-5"
              }
            />
          </svg>
        </button>
      </div>
    </div>
  );
}
