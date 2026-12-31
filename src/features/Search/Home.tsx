import { createSignal, lazy, createMemo, For, Show } from "solid-js";
import { t, store, setStore, getSearchResults } from "@stores";
import {
  getCollection,
  DISCOVERY_COLLECTION,
  fetchCollection,
  RESERVED_COLLECTIONS,
} from "@modules/library";
import { getTrack } from "@modules/trackStore";
import { getCachedTrackIdsSync } from "@modules/audioCache";
import {
  convertSStoHHMMSS,
  getSavedProgress,
  parseDuration,
  normalizeText,
  stripTopic,
} from "@utils";
import Discovery, { find, type Rank } from "./Discovery";
import StreamItem from "@components/StreamItem";

// Artwork is a single 3 x 3 sheet. Topics run normal searches on demand.
function caption(value: string) {
  return value.startsWith("topic_") ? t(value as TranslationKeys) : value;
}
type Topic = readonly [
  art: number,
  title: string,
  subtitle: string,
  query: string,
];
const ArtistProfile = lazy(() => import("./ArtistProfile"));
const spotlights = [
  ["diamond", "Diamond Platnumz"],
  ["tems", "Tems"],
  ["alikiba", "Alikiba"],
  ["ayra", "Ayra Starr"],
  ["nandy", "Nandy"],
  ["burna", "Burna Boy"],
] as const;
const genres: Topic[] = [
  [0, "Afrobeats", "Lagos", "Afrobeats hits"],
  [1, "Bongo Flava", "Dar es Salaam", "Bongo Flava hits"],
  [2, "Amapiano", "Johannesburg", "Amapiano hits"],
  [3, "R&B", "Soul", "R&B soul mix"],
  [5, "Hip-hop", "Rap", "Hip hop hits"],
];
const picks: Topic[] = [
  [
    6,
    "topic_tanzania_spotlight",
    "topic_bongo_flava",
    "Tanzania Bongo Flava Singeli hits",
  ],
  [4, "topic_late_night_jazz", "topic_live_sessions", "Jazz live sessions"],
  [
    8,
    "topic_night_drive",
    "topic_chill_electronic",
    "Night drive chill electronic mix",
  ],
  [
    7,
    "topic_unplugged",
    "topic_acoustic_sessions",
    "Acoustic unplugged sessions",
  ],
];
const podcasts: Topic[] = [
  [1, "topic_swahili", "topic_east_africa", "Kiswahili podcast"],
  [5, "topic_culture", "topic_conversations", "Arts and culture podcasts"],
  [6, "topic_nature", "topic_field_stories", "Nature podcast"],
  [4, "topic_music", "topic_artist_interviews", "Artist interview podcast"],
  [8, "topic_technology", "topic_ideas", "Technology podcast"],
  [3, "topic_mindfulness", "topic_wellbeing", "Mindfulness podcast"],
  [0, "topic_comedy", "topic_interviews", "Comedy podcast"],
  [7, "topic_storytelling", "topic_audio_fiction", "Audio fiction podcast"],
  [2, "topic_sport", "topic_commentary", "Sports podcast"],
];

function TopicButton(props: { topic: Topic }) {
  const art = () => props.topic[0];
  return (
    <button
      type="button"
      class="topic"
      onClick={() => {
        store.nav.search.ref?.scrollTo({ top: 0, behavior: "instant" });
        setStore((s) => {
          s.search.page = 1;
          s.search.results = [];
          s.config.searchFilter = "all";
        });
        void getSearchResults(true, props.topic[3], "all");
      }}
    >
      <Show when={store.config.loadImage}>
        <span
          class="topic-cover"
          aria-hidden="true"
          style={{
            "background-position":
              (art() % 3) * 50 + "% " + Math.floor(art() / 3) * 50 + "%",
          }}
        />
      </Show>
      <span class="topic-label">
        <strong class="truncate">{caption(props.topic[1])}</strong>
        <small class="truncate">{caption(props.topic[2])}</small>
      </span>
      <i aria-hidden="true" class="ri-arrow-right-s-line" />
    </button>
  );
}

function collectionPreview(id: "history" | "favorites") {
  void store.libraryUpdated;
  if (
    !store.config.librarySections[id] ||
    (id === "history" && !store.config.history)
  )
    return [];
  return getCollection(id)
    .slice(0, 12)
    .flatMap((key) => {
      const item = getTrack(key);
      return item ? [item] : [];
    });
}

