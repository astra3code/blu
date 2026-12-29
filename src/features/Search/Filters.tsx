import { For, Show } from "solid-js";
import {
  store,
  setStore,
  getSearchResults,
  updateParam,
  t,
  setConfig,
} from "@stores";

const types = [
  ["all", "search_filter_all"],
  ["relevance", "search_videos"],
  ["song", "search_filter_music_songs"],
] as const;
const more = [
  ["playlist", "search_filter_playlists"],
  ["channel", "search_filter_channels"],
  ["album", "search_filter_music_albums"],
  ["artist", "search_filter_music_artists"],
] as const;
const order = [
  ["relevance", "search_filter_videos"],
  ["upload_date", "search_newest"],
  ["view_count", "search_popular"],
] as const;

export default function Filters() {
  const active = () => store.config.searchFilter;
  const videos = () => order.some(([key]) => key === active());
  const extra = () => more.some(([key]) => key === active());

  function selectFilter(value: string) {
    if (!value || active() === value) return;
    const input = document.querySelector<HTMLInputElement>(".superInput");
    const query = (input?.value ?? store.search.query).trim();
    setConfig("searchFilter", value);
    if (!query) {
      updateParam("f", value === "all" ? "" : value);
      return;
    }
    setStore((s) => {
      s.search.page = 1;
      s.search.results = [];
    });
    void getSearchResults(true, query, value);
  }

  return (
    <div class="searchFilters" role="group" aria-label={t("search_type")}>
      <For each={types}>
        {([key, label]) => (
          <button
            type="button"
            class="filterChip"
            aria-pressed={
              (key === "relevance" ? videos() : active() === key)
                ? "true"
                : "false"
            }
            onClick={() => selectFilter(key)}
          >
            {t(label)}
          </button>
        )}
      </For>
      <select
        class={["filterChip", { active: extra() }]}
        value={extra() ? active() : ""}
        aria-label={t("search_more")}
        onChange={(e) => selectFilter(e.currentTarget.value)}
      >
        <option value="" disabled>
          {t("search_more")}
        </option>
        <For each={more}>
          {([key, label]) => <option value={key}>{t(label)}</option>}
        </For>
      </select>
      <Show when={videos()}>
        <select
          class="video-order"
          value={active()}
          aria-label={t("search_sort")}
          onChange={(e) => selectFilter(e.currentTarget.value)}
        >
          <For each={order}>
            {([key, label]) => <option value={key}>{t(label)}</option>}
          </For>
        </select>
      </Show>
    </div>
  );
}
