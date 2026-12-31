import {
  store,
  params,
  setStore,
  getList,
  getSearchResults,
  t,
  setConfig,
  updateParam,
} from "@stores";
import { idFromURL, getSavedProgress } from "@utils";
import {
  fetchCollection,
  cleanseLibraryData,
  seedReservedCollections,
} from "@modules/library";
import { player } from "@modules/playback";
import { getCachedTrackIds, getCachedTrackIdsSync } from "@modules/audioCache";
import { initTrackStore, getTrack, putTracks } from "@modules/trackStore";

export default async function () {
  const updateNetwork = () =>
    setStore((s) => {
      s.offline = navigator.onLine === false;
    });
  window.addEventListener("online", updateNetwork);
  window.addEventListener("offline", updateNetwork);
  // Hydrate track metadata before a saved track is opened via a deep link.
  await initTrackStore();
  const retained = new Set(
    getCachedTrackIdsSync().filter((id) => !getTrack(id)),
  );
  if (retained.size) {
    const { readDownloads } = await import("./downloadHistory");
    const restored = readDownloads()
      .filter((row) => retained.has(row.id))
      .map(({ id, author, authorId, title, duration, at }) => ({
        id,
        author,
        authorId,
        title,
        duration,
        modified: at,
      }));
    if (restored.length) await putTracks(restored);
  }
  if (
    store.offline &&
    !params.has("s") &&
    (!params.size || params.has("library")) &&
    store.config.cachingMode !== "off"
  ) {
    setStore((s) => {
      s.nav.active = "library";
      s.config.libraryTab = "downloads";
    });
  }
  // The startup view is resolved from the URL. A reload from settings (for
  // example after importing preferences) must not leave a phantom Back entry.
  if (history.state?.panel === "settings")
    history.replaceState({ ...history.state, panel: null }, "");
  // Handle /s/:id, /album/:id, /artist/:id, /channel/:id, /playlist/:id URLs by transforming them internally
  const pathParts = location.pathname.split("/");
  if (pathParts.length === 3) {
    const [, type, id] = pathParts;
    if (id) {
      if (type === "s") {
        params.set("s", id);
        history.replaceState(
          history.state || {},
          "",
          `/?${params.toString()}${location.hash}`,
        );
      } else if (["album", "artist", "channel", "playlist"].includes(type)) {
        params.set(type, id);
        history.replaceState(
          history.state || {},
          "",
          `/?${params.toString()}${location.hash}`,
        );
      }
    }
  }

  if (!params.size && !(store.offline && store.config.cachingMode !== "off")) {
    setStore((s) => {
      s.nav.active = "search";
    });
  }

  if (params.has("library")) {
    setStore((s) => {
      s.nav.active = "library";
    });
  } else if (params.has("navidrome") && store.config.navidrome) {
    setStore((s) => {
      s.nav.active = "navidrome";
    });
  }

  const { shareAction } = store.config;

  const collection = params.get("collection");
  const shared = params.get("si");
  const channel = params.get("channel");
  const playlist = params.get("playlist");
  const artist = params.get("artist");
  const album = params.get("album");

  if (shared) {
    fetchCollection(shared, true);
  } else if (collection) {
    setStore((s) => {
      s.libraryUpdated = (s.libraryUpdated || 0) + 1;
    });
    fetchCollection(collection, false);
  } else if (channel) getList(channel, "channel");
  else if (playlist) getList(playlist, "playlist");
  else if (artist) getList(artist, "artist");
  else if (album) getList(album, "album");

  const q = params.get("q");
  if (q) {
    const f = params.get("f") || "all";
    setConfig("searchFilter", f);
    setStore((s) => {
      s.search.query = q;
      s.nav.active = "search";
    });
    // Trigger search immediately with explicit params instead of relying on
    // <Input />'s onSettled reading a deferred Solid 2.0 store write.
    void getSearchResults(true, q, f);
  }

  const ndParam = params.get("nd");
  if (ndParam && store.config.navidrome) {
    if (params.size === 1)
      setStore((s) => {
        s.nav.player.state = true;
      });
    await player(`nd:${ndParam}`);
  } else {
    const isPWA = idFromURL(params.get("url") || params.get("text"));
    const id = params.get("s") || isPWA;

    if (id) {
      if (isPWA && shareAction === "watch") {
        setStore((s) => {
          s.player.isWatching = true;
        });
        updateParam("s", id);
        await player(id, true);
      } else {
        if (params.size === 1)
          setStore((s) => {
            s.nav.player.state = true;
          });
        await player(id, !params.has("s") || Boolean(isPWA));
        const tParam = params.get("t");
        const resumeAt = tParam ? Number(tParam) : getSavedProgress(id);
        if (
          resumeAt &&
          resumeAt > 0 &&
          store.player.audio.src &&
          store.player.stream.id === id
        ) {
          store.player.audio.currentTime = resumeAt;
          setStore((s) => {
            s.player.currentTime = resumeAt;
            s.player.saveProgress = true;
          });
          if (!tParam) updateParam("t", String(resumeAt));
        }
      }
    }
  }

  document.addEventListener("click", (e) => {
    const click = e.target as HTMLElement;
    const detail = document.querySelector("details:open");

    if (!detail?.firstElementChild?.contains(click))
      detail?.removeAttribute("open");
  });

  if (import.meta.env.PROD) {
    const { registerSW } = await import("../registerSW");
    await registerSW({
      onNeedRefresh(applyUpdate) {
        setStore((s) => {
          s.snackbar = `${t("updating")}`;
        });
        setTimeout(applyUpdate, 1500);
      },
    });
  }

  if (!collection || shared) {
    setStore((s) => {
      s.libraryUpdated = (s.libraryUpdated || 0) + 1;
    });
  }
  seedReservedCollections();
  cleanseLibraryData();

  // Must follow cleanseLibraryData, which can strip ids from the cached list.
  // Deletes OPFS files the cached collection no longer lists.
  void getCachedTrackIds()
    .then(() =>
      setStore((s) => {
        s.libraryUpdated++;
      }),
    )
    .catch(() => {});

  if (!store.offline)
    import("@modules/metadataFixer").then((m) => m.runMetadataFixer());

  if (store.config.dbsync) {
    import("@modules/cloudSync").then((m) => m.initSyncLifecycle());
  }
}
