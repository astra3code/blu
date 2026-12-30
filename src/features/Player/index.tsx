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
import { MediaDetails } from "@components/MediaPartials";
import { store, params, setStore, setConfig, t, updateParam } from "@stores";
import { type PlayerBackground } from "@config";
import { playbackFailed } from "@modules/playback";
import { expandPlayer } from "@components/HeaderNav";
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

  // Background layers are a music-only feature, videos always stay bare.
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

  function minimize() {
    if (showLyrics()) {
      setShowLyrics(false);
      return;
    }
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
      class={["bg-" + background()]}
      ref={playerSection}
      onClick={handleRailClick}
    >
      <Show when={showBg()}>
        <div class="bg-image" />
        <div class="bg-pane" />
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

      <article>
        <Show
          when={
            store.player.isWatching &&
            !store.player.isMusic &&
            "adaptiveFormats" in store.player.data &&
            !playbackFailed()
          }
        >
          <Video />
        </Show>

        <Show when={showLyrics() && store.player.isMusic}>
          <Lyrics onClose={() => setShowLyrics(false)} />
        </Show>

        <Show
          when={
            (!store.player.isWatching || store.player.isMusic) &&
            store.config.loadImage &&
            !(showLyrics() && store.player.isMusic)
          }
        >
          <div class="cover-stage">
            <MediaArtwork />
          </div>
        </Show>

        <MediaDetails />

        <Show
          when={
            !store.player.isWatching || store.player.isMusic || playbackFailed()
          }
        >
          <Controls showLyrics={showLyrics} setShowLyrics={setShowLyrics} />
        </Show>
      </article>
    </section>
  );
}
