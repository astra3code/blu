import {
  createMemo,
  createSignal,
  For,
  Show,
  onCleanup,
  onSettled,
} from "solid-js";
import {
  store,
  t,
  setStore,
  getSearchResults,
  clearSuggestions,
} from "@stores";
import { normalizeText, stripTopic } from "@utils";
import { getCollection } from "@modules/library";
import { getTrack } from "@modules/trackStore";

type Rank = { rank: number; title: string; artist: string; cover?: string };
let cached: { rows: Rank[]; until: number } | undefined;
export function find(query: string, filter = "all") {
  if (document.activeElement instanceof HTMLInputElement)
    document.activeElement.blur();
  clearSuggestions();
  setStore((s) => {
    s.search.results = [];
    s.search.page = 1;
    s.config.searchFilter = filter;
  });
  store.nav.search.ref?.scrollTo({ top: 0, behavior: "instant" });
  void getSearchResults(true, query, filter);
}
export default function Discovery(props: { focused: boolean }) {
  const [tracks, setTracks] = createSignal<Rank[]>([]);
  const [state, setState] = createSignal<"loading" | "error" | "ready">(
    "loading",
  );
  const [expanded, setExpanded] = createSignal(false);
  let request: AbortController | undefined;
  async function load() {
    if (cached && cached.until > Date.now()) {
      setTracks(cached.rows);
      setState("ready");
      return;
    }
    setState("loading");
    request?.abort();
    const controller = new AbortController();
    request = controller;
    try {
      const res = await fetch("/api/tanzania", {
        signal: AbortSignal.any([controller.signal, AbortSignal.timeout(9000)]),
      });
      if (!res.ok) throw new Error();
      const data = await res.json();
      if (!Array.isArray(data.items) || !data.items.length) throw new Error();
      if (controller.signal.aborted) return;
      cached = { rows: data.items, until: Date.now() + 3600000 };
      setTracks(data.items);
      setState("ready");
    } catch {
      if (!controller.signal.aborted) setState("error");
    }
  }
  onSettled(() => {
    void load();
  });
  onCleanup(() => request?.abort());
  const artists = createMemo(() => {
    void store.libraryUpdated;
    if (!store.config.discover || !store.config.librarySections.favorites)
      return [];
    const names = new Map<string, string>();
    for (const id of getCollection("favorites").slice(0, 30)) {
      const name = stripTopic(getTrack(id)?.author);
      if (name) names.set(normalizeText(name), name);
      if (names.size === 4) break;
    }
    return [...names.values()];
  });
  return (
    <div class="regional">
      <Show when={props.focused && tracks().length}>
        <h2>{t("regional_trending")}</h2>
        <div class="artist-picks" onMouseDown={(e) => e.preventDefault()}>
          <For each={tracks().slice(0, 5)}>
            {(row) => (
              <button
                type="button"
                onClick={() => find(row.artist + " " + row.title)}
              >
                {row.title}
              </button>
            )}
          </For>
        </div>
      </Show>
      <Show when={!props.focused}>
        <div class="recent-heading">
          <h2>{t("regional_chart")}</h2>
          <Show when={tracks().length > 3}>
            <button
              class="home-link"
              type="button"
              aria-expanded={expanded() ? "true" : "false"}
              onClick={() => setExpanded(!expanded())}
            >
              {t(expanded() ? "show_less" : "home_view_all")}
            </button>
          </Show>
        </div>
        <Show when={state() === "ready"}>
          <small>Apple Music · {t("regional_top")}</small>
          <For each={tracks().slice(0, expanded() ? 25 : 3)}>
            {(row) => (
              <button
                type="button"
                class="chart-row"
                onClick={() => find(row.artist + " " + row.title)}
              >
                <b>{String(row.rank).padStart(2, "0")}</b>
                <Show when={store.config.loadImage && row.cover}>
                  <img
                    src={row.cover}
                    width="52"
                    height="52"
                    alt=""
                    loading="lazy"
                    decoding="async"
                    referrerpolicy="no-referrer"
                    onError={(e) => {
                      const image = e.currentTarget;
                      if (image.src.endsWith("/logo/x192.png"))
                        image.style.visibility = "hidden";
                      else image.src = "/logo/x192.png";
                    }}
                  />
                </Show>
                <span>
                  <strong class="truncate">{row.title}</strong>
                  <small class="truncate">{row.artist}</small>
                </span>
                <i aria-hidden="true" class="ri-search-2-line" />
              </button>
            )}
          </For>
        </Show>
        <Show when={state() === "loading"}>
          <small role="status">{t("loading")}</small>
        </Show>
        <Show when={state() === "error"}>
          <div class="chart-missing">
            <span>{t("regional_failed")}</span>
            <button class="home-link" type="button" onClick={load}>
              {t("search_retry")}
            </button>
          </div>
        </Show>
        <Show when={state() === "error"}>
          <button
            class="new-releases"
            type="button"
            onClick={() => find("Tanzania Bongo Flava Singeli", "view_count")}
          >
            <i class="ri-search-2-line" aria-hidden="true" />
            <span>Tanzania · {t("search_popular")}</span>
            <i class="ri-arrow-right-s-line" aria-hidden="true" />
          </button>
        </Show>
        <button
          class="new-releases"
          type="button"
          onClick={() =>
            find("Tanzania Bongo Flava Singeli new music", "upload_date")
          }
        >
          <i class="ri-music-2-line" aria-hidden="true" />
          <span>{t("regional_new")}</span>
          <i class="ri-arrow-right-s-line" aria-hidden="true" />
        </button>
        <Show when={artists().length}>
          <h2>{t("regional_artists")}</h2>
          <div class="artist-picks">
            <For each={artists()}>
              {(artist) => (
                <button
                  type="button"
                  onClick={() => find(artist + " new music", "upload_date")}
                >
                  {artist}
                </button>
              )}
            </For>
          </div>
        </Show>
      </Show>
    </div>
  );
}
