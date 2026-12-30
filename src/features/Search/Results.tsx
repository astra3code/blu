import { For, Show, createMemo } from "solid-js";
import { store, t, getSearchResults, setConfig } from "@stores";
import Carousel from "@components/Carousel";
import ListItem from "@components/ListItem";
import StreamItem from "@components/StreamItem";

export default function SearchResults() {
  const isAllFilter = () => store.config.searchFilter === "all";
  const carouselItems = createMemo(() =>
    isAllFilter()
      ? store.search.results.filter(
          (i) =>
            i.type === "channel" ||
            i.type === "artist" ||
            i.type === "playlist",
        )
      : [],
  );
  const streamResults = createMemo(() =>
    isAllFilter()
      ? store.search.results.filter(
          (i) =>
            i.type !== "channel" &&
            i.type !== "artist" &&
            i.type !== "playlist",
        )
      : store.search.results,
  );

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

      <Show when={carouselItems().length > 0}>
        <Carousel items={carouselItems()} />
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
