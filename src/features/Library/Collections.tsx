import { For, createMemo } from "solid-js";
import { t, store } from "@stores";
import { getCachedTrackIdsSync } from "@modules/audioCache";
import { type LibrarySectionKey } from "@config";
import {
  CACHED_COLLECTION,
  DISCOVERY_COLLECTION,
  fetchCollection,
  getCollectionsKeys,
  getCollection,
  getMeta,
  RESERVED_COLLECTIONS,
} from "@modules/library";

export default function (props: {
  scope: "quickAccess" | "myCollections";
  sort: "name" | "modified";
}) {
  // Reserved collection names match their librarySections key, so the
  // per-section toggles in the configure modal drive visibility directly.
  const isCollectionVisible = (item: string) => {
    const sections = store.config.librarySections;
    return item in sections
      ? Boolean(sections[item as LibrarySectionKey])
      : true;
  };

  const visibleCollections = createMemo(() => {
    void store.libraryUpdated;
    return getCollectionsKeys()
      .filter((item) =>
        props.scope === "quickAccess"
          ? item in RESERVED_COLLECTIONS
          : !(item in RESERVED_COLLECTIONS),
      )
      .filter((item) =>
        props.scope === "quickAccess" ? isCollectionVisible(item) : true,
      );
  });

  const sortedCollections = createMemo(() => {
    const keys = visibleCollections();
    if (props.sort === "name") {
      return [...keys].sort((a, b) => a.localeCompare(b));
    }
    const meta = getMeta();
    return [...keys].sort((a, b) => (meta[b] || 0) - (meta[a] || 0));
  });

  const showCached = createMemo(
    () =>
      props.scope === "quickAccess" &&
      store.config.cachingMode !== "off" &&
      store.config.librarySections.cached,
  );

  const showDiscovery = createMemo(
    () =>
      props.scope === "quickAccess" && store.config.librarySections.discovery,
  );

  const tiles = createMemo(() => {
    void store.libraryUpdated;
    const keys = [...sortedCollections()];
    if (showCached()) keys.push(CACHED_COLLECTION);
    if (showDiscovery()) keys.push(DISCOVERY_COLLECTION);
    return keys.map((id) => ({
      id,
      count:
        id === CACHED_COLLECTION
          ? getCachedTrackIdsSync().length
          : id === DISCOVERY_COLLECTION
            ? store.drawer.discovery.length
            : getCollection(id).length,
    }));
  });

  return (
    <div class="collection-list">
      <For
        each={tiles()}
        fallback={<p class="fallback">{t("library_empty")}</p>}
      >
        {(item) => (
          <a
            href={"?collection=" + encodeURIComponent(item.id)}
            class="clxn_item"
            onClick={(e) => {
              e.preventDefault();
              fetchCollection(item.id);
            }}
          >
            <i
              aria-hidden="true"
              class={
                RESERVED_COLLECTIONS[item.id]?.[0] || "ri-play-list-2-fill"
              }
            />
            <span>
              {item.id in RESERVED_COLLECTIONS
                ? t(RESERVED_COLLECTIONS[item.id][1])
                : item.id}
            </span>
            <strong>{item.count}</strong>
          </a>
        )}
      </For>
    </div>
  );
}
