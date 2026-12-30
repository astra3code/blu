import { lazy, Show } from "solid-js";
import { stripTopic } from "@utils";
import { playbackFailed } from "@modules/playback";
import { store, setStore, t } from "@stores";
import { LikeButton, PlayButton, PlayNextButton } from "./MediaPartials";

const MediaArtwork = lazy(
  () => import("@components/MediaPartials/MediaArtwork"),
);

export default function () {
  return (
    <div
      class="miniplayer"
      onClick={(e) => {
        const target = e.target as HTMLElement;
        if (!target.closest("button:not(.open-player)")) {
          setStore((s) => {
            s.nav.player.state = true;
          });
          requestAnimationFrame(() => {
            const leftPanel = document.querySelector(".left-panel");
            leftPanel?.scrollIntoView({ behavior: "smooth" });
          });
        }
      }}
    >
      <progress
        aria-label={t("player_position")}
        value={(
          store.player.currentTime / store.player.fullDuration || 0
        ).toFixed(3)}
      ></progress>
      <Show when={store.config.loadImage}>
        <MediaArtwork />
      </Show>
      <button type="button" class="open-player">
        <strong>{store.player.stream.title || store.player.status}</strong>
        <span>
          {playbackFailed()
            ? t("player_retry_hint")
            : stripTopic(store.player.stream.author || "")}
        </span>
      </button>
      <PlayButton />
      <Show when={store.queue.list.length} fallback={<LikeButton />}>
        <PlayNextButton />
      </Show>
    </div>
  );
}
