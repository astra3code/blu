import { setStore, store, t, updateParam } from "@stores";
import {
  convertSStoHHMMSS,
  generateImageUrl,
  isTopicAuthor,
  stripTopic,
} from "@utils";
import {
  getCachedOpusUrl,
  getCachedThumbnailUrl,
  streamCache,
} from "@modules/audioCache";
import { fetchSponsorSegments } from "@modules/sponsorBlock";

export function proxyHandler(
  url: string,
  prefetch?: boolean,
  forceProxy?: boolean,
) {
  if (!url) return "";

  const isVideo = Boolean(document.querySelector("video"));
  const useProxy =
    forceProxy || (isTopicAuthor(store.player.stream.author) && !isVideo);

  if (!prefetch)
    setStore((s) => {
      s.player.status = t("player_audiostreams_insert");
    });

  let origin: string;
  try {
    origin = new URL(url).origin;
  } catch {
    return url;
  }
  const proxy = store.player.proxy;

  return useProxy && proxy && !url.includes("&fallback")
    ? url.replace(origin, proxy)
    : url;
}

export async function quickSwitch() {
  const { audio, stream } = store.player;
  const id = stream.id;
  if (!id || id.startsWith("nd:") || !audio.src || audio.error) return;
  const resume = !audio.paused && !audio.ended;
  const position = audio.currentTime;
  await player(id, false);
  if (!audio.src || store.player.stream.id !== id) return;
  audio.currentTime = position;
  setStore((s) => {
    s.player.currentTime = position;
  });
  if (resume) audio.play().catch(() => {});
}

async function preferredStream(audioStreams: AudioStream[]) {
  if (!audioStreams.length) return undefined;
  const preferedCodec = (await store.player.supportsOpus) ? "opus" : "aac";
  const quality = store.config.quality || "medium";

  const itags = {
    worst: {
      opus: [600, 249, 251],
      aac: [599, 139, 140],
    },
    low: {
      opus: [249, 600, 251],
      aac: [139, 599, 140],
    },
    medium: {
      opus: [250, 249, 251],
      aac: [139, 140],
    },
    high: {
      opus: [251],
      aac: [140],
    },
  }[quality][preferedCodec];

  for (const itag of itags) {
    const v = audioStreams.find((v) => v.url.includes(`itag=${itag}`));
    if (v) return v;
  }

  // Fallback when preferred itags are absent: pick by sorted bitrate tier.
  if (quality === "worst" || quality === "low") return audioStreams[0];
  if (quality === "high") return audioStreams[audioStreams.length - 1];
  return audioStreams[Math.floor(audioStreams.length / 2)];
}

function handleXtags(audioStreams: AudioStream[]) {
  const isDRC = (url: string) => url.includes("drc%3D1");
  const useDRC =
    store.config.stableVolume &&
    Boolean(audioStreams.find((a) => isDRC(a.url)));
  const isOriginal = (a: { url: string }) => !a.url.includes("acont%3Ddubbed");

  return audioStreams
    .filter((a) => (useDRC ? isDRC(a.url) : !isDRC(a.url)))
    .filter(isOriginal);
}

