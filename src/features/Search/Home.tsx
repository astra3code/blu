import { createMemo, For, Show } from "solid-js";
import { t, store } from "@stores";
import {
  getCollection,
  fetchCollection,
  RESERVED_COLLECTIONS,
} from "@modules/library";
import { getTrack } from "@modules/trackStore";
import { getCachedTrackIdsSync } from "@modules/audioCache";
import { convertSStoHHMMSS, getSavedProgress, parseDuration } from "@utils";
import StreamItem from "@components/StreamItem";

export default function Home(props: { openHelp: () => void }) {
  const recent = createMemo(() => {
    void store.libraryUpdated;
    if (!store.config.history || !store.config.librarySections.history)
      return [];
    return getCollection("history")
      .slice(0, 12)
      .flatMap((id) => {
        const item = getTrack(id);
        return item ? [item] : [];
      });
  });
  const resume = createMemo(() => {
    for (const item of recent()) {
      if (item.id === store.player.stream.id) continue;
      const at = getSavedProgress(item.id);
      const total = parseDuration(item.duration || "");
      if (at && at < total - 2) return { item, at, total };
    }
  });
  const shortcuts = createMemo(() => {
    void store.libraryUpdated;
    const sections = store.config.librarySections;
    return (["cached", "listenLater", "favorites"] as const).flatMap((id) => {
      if (
        !sections[id] ||
        (id === "cached" && store.config.cachingMode === "off")
      )
        return [];
      const count = (
        id === "cached" ? getCachedTrackIdsSync() : getCollection(id)
      ).length;
      return count ? [{ id, count }] : [];
    });
  });
  const entries = createMemo(() =>
    recent()
      .filter((item) => item.id !== resume()?.item.id)
      .slice(0, 5),
  );
  const historyContext = { src: "collection", id: "history" } as const;

  return (
    <>
      <Show when={resume()}>
        {(saved) => (
          <div class="continue-card">
            <h2>{t("home_continue")}</h2>
            <StreamItem
              {...saved().item}
              resume
              type="video"
              context={historyContext}
            />
            <div class="listening-progress">
              <progress
                value={saved().at}
                max={saved().total}
                aria-label={t("player_position")}
              />
              <span>
                {t(
                  "home_remaining",
                  convertSStoHHMMSS(saved().total - saved().at),
                )}
              </span>
            </div>
          </div>
        )}
      </Show>
      <Show when={!recent().length && !shortcuts().length}>
        <div class="welcome">
          <div class="sound-mark" aria-hidden="true">
            <For each={[12, 22, 36, 18, 30, 46, 26, 14, 24, 12]}>
              {(height) => <span style={{ height: height + "px" }} />}
            </For>
          </div>
          <h2>{t("home_start")}</h2>
          <p>{t("home_intro")}</p>
          <div class="welcome-actions">
            <button
              type="button"
              onClick={() =>
                document.querySelector<HTMLInputElement>(".superInput")?.focus()
              }
            >
              <i class="ri-search-2-line" aria-hidden="true" />
              {t("home_search")}
            </button>
            <button
              type="button"
              onClick={async () =>
                (await import("@modules/importYouTubePlaylist")).default()
              }
            >
              <i class="ri-import-line" aria-hidden="true" />
              {t("library_import_yt_playlist")}
            </button>
          </div>
          <button
            type="button"
            class="home-link"
            onClick={() => props.openHelp()}
          >
            {t("about_learn_more")}
          </button>
        </div>
      </Show>
      <Show when={shortcuts().length}>
        <div>
          <h2>{t("library_quick_access")}</h2>
          <div class="home-shortcuts">
            <For each={shortcuts()}>
              {(item) => (
                <button type="button" onClick={() => fetchCollection(item.id)}>
                  <i
                    aria-hidden="true"
                    class={RESERVED_COLLECTIONS[item.id][0]}
                  />
                  <span>
                    {t(
                      item.id === "cached"
                        ? "home_offline"
                        : RESERVED_COLLECTIONS[item.id][1],
                    )}
                  </span>
                  <strong>{item.count}</strong>
                </button>
              )}
            </For>
          </div>
        </div>
      </Show>
      <Show when={entries().length}>
        <div>
          <div class="recent-heading">
            <h2>{t("nd_sort_played")}</h2>
            <button
              type="button"
              class="home-link"
              onClick={() => fetchCollection("history")}
            >
              {t("library_history")}
            </button>
          </div>
          <For each={entries()}>
            {(item) => (
              <StreamItem {...item} type="video" context={historyContext} />
            )}
          </For>
        </div>
      </Show>
    </>
  );
}
