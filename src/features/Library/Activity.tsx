import { createMemo, For, Show } from "solid-js";
import { store, t } from "@stores";
import { getCollection, getCollectionsKeys } from "@modules/library";
import { getTrack } from "@modules/trackStore";

import { isTopicAuthor } from "@utils";
import StreamItem from "@components/StreamItem";

export default function Activity() {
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
