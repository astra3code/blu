import { createSignal, lazy, Show } from "solid-js";
import { stripTopic, playerTitle, convertSStoHHMMSS } from "@utils";
import { playbackFailed } from "@modules/playback";
import { store, setStore, t, playNext, playPrev } from "@stores";
import { LikeButton, PlayButton, PlayNextButton } from "./MediaPartials";
import { beginSwipe } from "@modules/swipe";
const MediaArtwork = lazy(
  () => import("@components/MediaPartials/MediaArtwork"),
);

export default function MiniPlayer() {
  const [preview, setPreview] = createSignal<number | null>(null);
  const duration = () =>
    Number.isFinite(store.player.fullDuration) ? store.player.fullDuration : 0;
  const elapsed = () => preview() ?? store.player.currentTime;
  function expand() {
    setStore((s) => {
      s.nav.player.state = true;
    });
    requestAnimationFrame(() =>
      document.querySelector(".left-panel")?.scrollIntoView({
        behavior: matchMedia("(prefers-reduced-motion: reduce)").matches
          ? "instant"
          : "smooth",
      }),
    );
  }
  return (
    <div class="miniplayer">
      <div
        class="mini-info"
        onClick={(e) => {
          if (!(e.target as HTMLElement).closest("button")) expand();
        }}
        onPointerDown={(e) =>
          beginSwipe(e, (left) => {
            if (left) {
              if (store.queue.list.length) playNext();
            } else playPrev();
          })
        }
      >
        <Show when={store.config.loadImage}>
          <MediaArtwork />
        </Show>
        <button type="button" class="open-player" onClick={expand}>
          <strong>
            {playerTitle(
              store.player.stream.title,
              store.player.stream.author,
            ) || store.player.status}
          </strong>
          <span>
            {playbackFailed()
              ? t("player_retry_hint")
              : stripTopic(store.player.stream.author)}
          </span>
        </button>
      </div>
      <LikeButton />
      <PlayButton compact />
      <PlayNextButton compact />
      <input
        type="range"
        class="mini-seek"
        aria-label={t("player_position")}
        min="0"
        max={duration()}
        disabled={!duration()}
        value={elapsed()}
        aria-valuetext={convertSStoHHMMSS(elapsed())}
        style={{
          "--played": duration()
            ? Math.min(100, (100 * elapsed()) / duration()) + "%"
            : "0%",
        }}
        onInput={(e) => setPreview(e.currentTarget.valueAsNumber)}
        onChange={(e) => {
          const at = e.currentTarget.valueAsNumber;
          store.player.audio.currentTime = at;
          setStore((s) => {
            s.player.currentTime = at;
          });
          setPreview(null);
        }}
        onPointerCancel={() => setPreview(null)}
        onBlur={() => setPreview(null)}
      />
      <Show when={preview() !== null}>
        <output>{convertSStoHHMMSS(elapsed())}</output>
      </Show>
    </div>
  );
}
