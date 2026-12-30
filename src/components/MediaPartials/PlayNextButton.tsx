import { playNext, t, store } from "@stores";

export default function PlayNextButton(props: { compact?: boolean }) {
  return (
    <button
      aria-label={t("player_play_next")}
      class="ri-skip-forward-fill"
      type="button"
      id={props.compact ? undefined : "playNextButton"}
      disabled={!store.queue.list.length}
      onClick={playNext}
    />
  );
}
