import { createMemo, createSignal, createEffect, For, Show } from "solid-js";
import { store, t } from "@stores";
import {
  addToCollection,
  getCollection,
  getCollectionsKeys,
  CACHED_COLLECTION,
  fetchCollection,
} from "@modules/library";
import { getTrack } from "@modules/trackStore";
import { offlineJobs, offlineBytes } from "@modules/offline";
import { isTopicAuthor } from "@utils";
import StreamItem from "@components/StreamItem";

export default function Activity() {
  const [bytes, setBytes] = createSignal<number | null>(null);
  const visible = () =>
    store.config.cachingMode !== "off" && store.config.librarySections.cached;
  createEffect(
    () => [visible(), store.libraryUpdated],
    () => {
      if (!visible()) return;
      let current = true;
      void offlineBytes()
        .then((size) => {
          if (current) setBytes(size);
        })
        .catch(() => {
          if (current) setBytes(null);
        });
      return () => {
        current = false;
      };
    },
  );
  const recent = createMemo(() => {
    void store.libraryUpdated;
    const saved = new Map<string, string>();
    const sections = store.config.librarySections;
    for (const key of getCollectionsKeys()) {
      if (key === "history" || sections[key as keyof typeof sections] === false)
        continue;
      for (const id of getCollection(key)) saved.set(id, key);
    }
    const ordered = [
      ...new Set([...store.drawer.recentSaves, ...saved.keys()]),
    ];
    const items: TrackItem[] = [];
    for (const id of ordered) {
      const track = getTrack(id);
      if (!track || !saved.has(id)) continue;
      items.push({
        ...track,
        context: { src: "collection", id: saved.get(id)! },
      });
      if (items.length === 5) break;
    }
    return items;
  });
  return (
    <>
      <Show when={visible()}>
        <div class="offline-activity">
          <button
            class="offline-summary"
            type="button"
            onClick={() => fetchCollection(CACHED_COLLECTION)}
          >
            <i class="ri-thunderstorms-line" aria-hidden="true" />
            <strong>{t("offline_storage")}</strong>
            <span>
              {bytes() === null
                ? "—"
                : new Intl.NumberFormat(store.locale, {
                    maximumFractionDigits: 1,
                  }).format((bytes() || 0) / 1048576) + " MB"}
            </span>
            <i aria-hidden="true" class="ri-arrow-right-s-line" />
          </button>
          <For each={Object.entries(offlineJobs())}>
            {([id, job]) => (
              <div class="transfer-row">
                <span class="truncate">{getTrack(id)?.title || id}</span>
                <Show
                  when={job.status === "saving"}
                  fallback={
                    <button
                      type="button"
                      onClick={() => {
                        const track = getTrack(id);
                        if (track) addToCollection(CACHED_COLLECTION, [track]);
                      }}
                    >
                      {t("search_retry")}
                    </button>
                  }
                >
                  <progress
                    value={job.percent}
                    max="100"
                    aria-label={t("offline_saving")}
                  />
                </Show>
              </div>
            )}
          </For>
        </div>
      </Show>
      <Show
        when={recent().length}
        fallback={
          <div class="save-guide">
            <h2>{t("save_guide")}</h2>
            <p>{t("save_hint")}</p>
          </div>
        }
      >
        <div class="recent-saves">
          <h2>{t("library_recent_saves")}</h2>
          <For each={recent()}>
            {(item) => (
              <StreamItem
                {...item}
                type={isTopicAuthor(item.author) ? "song" : "video"}
              />
            )}
          </For>
        </div>
      </Show>
    </>
  );
}