export async function applyMetadata(data: TrackItem, signal?: AbortSignal) {
  setStore((s) => {
    s.player.stream = data;
  });

  let music = false;
  const authorText = stripTopic(data.author);
  if (isTopicAuthor(data.author)) {
    music = true;
  }

  setStore((s) => {
    s.player.isMusic = music;
  });

  if (music && store.player.saveProgress) {
    setStore((s) => {
      s.player.saveProgress = false;
    });
    updateParam("t");
    updateParam("s");
  }

  if (store.config.sponsorblock && data.id) {
    // fetchSponsorSegments clears previous segments and skips "- Topic" items.
    fetchSponsorSegments(data.id, data.author);
  }

  const metadataObj: MediaMetadataInit = {
    title: data.title,
    artist: authorText,
    album: store.player.context.src,
  };

  let img = generateImageUrl(data.id, "maxres", music);
  try {
    const cachedThumb = await getCachedThumbnailUrl(data.id, music);
    if (cachedThumb) img = cachedThumb;
  } catch {}

  if (signal?.aborted) return;
  if (store.config.loadImage) {
    setStore((s) => {
      s.player.mediaArtwork = img;
    });
    metadataObj.artwork = [
      { src: img, sizes: "96x96" },
      { src: img, sizes: "128x128" },
      { src: img, sizes: "192x192" },
      { src: img, sizes: "256x256" },
      { src: img, sizes: "384x384" },
      { src: img, sizes: "512x512" },
    ];
  }

  document.title = data.title + " - Blu";

  if ("mediaSession" in navigator) {
    const { updateMediaSessionPosition } =
      await import("@modules/mediaSession");
    if (signal?.aborted) return;
    updateMediaSessionPosition();
    navigator.mediaSession.metadata = new MediaMetadata(metadataObj);
  }

  // Dynamic fix for tracks with corrupted "Release - Topic" author
  const rawAuthor = data.author?.trim().toLowerCase();
  if (
    !store.offline &&
    (rawAuthor === "release - topic" || rawAuthor === "release")
  ) {
    import("@modules/metadataFixer").then(async (m) => {
      const fixed = await m.fixSingleTrack(data);
      if (fixed.author !== data.author && store.player.stream.id === data.id) {
        void applyMetadata(fixed, signal);
        const { getTracksMap, saveTracksMap } =
          await import("@modules/library");
        const tracks = getTracksMap();
        if (tracks[data.id]) {
          tracks[data.id].author = fixed.author;
          tracks[data.id].authorId = fixed.authorId;
          tracks[data.id].modified = Date.now();
          saveTracksMap(tracks);
          setStore((s) => {
            s.libraryUpdated = (s.libraryUpdated || 0) + 1;
          });
        }
      }
    });
  }
}

async function applyAudioStreams(
  audioStreams: AudioStream[],
  signal: AbortSignal,
) {
  setStore((s) => {
    s.player.status = t("player_audiostreams_setup");
  });
  const filtered = handleXtags(audioStreams);
  const stream = await preferredStream(
    filtered.length ? filtered : audioStreams,
  );
  if (signal.aborted) return;
  if (!stream?.url) {
    streamCache.remove(store.player.stream.id);
    setStore((s) => {
      s.player.status = t("player_unavailable");
      s.player.playbackState = "none";
    });
    return;
  }
  store.player.audio.src = proxyHandler(stream.url);
}

export function playbackFailed() {
  return store.player.playbackState === "none" && Boolean(store.player.status);
}

export function playOrRetry() {
  const { stream, audio } = store.player;
  if (playbackFailed()) {
    streamCache.remove(stream.id);
    return player(stream.id);
  }
  if (audio.src) return audio.play().catch(() => {});
}

