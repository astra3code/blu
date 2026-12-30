import { store, t } from "@stores";
import {
  addToCollection,
  CACHED_COLLECTION,
  RESERVED_COLLECTIONS,
  createCollection,
  getCollection,
  getCollectionsKeys,
  removeFromCollection,
} from "@modules/library";
import { For, Show } from "solid-js";

export default function (_: { close?: () => void; data: TrackItem[] }) {
  const handleCollectionChange = (e: Event & { target: HTMLSelectElement }) => {
    const { value } = e.target;
    const isNew = value === "+cl";
    let title: string | null | undefined;

    if (!value) return;

    if (isNew) {
      title = prompt(t("menu_collection_title"))?.trim();

      if (title) {
        createCollection(title);
      }
    } else title = value;

    if (title && _.data) {
      if (title.startsWith("-cl"))
        removeFromCollection(
          value.slice(3),
          _.data.map((_) => _.id),
        );
      else addToCollection(title, _.data);
    }

    if (_.close) _.close();
    e.target.selectedIndex = 0;
  };

  // The cached collection is stored under its own key, so it is offered
  // alongside the user collections whenever caching is enabled.
  const getKeys = (add: boolean) => {
    if (!_.data || _.data.length === 0) {
      return [];
    }

    void store.libraryUpdated;
    const keys =
      store.config.cachingMode === "off"
        ? getCollectionsKeys()
        : [...getCollectionsKeys(), CACHED_COLLECTION];

    return keys.filter((k) => {
      const itemIsIncluded = getCollection(k).includes(_.data[0].id);
      return add ? !itemIsIncluded : itemIsIncluded;
    });
  };

  const label = (key: string) =>
    key in RESERVED_COLLECTIONS ? t(RESERVED_COLLECTIONS[key][1]) : key;

  return (
    <select
      class="ri-play-list-add-fill"
      id="collectionSelector"
      onChange={handleCollectionChange}
      aria-label={t("collection_selector_add_to")}
    >
      <option value="" selected disabled>
        &#xf00e;
      </option>
      <option value="+cl">{t("collection_selector_create_new")}</option>
      <Show when={getKeys(true).length}>
        <optgroup label={t("collection_selector_add_to")}>
          <For each={getKeys(true)}>
            {(v) => <option value={v}>{label(v)}</option>}
          </For>
        </optgroup>
      </Show>
      <Show when={getKeys(false).length}>
        <optgroup label={t("menu_collection_remove")}>
          <For each={getKeys(false)}>
            {(v) => <option value={"-cl" + v}>{label(v)}</option>}
          </For>
        </optgroup>
      </Show>
    </select>
  );
}
