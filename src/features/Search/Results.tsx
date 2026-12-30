import { For, Show, createMemo } from "solid-js";
import { store, t, getSearchResults, setStore, setConfig } from "@stores";
import Carousel from "@components/Carousel";
import ListItem from "@components/ListItem";
import StreamItem from "@components/StreamItem";

export default function SearchResults() {
  const isAllFilter = () => store.config.searchFilter === "all";
  const previews = createMemo(() => {
    const items = store.search.results.filter(
      (item): item is YTListItem =>
        item.type !== "video" && item.type !== "song",
    );
    return [
      {
        key: "search_artists_channels",
        items: items.filter((i) => i.type === "artist" || i.type === "channel"),
      },
      {
        key: "search_filter_music_albums",
        items: items.filter((i) => i.type === "album"),
      },
      {
        key: "search_filter_playlists",
        items: items.filter((i) => i.type === "playlist"),
      },
    ] as const;
  });
  const streamResults = createMemo(() =>
    isAllFilter()
      ? store.search.results.filter(
          (i) => i.type === "video" || i.type === "song",
        )
      : store.search.results,
  );
  function refine(kind: "artist" | "album") {
    const query = store.search.query;
    setStore((s) => {
      s.search.results = [];
      s.search.page = 1;
      s.config.searchFilter = kind;
    });
    void getSearchResults(true, query, kind);
  }

  return (
    <>
      <Show when={store.search.isLoading}>
        <div class="search-feedback" role="status">
          <i class="ri-loader-3-line loading-spinner" aria-hidden="true" />
          {t("loading")}
        </div>
      </Show>
      <Show
        when={
          !store.search.isLoading &&
          store.search.query &&
          !store.search.results.length
        }
      >
        <div class="search-feedback card" role="status">
          <p>
            {store.search.failed
              ? t("search_failure")
              : t("search_empty", store.search.query)}
          </p>
          <button
            type="button"
            onClick={() => {
              if (store.search.failed) void getSearchResults(true);
              else if (!isAllFilter()) {
                setConfig("searchFilter", "all");
                void getSearchResults(true, store.search.query, "all");
              } else
                document
                  .querySelector<HTMLInputElement>(".superInput")
                  ?.select();
            }}
          >
            {t(
              store.search.failed
                ? "search_retry"
                : isAllFilter()
                  ? "search_edit"
                  : "search_all",
            )}
          </button>
        </div>
      </Show>

      <Show
        when={
          isAllFilter() &&
          !store.search.isLoading &&
          store.search.results.length
        }
      >
        <div class="result-groups">
          <For each={previews()}>
            {(group) => (
              <Show when={group.items.length}>
                <h2>{t(group.key)}</h2>
                <Carousel<YTListItem> items={group.items} />
              </Show>
            )}
          </For>
          <div class="result-kinds">
            <Show when={!previews()[0].items.some((i) => i.type === "artist")}>
              <button type="button" onClick={() => refine("artist")}>
                <i aria-hidden="true" class="ri-user-3-line" />
                {t("search_filter_music_artists")}
              </button>
            </Show>
            <Show when={!previews()[1].items.length}>
              <button type="button" onClick={() => refine("album")}>
                <i aria-hidden="true" class="ri-album-fill" />
                {t("search_filter_music_albums")}
              </button>
            </Show>
          </div>
          <Show when={streamResults().length}>
            <h2>{t("search_audio")}</h2>
          </Show>
        </div>
      </Show>
      <div class="searchlist">
        <For each={streamResults()}>
          {(item) => (
            <Show
              when={item.type === "video" || item.type === "song"}
              fallback={<ListItem {...(item as YTListItem)} />}
            >
              <StreamItem
                {...{
                  ...(item as YTItem),
                  context: {
                    src: "search",
                    id: store.search.query,
                  },
                }}
              />
            </Show>
          )}
        </For>
      </div>
    </>
  );
}