let playerAbortController: AbortController;
export async function player(
  id?: string,
  autoplay = true,
  fromDownloads = false,
) {
  if (!id) return;
  playerAbortController?.abort();
  playerAbortController = new AbortController();
  const { signal } = playerAbortController;

  // Detach the previous source before fetching. A failed request must never
  // leave the old track playing under a new title or save progress against it.
  const { audio } = store.player;
  if (audio.src) {
    audio.pause();
    audio.removeAttribute("src");
    audio.load();
  }
  delete audio.dataset.retried;
  audio.dataset.autoplay = String(autoplay);
  setStore((s) => {
    if (s.player.stream.id !== id) {
      s.player.stream = {
        id,
        title: "",
        author: "",
        authorId: "",
        duration: "",
      };
    }
    s.player.currentTime = 0;
    s.player.fullDuration = 0;
    s.player.data = {};
    s.player.playbackState = "loading";
    s.player.status = t("loading");
  });

  if (id.startsWith("nd:")) {
    const { playNavidromeTrack } = await import("@modules/navidrome/playback");
    if (signal.aborted) return;
    return playNavidromeTrack(id, signal);
  }

  const localOnly =
    fromDownloads ||
    store.offline ||
    (store.player.stream.id === id &&
      store.player.context.src === "collection" &&
      store.player.context.id === "cached");
  if (localOnly)
    setStore((s) => {
      s.player.isWatching = false;
    });
  const enforceVideo =
    !localOnly && !store.player.isMusic && store.player.isWatching;

  if (!enforceVideo) {
    try {
      // getCachedOpusUrl is a no-op while caching is off.
      const cachedUrl = await getCachedOpusUrl(id);
      if (signal.aborted) {
        if (cachedUrl) URL.revokeObjectURL(cachedUrl);
        return;
      }
      if (cachedUrl) {
        signal.addEventListener("abort", () => URL.revokeObjectURL(cachedUrl), {
          once: true,
        });
        const { getTrack } = await import("@modules/trackStore");
        if (signal.aborted) return;
        const track = getTrack(id) || store.player.stream;
        if (track?.title) {
          await applyMetadata(
            {
              id,
              title: track.title,
              author: track.author,
              duration: track.duration,
              authorId: track.authorId,
            },
            signal,
          );
        } else if (store.config.sponsorblock) {
          fetchSponsorSegments(id, store.player.stream.author);
        }

        if (signal.aborted) return;
        store.player.audio.src = cachedUrl;
        setStore((s) => {
          s.player.playbackState = autoplay ? "playing" : "paused";
          s.player.status = "";
        });
        if (autoplay) void playOrRetry();
        return;
      }
    } catch (e) {
      if (signal.aborted) return;
      console.warn(
        "[OPFS] Failed to play from cache, falling back to network",
        e,
      );
    }
  }

  if (localOnly) {
    setStore((s) => {
      s.player.playbackState = "none";
      s.player.status = t("player_unavailable");
      s.snackbar = t("download_not_local");
    });
    return;
  }
  if (!store.useSaavn)
    setStore((s) => {
      s.useSaavn = true;
    });
  else if (isTopicAuthor(store.player.stream.author) && !streamCache.get(id))
    return import("../modules/jioSaavn").then((mod) => {
      if (!signal.aborted) return mod.default(signal);
    });

  const getStreamData = await import("@modules/getStreamData").then(
    (mod) => mod.default,
  );
  if (signal.aborted) return;
  const data = await getStreamData(id, signal);
  if (signal.aborted) return;

  if (data && "adaptiveFormats" in data)
    setStore((s) => {
      s.player.data = data;
      s.player.fullDuration = data.lengthSeconds;
    });
  else {
    setStore((s) => {
      s.player.playbackState = "none";
      s.player.status = t("player_unavailable");
      s.player.mediaArtwork = store.config.loadImage
        ? generateImageUrl(id, "mq", isTopicAuthor(s.player.stream.author))
        : "";
      s.snackbar = t("player_unavailable");
    });
    return;
  }

  const invidiousData = data as Invidious;

  await applyMetadata(
    {
      id,
      title: invidiousData.title,
      author: invidiousData.author,
      duration: convertSStoHHMMSS(invidiousData.lengthSeconds),
      authorId: invidiousData.authorId,
    },
    signal,
  );
  if (signal.aborted) return;

  await applyAudioStreams(
    invidiousData.adaptiveFormats
      .filter(
        (f) => f.type.startsWith("audio") && typeof f.url === "string" && f.url,
      )
      .sort((a, b) => parseInt(a.bitrate) - parseInt(b.bitrate)),
    signal,
  );
  if (signal.aborted) return;

  if (store.config.similarContent && !enforceVideo)
    import("@modules/enqueueRelatedStreams").then((mod) =>
      mod.default(invidiousData.recommendedVideos),
    );

  // related streams imported into discovery after 1min 40seconds, short streams are naturally filtered out

  if (store.config.discover)
    import("@modules/setDiscoveries").then((mod) => {
      setTimeout(() => {
        mod.default(id, invidiousData.recommendedVideos);
      }, 1e5);
    });
}
