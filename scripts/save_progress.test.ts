// Mock browser globals for test environment
if (typeof (globalThis as any).location === "undefined") {
  (globalThis as any).location = new URL("https://ytify.app/");
}
if (typeof (globalThis as any).history === "undefined") {
  (globalThis as any).history = {
    state: {},
    // updateParam re-reads the browser URL before each change.
    replaceState: (state: unknown, _title: string, url: string) => {
      (history as { state: unknown }).state = state;
      location.href = new URL(url, location.href).href;
    },
  };
}
if (typeof (globalThis as any).document === "undefined") {
  (globalThis as any).document = {
    title: "",
    activeElement: null,
    documentElement: { lang: "en", style: { setProperty: () => {} } },
  };
}
if (typeof (globalThis as any).Audio === "undefined") {
  (globalThis as any).Audio = class {
    currentTime = 0;
    volume = 1;
    play = async () => {};
    pause = () => {};
    addEventListener = () => {};
  };
}
if (typeof (globalThis as any).navigator === "undefined") {
  (globalThis as any).navigator = {
    language: "en-US",
    mediaCapabilities: {
      decodingInfo: async () => ({ supported: true }),
    },
  };
} else if (!(globalThis as any).navigator.mediaCapabilities) {
  (globalThis as any).navigator.mediaCapabilities = {
    decodingInfo: async () => ({ supported: true }),
  };
}

import { describe, expect, test, beforeEach } from "bun:test";
import recoverMedia from "../src/modules/audioErrorHandler";
import {
  store,
  setStore,
  params,
  updateParam,
  clearSearch,
  getSearchResults,
} from "../src/store";
import {
  applyMetadata,
  player,
  playbackFailed,
  playOrRetry,
} from "../src/modules/playback";
import {
  getSavedProgress,
  setSavedProgress,
  removeSavedProgress,
  PROGRESS_TTL_MS,
} from "../src/utils";

const memoryStorage = new Map<string, string>();
if (typeof (globalThis as any).localStorage === "undefined") {
  (globalThis as any).localStorage = {
    get length() {
      return memoryStorage.size;
    },
    key: (i: number) => Array.from(memoryStorage.keys())[i] ?? null,
    getItem: (k: string) => memoryStorage.get(k) ?? null,
    setItem: (k: string, v: string) => {
      memoryStorage.set(k, v);
    },
    removeItem: (k: string) => {
      memoryStorage.delete(k);
    },
    clear: () => {
      memoryStorage.clear();
    },
  };
}

