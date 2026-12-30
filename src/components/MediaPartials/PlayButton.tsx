import { playOrRetry, playbackFailed } from "@modules/playback";
import { store, t } from "@stores";

export default function (props: { compact?: boolean }) {
  const icons = {
    playing: "ri-pause-circle-fill",
    none: "ri-play-circle-fill",
    paused: "ri-play-circle-fill",
    loading: "ri-loader-3-line loading-spinner",
  };

  return (
    <button
      class={
        playbackFailed() ? "ri-refresh-line" : icons[store.player.playbackState]
      }
      title={playbackFailed() ? t("player_retry") : undefined}
      type="button"
      id={props.compact ? undefined : "playButton"}
      onClick={() => {
        const { stream, playbackState, audio } = store.player;
        if (stream.id && playbackState === "playing") audio.pause();
        else void playOrRetry();
      }}
      aria-label={t(
        playbackFailed()
          ? "player_retry"
          : store.player.playbackState === "playing"
            ? "player_pause"
            : "player_play_button",
      )}
    />
  );
}
