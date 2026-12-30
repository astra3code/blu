import { PlayButton, PlayNextButton } from "@components/MediaPartials";
import {
  store,
  setStore,
  playPrev,
  shuffleQueue,
  setVolume,
  updateParam,
  t,
} from "@stores";
import { VOLUME_PRESETS } from "@config";
import {
  convertSStoHHMMSS,
  setSavedProgress,
  removeSavedProgress,
} from "@utils";
import { Accessor, createSignal, For, onSettled, Setter, Show } from "solid-js";

export default function (_: {
  showLyrics: Accessor<boolean>;
  setShowLyrics: Setter<boolean>;
}) {
  let slider!: HTMLInputElement;
  const [preview, setPreview] = createSignal<number | null>(null);
  const elapsed = () => preview() ?? store.player.currentTime;
  const duration = () =>
    Number.isFinite(store.player.fullDuration) ? store.player.fullDuration : 0;
  const percent = () =>
    duration() ? Math.min(100, (elapsed() / duration()) * 100) + "%" : "0%";

  onSettled(() => {
    const stop = (e: Event) => e.stopPropagation();
    ["touchstart", "touchmove", "touchend"].forEach((type) => {
      slider.addEventListener(type, stop);
    });
    return () => {
      ["touchstart", "touchmove", "touchend"].forEach((type) => {
        slider.removeEventListener(type, stop);
      });
    };
  });

  function updatePositionState() {
    if ("mediaSession" in navigator)
      import("@modules/mediaSession").then((m) =>
        m.updateMediaSessionPosition(),
      );
  }

  return (
    <>
      <div class="slider">
        <span>{convertSStoHHMMSS(elapsed())}</span>
        <div class="wave" style={{ "--position": percent() }}>
          <input
            type="range"
            aria-label={t("player_position")}
            aria-valuetext={convertSStoHHMMSS(elapsed())}
            value={elapsed()}
            max={duration()}
            disabled={!duration()}
            ref={slider}
            onInput={() => setPreview(slider.valueAsNumber)}
            onChange={() => {
              const at = slider.valueAsNumber;
              store.player.audio.currentTime = at;
              setStore((s) => {
                s.player.currentTime = at;
              });
              setPreview(null);
              updatePositionState();
            }}
            onPointerCancel={() => setPreview(null)}
            onBlur={() => setPreview(null)}
          />
        </div>
        <span>{convertSStoHHMMSS(duration())}</span>
      </div>

      <div class="mainShelf">
        <button
          type="button"
          class="ri-shuffle-line"
          aria-label={t("queue_shuffle")}
          disabled={store.queue.list.length < 2}
          onClick={shuffleQueue}
        />
        <button
          aria-label={t("player_play_previous")}
          class="ri-skip-back-fill"
          id="playPrevButton"
          disabled={!store.queue.history.length}
          onClick={playPrev}
        />
        <PlayButton />
        <PlayNextButton />
        <button
          aria-label={t("player_loop")}
          aria-pressed={store.player.loop ? "true" : "false"}
          class="ri-repeat-fill"
          onClick={() => {
            const newLoopState = !store.player.loop;
            store.player.audio.loop = newLoopState;
            setStore((s) => {
              s.player.loop = newLoopState;
            });
          }}
        />
      </div>

      <div class="bottomShelf">
        <select
          id="playSpeed"
          aria-label={t("player_speed")}
          value={store.player.playbackRate.toFixed(2)}
          onChange={(e) => {
            const ref = e.target;
            const speed = parseFloat(ref.value);
            store.player.audio.playbackRate = speed;
            setStore((s) => {
              s.player.playbackRate = speed;
            });
            updatePositionState();
            ref.blur();
          }}
        >
          <option value="0.25">0.25x</option>
          <option value="0.33">0.33x</option>
          <option value="0.50">0.50x</option>
          <option value="0.75">0.75x</option>
          <option value="0.87">0.87x</option>
          <option value="1.00">1.00x</option>
          <option value="1.25">1.25x</option>
          <option value="1.50">1.50x</option>
          <option value="1.75">1.75x</option>
          <option value="2.00">2.00x</option>
          <option value="2.50">2.50x</option>
          <option value="3.00">3.00x</option>
          <option value="3.50">3.50x</option>
          <option value="4.00">4.00x</option>
        </select>

        <button
          aria-label={t("player_seek_backward")}
          class="ri-replay-15-line"
          id="seekBwdButton"
          onClick={() => {
            store.player.audio.currentTime -= 15;
          }}
        />
        <Show when={store.player.isMusic}>
          <button
            type="button"
            class="lyrics-toggle"
            aria-label={t("player_lyrics")}
            aria-pressed={_.showLyrics() ? "true" : "false"}
            onClick={() => _.setShowLyrics(!_.showLyrics())}
          >
            <span>{t("player_lyrics")}</span>
            <i class="ri-arrow-right-s-line" aria-hidden="true" />
            <i class="ri-music-2-line" aria-hidden="true" />
          </button>
        </Show>
        <Show when={!store.player.isMusic}>
          <button
            aria-label={t("actions_menu_watch_video")}
            class="ri-video-line"
            onClick={() =>
              setStore((s) => {
                s.player.isWatching = true;
              })
            }
          />

          <button
            aria-pressed={store.player.saveProgress ? "true" : "false"}
            aria-label={t("player_save_progress")}
            class={
              store.player.saveProgress
                ? "ri-signpost-fill"
                : "ri-signpost-line"
            }
            onClick={() => {
              const id = store.player.stream.id;
              if (store.player.saveProgress) {
                setStore((s) => {
                  s.player.saveProgress = false;
                });
                updateParam("t");
                updateParam("s");
                if (id) removeSavedProgress(id);
              } else {
                setStore((s) => {
                  s.player.saveProgress = true;
                });
                if (id) {
                  updateParam("s", id);
                  setSavedProgress(id, store.player.currentTime);
                }
                updateParam("t", store.player.currentTime.toString());
              }
            }}
          />
        </Show>

        <button
          aria-label={t("player_seek_forward")}
          class="ri-forward-15-line"
          id="seekFwdButton"
          onClick={() => {
            store.player.audio.currentTime += 15;
          }}
        />
        <select
          id="volumeChanger"
          aria-label={t("player_volume")}
          value={store.player.volume}
          onChange={(e) => {
            setVolume(parseFloat(e.target.value));
            e.target.blur();
          }}
        >
          <For each={VOLUME_PRESETS}>
            {(preset) => <option value={preset / 100}>{preset}%</option>}
          </For>
        </select>
      </div>
    </>
  );
}
