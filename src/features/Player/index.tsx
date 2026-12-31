import {
  createEffect,
  createMemo,
  createSignal,
  lazy,
  onCleanup,
  onSettled,
  Show,
} from "solid-js";
import "./Player.css";
import { beginSwipe } from "@modules/swipe";
import { MediaDetails } from "@components/MediaPartials";
import {
  store,
  params,
  setStore,
  setConfig,
  t,
  updateParam,
  playPrev,
  playNext,
} from "@stores";
import { type PlayerBackground } from "@config";
import { playbackFailed } from "@modules/playback";
import { expandPlayer, handleNavClick } from "@components/HeaderNav";
import { generateImageUrl, stripTopic } from "@utils";
import { cssVar } from "@modules/theme";

const MediaArtwork = lazy(
  () => import("../../components/MediaPartials/MediaArtwork"),
);
const Lyrics = lazy(() => import("./Lyrics"));
const Video = lazy(() => import("./Video"));
const Controls = lazy(() => import("./Controls"));

export default function () {
  let playerSection!: HTMLDivElement;
  const [showLyrics, setShowLyrics] = createSignal(false);

  function updateBackgroundGeometry(progress: number) {
    if (!playerSection) return;
    const { offsetHeight, offsetWidth } = playerSection;
    if (offsetHeight === 0) {
      requestAnimationFrame(() => updateBackgroundGeometry(progress));
      return;
    }
    if (offsetWidth > offsetHeight) {
      const shift = Math.floor((offsetWidth - offsetHeight) * progress);
      cssVar("--player-bs", "100% auto");
      cssVar("--player-bp", `0 -${shift}px`);
    } else {
      const shift = Math.floor((offsetHeight - offsetWidth) * progress);
      cssVar("--player-bs", "auto 100%");
      cssVar("--player-bp", `-${shift}px 0`);
    }
  }

  onSettled(() => {
    setStore((s) => {
      s.nav.player.ref = playerSection;
    });
    const updateBg = () => {
      const current = background();
      if (current === "none") return;
      if (current.endsWith("-motion")) {
        const progress =
          store.player.fullDuration > 0
            ? store.player.currentTime / store.player.fullDuration
            : 0;
        updateBackgroundGeometry(progress);
      } else {
        updateBackgroundGeometry(0.5);
      }
    };
    updateBg();
    const ro = new ResizeObserver(updateBg);
    ro.observe(playerSection);
    return () => ro.disconnect();
  });

  let prevSaveProgress = store.player.saveProgress;
  createEffect(
    () => ({
      saveProgress: store.player.saveProgress,
      id: store.player.stream.id,
    }),
    ({ saveProgress, id }) => {
      if (saveProgress && id) {
        if (id.startsWith("nd:")) {
          updateParam("nd", id.slice(3));
        } else {
          updateParam("s", id);
        }
      } else if (!saveProgress && prevSaveProgress) {
        if (params.has("s")) updateParam("s");
        if (params.has("nd")) updateParam("nd");
      }
      prevSaveProgress = saveProgress;
    },
  );

  onCleanup(() => {
    if (!store.player.saveProgress) {
      updateParam("s");
      updateParam("nd");
    }
  });

  // The configurable artwork effects apply to music only.
  const background = createMemo<PlayerBackground>(() =>
    store.player.isMusic ? store.config.playerBackground : "none",
  );
  const showBg = () => background() !== "none";

  createEffect(
    () => ({ current: background(), artwork: store.player.mediaArtwork }),
    ({ current, artwork }) => {
      // Leaves --player-bg untouched while idle so nothing is painted per track.
      if (current === "none") return;
      cssVar("--player-bg", `url(${artwork})`);
      if (!current.endsWith("-motion")) {
        updateBackgroundGeometry(0.5);
      } else {
        updateBackgroundGeometry(0);
      }
    },
  );

  createEffect(
    () => store.player.isMusic,
    (music) => {
      if (!music) setShowLyrics(false);
    },
  );

  const hasVideo = createMemo(() => {
    if (store.player.isMusic || playbackFailed()) return false;
    const data = store.player.data as Partial<Invidious>;
    return (
      data.adaptiveFormats?.some(
        (f) => f.type.startsWith("video/") && !!f.url,
      ) ?? false
    );
  });
  const watching = () => hasVideo() && store.player.isWatching;
  function selectMode(video: boolean) {
    setStore((s) => {
      s.player.isWatching = video;
    });
    playerSection.scrollTop = 0;
  }

  function minimize() {
    if (showLyrics()) {
      setShowLyrics(false);
      return;
    }
    // On wide screens the video occupies both panes. Reveal the library
    // without interrupting the shared audio element.
    if (watching() && matchMedia("(orientation: landscape)").matches)
      selectMode(false);
    if (playerSection.closest(".player-expanded")) {
      setStore((s) => {
        s.nav.player.state = false;
      });
      requestAnimationFrame(() =>
        document
          .querySelector<HTMLElement>(".header-now-playing")
          ?.focus({ preventScroll: true }),
      );
      return;
    }
    const right = playerSection
      .closest("main")
      ?.querySelector<HTMLElement>(".right-panel");
    right?.scrollIntoView({ block: "nearest", inline: "start" });
  }

  function handleRailClick(e: MouseEvent) {
    const main = playerSection?.closest("main");
    if (!main?.classList.contains("player-compact")) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest("button, i, select, a, input")) return;
    expandPlayer();
  }

  return (
    <section
      id="playerSection"
      class={["bg-" + background(), { "video-mode": watching() }]}
      ref={playerSection}
      onClick={handleRailClick}
    >
      <Show when={showBg()}>
        <div class="bg-image" />
        <div class="bg-pane" />
      </Show>

      <Show when={watching() && store.config.loadImage}>
        <div class="video-wash" aria-hidden="true">
          <img alt="" src={store.player.mediaArtwork} crossorigin="anonymous" />
        </div>
      </Show>
      <header class="topShelf">
        <button
          type="button"
          class="player-back tooltip-left"
          aria-label={t(showLyrics() ? "close" : "player_minimize")}
          onClick={minimize}
        >
          <svg
            aria-hidden="true"
            viewBox="0 0 24 24"
            width="23"
            height="23"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="M20 12H4m7-7-7 7 7 7" />
          </svg>
        </button>
        <button
          type="button"
          class={[
            "player-compact-toggle tooltip-left",
            store.config.playerCompact
              ? "ri-arrow-right-s-line"
              : "ri-arrow-left-s-line",
          ]}
          aria-label={t(
            store.config.playerCompact ? "player_expand" : "player_minimize",
          )}
          onClick={() =>
            setConfig("playerCompact", !store.config.playerCompact)
          }
        />
        <p
          title={
            store.player.context.id
              ? t("player_from", store.player.context.id)
              : undefined
          }
        >
          {t(showLyrics() ? "player_lyrics" : "player_now_playing")}
        </p>
        <button
          type="button"
          class="player-more"
          aria-label={t("player_more")}
          aria-haspopup="dialog"
          disabled={!store.player.stream.id}
          onClick={() =>
            setStore((s) => {
              s.actionsMenu = s.player.stream;
            })
          }
        >
          <i aria-hidden="true" class="ri-more-2-fill" />
        </button>
      </header>

      <Show when={hasVideo()}>
        <div class="player-modes" role="group" aria-label={t("player_mode")}>
          <button
            type="button"
            aria-pressed={!watching() ? "true" : "false"}
            onClick={() => selectMode(false)}
          >
            <i aria-hidden="true" class="ri-music-2-line" />
            {t("player_audio")}
          </button>
          <button
            type="button"
            aria-pressed={watching() ? "true" : "false"}
            onClick={() => selectMode(true)}
          >
            <i aria-hidden="true" class="ri-video-line" />
            {t("player_video")}
          </button>
        </div>
      </Show>

      <article>
        <Show when={watching()}>
          <Video />
        </Show>

        <Show when={showLyrics() && store.player.isMusic}>
          <Lyrics onClose={() => setShowLyrics(false)} />
        </Show>

        <Show
          when={
            !watching() &&
            store.config.loadImage &&
            !(showLyrics() && store.player.isMusic)
          }
        >
          <div
            class="cover-stage"
            onPointerDown={(e) =>
              beginSwipe(e, (left) => (left ? playNext() : playPrev()))
            }
          >
            <MediaArtwork />
          </div>
        </Show>

        <MediaDetails />

        <Controls showLyrics={showLyrics} setShowLyrics={setShowLyrics} />
        <Show when={watching()}>
          <div class="up-next">
            <div class="next-header">
              <h2>{t("player_up_next")}</h2>
              <button
                type="button"
                onClick={() => {
                  minimize();
                  handleNavClick("queue");
                }}
              >
                <i aria-hidden="true" class="ri-order-play-fill" />
                {t("nav_queue")}
              </button>
            </div>
            <Show
              when={store.queue.list[0]}
              fallback={
                <div class="next-empty">
                  <span>{t("queue_empty")}</span>
                  <button
                    type="button"
                    onClick={() => {
                      minimize();
                      handleNavClick("search");
                    }}
                  >
                    {t("home_browse")}{" "}
                    <i aria-hidden="true" class="ri-arrow-right-s-line" />
                  </button>
                </div>
              }
            >
              {(next) => (
                <button type="button" class="next-track" onClick={playNext}>
                  <Show
                    when={
                      store.config.loadImage &&
                      (next().img || !next().id.startsWith("nd:"))
                    }
                  >
                    <img
                      alt=""
                      src={generateImageUrl(
                        next().img || next().id,
                        "mq",
                        true,
                      )}
                      onError={(e) => {
                        if (!e.currentTarget.src.endsWith("/logo/x192.png"))
                          e.currentTarget.src = "/logo/x192.png";
                      }}
                    />
                  </Show>
                  <span>
                    <strong class="truncate">{next().title}</strong>
                    <small class="truncate">{stripTopic(next().author)}</small>
                  </span>
                  <i aria-hidden="true" class="ri-skip-forward-fill" />
                </button>
              )}
            </Show>
          </div>
        </Show>
      </article>
    </section>
  );
}