describe("player save progress and URL params", () => {
  beforeEach(() => {
    localStorage.clear();
    updateParam("s");
    updateParam("t");
    setStore((s) => {
      s.player.saveProgress = false;
    });
  });

  test("saveProgress defaults to false when t param is absent", () => {
    expect(store.player.saveProgress).toBe(false);
    expect(params.has("s")).toBe(false);
    expect(params.has("t")).toBe(false);
  });

  test("clearing a search keeps playback parameters and ignores late results", async () => {
    updateParam("s", "episode");
    updateParam("t", "60");
    const original = globalThis.fetch;
    let resolve!: (response: Response) => void;
    const response = new Promise<Response>((done) => {
      resolve = done;
    });
    globalThis.fetch = (() => response) as unknown as typeof fetch;
    try {
      const pending = getSearchResults(true, "ocean", "album");
      expect(params.get("q")).toBe("ocean");
      expect(params.get("f")).toBe("album");
      clearSearch();
      resolve(Response.json([{ id: "late", type: "album" }]));
      await pending;
      expect(store.search.results).toEqual([]);
      expect(store.search.query).toBe("");
      expect(store.search.isLoading).toBe(false);
      expect(params.has("q")).toBe(false);
      expect(params.has("f")).toBe(false);
      expect(params.get("s")).toBe("episode");
      expect(params.get("t")).toBe("60");
    } finally {
      globalThis.fetch = original;
    }
  });

  test("retrying the picture never starts playback or marks the audio unavailable", async () => {
    const originalError = globalThis.MediaError;
    const { proxy, playbackState, status } = store.player;
    let started = false;
    const video = {
      tagName: "VIDEO",
      src: "https://media.test/clip?itag=1",
      dataset: {},
      pause() {},
      async play() {
        started = true;
      },
    } as unknown as HTMLVideoElement;
    try {
      if (!originalError) {
        Object.defineProperty(globalThis, "MediaError", {
          configurable: true,
          value: { MEDIA_ERR_ABORTED: 1 },
        });
      }
      setStore((s) => {
        s.player.proxy = "https://proxy.test";
        s.player.playbackState = "paused";
        s.player.status = "";
      });
      await Promise.resolve();
      expect(await recoverMedia(video)).toBe(true);
      expect(video.src).toBe("https://proxy.test/clip?itag=1");
      expect(started).toBe(false);
      video.src += "&fallback";
      expect(await recoverMedia(video)).toBe(false);
      expect(store.player.playbackState).toBe("paused");
      expect(store.player.status).toBe("");
    } finally {
      if (!originalError) Reflect.deleteProperty(globalThis, "MediaError");
      setStore((s) => {
        s.player.proxy = proxy;
        s.player.playbackState = playbackState;
        s.player.status = status;
      });
    }
  });

  test("a failed track switch stops the old source and retry resolves the selected track", async () => {
    const originalFetch = globalThis.fetch;
    const originalAudio = store.player.audio;
    const originalSelector = document.querySelector;
    document.querySelector = () => null;
    const originalInstance = store.config.invidiousInstance;
    const originalTrack = { ...store.player.stream };
    const requests: string[] = [];
    const media = {
      src: "https://media.test/previous",
      paused: false,
      dataset: {},
      pause() {
        this.paused = true;
      },
      removeAttribute(name: string) {
        if (name === "src") this.src = "";
      },
      load() {},
    };
    globalThis.fetch = (async (url: string) => {
      requests.push(url);
      if (requests.length === 1) return new Response(null, { status: 503 });
      return Response.json({
        title: "Next episode",
        author: "Studio",
        authorId: "UC1",
        lengthSeconds: 100,
        adaptiveFormats: [
          { type: "audio/webm", url: "https://media.test/next?itag=250" },
        ],
      });
    }) as unknown as typeof fetch;
    try {
      setStore((s) => {
        s.config.invidiousInstance = "https://example.test";
        s.player.audio = media as unknown as HTMLAudioElement;
        s.player.stream = {
          id: "next",
          title: "Next episode",
          author: "Studio",
          authorId: "UC1",
          duration: "1:40",
        };
        s.player.currentTime = 45;
        s.player.fullDuration = 100;
      });
      await Promise.resolve();
      await player("next");
      expect(store.player.audio.paused).toBe(true);
      expect(store.player.audio.src).toBe("");
      expect(store.player.currentTime).toBe(0);
      expect(store.player.fullDuration).toBe(0);
      expect(store.player.stream.title).toBe("Next episode");
      expect(playbackFailed()).toBe(true);
      await playOrRetry();
      expect(
        requests.filter((url) => url.endsWith("/videos/next")),
      ).toHaveLength(2);
      expect(playbackFailed()).toBe(false);
      expect(store.player.audio.src).toBe("https://media.test/next?itag=250");
    } finally {
      globalThis.fetch = originalFetch;
      document.querySelector = originalSelector;
      setStore((s) => {
        s.player.audio = originalAudio;
        s.player.stream = originalTrack;
        s.player.status = "";
        s.player.playbackState = "none";
        s.player.fullDuration = 0;
        s.player.data = {};
        s.player.proxy = "";
        s.snackbar = "";
        s.config.invidiousInstance = originalInstance;
      });
    }
  });

  test("enabling save progress adds ?s= and ?t= params", () => {
    setStore((s) => {
      s.player.stream = {
        id: "video123",
        title: "Podcast Ep 1",
        author: "Creator",
        authorId: "creator123",
        duration: "10:00",
      };
      s.player.currentTime = 42;
      // Simulate clicking save progress button to turn it ON
      s.player.saveProgress = true;
    });
    if (store.player.stream.id) updateParam("s", store.player.stream.id);
    updateParam("t", store.player.currentTime.toString());

    expect(store.player.saveProgress).toBe(true);
    expect(params.get("s")).toBe("video123");
    expect(params.get("t")).toBe("42");
  });

  test("disabling save progress removes both ?s= and ?t= params", () => {
    // Setup enabled state
    setStore((s) => {
      s.player.saveProgress = true;
    });
    updateParam("s", "video123");
    updateParam("t", "42");
    expect(params.has("s")).toBe(true);
    expect(params.has("t")).toBe(true);

    // Simulate clicking save progress button to turn it OFF
    setStore((s) => {
      s.player.saveProgress = false;
    });
    updateParam("t");
    updateParam("s");

    expect(store.player.saveProgress).toBe(false);
    expect(params.has("s")).toBe(false);
    expect(params.has("t")).toBe(false);
  });

  test("applyMetadata on music track automatically resets saveProgress and removes ?s= and ?t=", async () => {
    // Enabled for podcast
    setStore((s) => {
      s.player.saveProgress = true;
    });
    updateParam("s", "podcast123");
    updateParam("t", "99");

    // Next track is a music track
    await applyMetadata({
      id: "music456",
      title: "Song Title",
      author: "Artist - Topic",
      authorId: "artist456",
      duration: "03:30",
    });

    expect(store.player.isMusic).toBe(true);
    expect(store.player.saveProgress).toBe(false);
    expect(params.has("s")).toBe(false);
    expect(params.has("t")).toBe(false);
  });

  test("persists progress timestamps in localStorage and deletes on removal", () => {
    const now = 1_000_000;
    setSavedProgress("vidA", 123.7, now);
    expect(getSavedProgress("vidA", now)).toBe(123);

    // Zero or negative removes the entry.
    setSavedProgress("vidA", 0, now);
    expect(getSavedProgress("vidA", now)).toBeNull();

    setSavedProgress("vidB", 45, now);
    removeSavedProgress("vidB", now);
    expect(getSavedProgress("vidB", now)).toBeNull();
    expect(localStorage.getItem("savedProgress")).toBeNull();
  });

  test("expires saved progress entries after 7 days", () => {
    const start = 1_000_000;
    setSavedProgress("oldVid", 90, start);
    setSavedProgress("freshVid", 60, start + PROGRESS_TTL_MS - 1000);

    const checkAt = start + PROGRESS_TTL_MS;
    expect(getSavedProgress("oldVid", checkAt)).toBeNull();
    expect(getSavedProgress("freshVid", checkAt)).toBe(60);
  });
});