export default function Home(props: { category: string }) {
  const [artistOpen, setArtistOpen] = createSignal<readonly [string, string]>();
  const spoken = () => props.category === "podcasts";
  const favorites = createMemo(() =>
    props.category === "favorites" ? collectionPreview("favorites") : [],
  );
  const recent = createMemo(() => collectionPreview("history"));
  const resume = createMemo(() => {
    for (const item of recent()) {
      if (item.id === store.player.stream.id) continue;
      const at = getSavedProgress(item.id);
      const total = parseDuration(item.duration || "");
      if (at && at < total - 2) return { item, at, total };
    }
  });
  const recommendations = createMemo(() => {
    if (
      !store.config.discover ||
      !store.config.librarySections.discovery ||
      props.category !== "discover"
    )
      return [];
    const skip = new Set(recent().map((item) => item.id));
    skip.add(store.player.stream.id);
    return (store.drawer.discovery || [])
      .filter((item) => item.id && !skip.has(item.id))
      .sort((a, b) => b.frequency - a.frequency)
      .slice(0, 5);
  });
  const [charts, setCharts] = createSignal<{ world: Rank[]; local: Rank[] }>({
    world: [],
    local: [],
  });
  const [mixPage, setMixPage] = createSignal(0);
  const [allPicks, setAllPicks] = createSignal(false);
  const morePicks = createMemo(() => {
    if (
      store.offline ||
      !store.config.discover ||
      !store.config.librarySections.discovery ||
      props.category !== "discover"
    )
      return [];
    const { world, local } = charts();
    const artist = (by?: string) => normalizeText(stripTopic(by) || "");
    const key = (title: string, by?: string) =>
      artist(by) + "|" + normalizeText(title);
    const familiar = new Set(
      collectionPreview("favorites").map((item) => artist(item.author)),
    );
    const seen = new Set(
      [...recent(), ...recommendations(), store.player.stream].map((item) =>
        key(item.title || "", item.author),
      ),
    );
    const pool: Rank[] = [];
    for (let i = 0; i < Math.max(world.length, local.length); i++) {
      if (i < world.length)
        pool.push(world[(i + (world.length >= 25 ? 5 : 0)) % world.length]);
      if (i < local.length) pool.push(local[i]);
    }
    if (!pool.length) return [];
    const offset = (mixPage() * 7) % pool.length;
    return pool
      .slice(offset)
      .concat(pool.slice(0, offset))
      .sort(
        (a, b) =>
          Number(familiar.has(artist(b.artist))) -
          Number(familiar.has(artist(a.artist))),
      )
      .filter((item) => {
        const id = key(item.title, item.artist);
        if (seen.has(id)) return false;
        seen.add(id);
        return true;
      })
      .slice(0, 24 - recommendations().length);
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
      <Show
        when={
          !store.offline &&
          props.category === "discover" &&
          store.search.focused
        }
      >
        <Discovery focused />
      </Show>
      <Show when={store.offline}>
        <button
          type="button"
          class="home-offline"
          onClick={() =>
            import("@modules/offline").then((m) => m.showDownloads())
          }
        >
          <i aria-hidden="true" class="ri-music-2-line" />
          <span>{t("download_disconnected")}</span>
          <strong>{t("downloads")}</strong>
        </button>
      </Show>
      <Show when={props.category === "favorites"}>
        <Show
          when={favorites().length}
          fallback={
            <div class="empty-favorites">
              <i aria-hidden="true" class="ri-heart-line" />
              <p>{t("home_empty_favorites")}</p>
              <button
                type="button"
                class="home-link"
                onClick={() =>
                  document
                    .querySelector<HTMLInputElement>(".superInput")
                    ?.focus()
                }
              >
                {t("home_search")}
              </button>
            </div>
          }
        >
          <div>
            <div class="recent-heading">
              <h2>{t("library_favorites")}</h2>
              <button
                type="button"
                class="home-link"
                onClick={() => fetchCollection("favorites")}
              >
                {t("home_view_all")}
              </button>
            </div>
            <For each={favorites()}>
              {(item) => (
                <StreamItem
                  {...item}
                  type="song"
                  context={{ src: "collection", id: "favorites" }}
                />
              )}
            </For>
          </div>
        </Show>
      </Show>
      <Show when={props.category === "discover"}>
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
        <Show when={recommendations().length || morePicks().length}>
          <div>
            <div class="recent-heading">
              <h2>{t("home_for_you")}</h2>
              <Show
                when={morePicks().length}
                fallback={
                  <button
                    type="button"
                    class="home-link"
                    onClick={() => fetchCollection(DISCOVERY_COLLECTION)}
                  >
                    {t("home_view_all")}
                  </button>
                }
              >
                <div class="mix-tools">
                  <button
                    type="button"
                    aria-label={t("refresh_mix")}
                    class="home-link ri-refresh-line"
                    onClick={() => setMixPage((n) => n + 1)}
                  />
                  <button
                    type="button"
                    class="home-link"
                    aria-expanded={allPicks() ? "true" : "false"}
                    onClick={() => setAllPicks(!allPicks())}
                  >
                    {allPicks()
                      ? t("show_less")
                      : t("home_view_all") +
                        " (" +
                        (morePicks().length + recommendations().length) +
                        ")"}
                  </button>
                </div>
              </Show>
            </div>
            <For each={recommendations()}>
              {(item) => (
                <StreamItem
                  {...item}
                  context={{ src: "collection", id: DISCOVERY_COLLECTION }}
                />
              )}
            </For>
            <Show when={morePicks().length}>
              <div class={["cover-strip mix-strip", { expanded: allPicks() }]}>
                <For each={morePicks()}>
                  {(item) => (
                    <button
                      type="button"
                      onClick={() => find(item.artist + " " + item.title)}
                    >
                      <Show when={store.config.loadImage}>
                        <img
                          alt=""
                          src={item.cover || "/logo/x192.png"}
                          width="150"
                          height="150"
                          loading="lazy"
                          decoding="async"
                          referrerpolicy="no-referrer"
                          onError={(e) => {
                            if (!e.currentTarget.src.endsWith("/logo/x192.png"))
                              e.currentTarget.src = "/logo/x192.png";
                          }}
                        />
                      </Show>
                      <strong class="truncate">{item.title}</strong>
                      <small class="truncate">{item.artist}</small>
                    </button>
                  )}
                </For>
              </div>
            </Show>
          </div>
        </Show>
      </Show>
      <Show when={props.category !== "favorites"}>
        <div class="genre-shelf">
          <h2>{t(spoken() ? "home_podcasts" : "home_genres")}</h2>
          <div class="cover-strip">
            <For each={spoken() ? podcasts.slice(0, 5) : genres}>
              {(topic) => <TopicButton topic={topic} />}
            </For>
          </div>
        </div>
        <Show when={!spoken() && !store.search.focused}>
          <Show when={artistOpen()}>
            {(artist) => (
              <ArtistProfile
                artist={artist()}
                close={() => setArtistOpen(undefined)}
              />
            )}
          </Show>
          <div class="artist-shelf">
            <h2>{t("home_artists")}</h2>
            <div class="spotlights">
              <For each={spotlights}>
                {([key, artist]) => (
                  <button
                    type="button"
                    aria-haspopup="dialog"
                    onClick={() => setArtistOpen([key, artist])}
                  >
                    <Show when={store.config.loadImage}>
                      <img
                        width="96"
                        height="96"
                        src={"/artists/" + key + ".jpg"}
                        alt=""
                        decoding="async"
                      />
                    </Show>
                    <strong>{artist}</strong>
                  </button>
                )}
              </For>
            </div>
          </div>
        </Show>
        <Show when={!store.offline && !spoken() && !store.search.focused}>
          <Discovery
            focused={false}
            onCharts={(world, local) => setCharts({ world, local })}
          />
        </Show>
        <Show when={spoken() || !recent().length}>
          <div>
            <h2>{t(spoken() ? "home_topics" : "home_picks")}</h2>
            <div class="topic-list">
              <For each={spoken() ? podcasts.slice(5) : picks}>
                {(topic) => <TopicButton topic={topic} />}
              </For>
            </div>
          </div>
        </Show>
      </Show>
      <Show when={props.category === "discover"}>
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
        <Show when={shortcuts().length}>
          <div>
            <h2>{t("library_quick_access")}</h2>
            <div class="home-shortcuts">
              <For each={shortcuts()}>
                {(item) => (
                  <button
                    type="button"
                    onClick={() =>
                      item.id === "cached"
                        ? void import("@modules/offline").then((m) =>
                            m.showDownloads(),
                          )
                        : fetchCollection(item.id)
                    }
                  >
                    <i
                      aria-hidden="true"
                      class={RESERVED_COLLECTIONS[item.id][0]}
                    />
                    <span>
                      {t(
                        item.id === "cached"
                          ? "downloads"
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
        <button
          type="button"
          class="home-link"
          onClick={async () =>
            (await import("@modules/importYouTubePlaylist")).default()
          }
        >
          <i class="ri-import-line" aria-hidden="true" />
          {t("library_import_yt_playlist")}
        </button>
      </Show>
    </>
  );
}
