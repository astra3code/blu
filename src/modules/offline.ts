import { createSignal } from "solid-js";
import { store, setStore, t, openSubView } from "@stores";
import { isTopicAuthor, stripTopic } from "@utils";
import {
  inFlight,
  getOpfsAudioDir,
  cacheTrackThumbnail,
  touchCachedTrack,
  getCachedTrackIdsSync,
  writeCachedIds,
  deleteCachedOpus,
} from "./audioCache";
import { readAudio, writeAudio, removeAudio } from "./offlineFiles";
import {
  evictionCandidates,
  readDownloads,
  rememberDownload,
  forgetDownload,
  formatBytes,
  markRemoved,
} from "./downloadHistory";
import { getTrack, putTrack } from "./trackStore";

type Transfer = {
  status: "saving" | "failed";
  track: TrackItem;
  exportFile: boolean;
  automatic: boolean;
  received: number;
  expected: number;
  percent?: number;
  quota?: boolean;
};
const [transfers, setTransfers] = createSignal<Record<string, Transfer>>({});
export const transferFor = (id: string) => transfers()[id];
export const offlineJobs = transfers;
let noticeTimeout: ReturnType<typeof setTimeout> | undefined;
function refresh() {
  setStore((s) => {
    s.libraryUpdated++;
  });
}
export function clearTransfers() {
  setTransfers({});
  markRemoved(readDownloads().map((entry) => entry.id));
  setStore((s) => {
    s.downloadNotice = undefined;
  });
  refresh();
}
function report(id: string, transfer?: Transfer) {
  setTransfers((previous) => {
    const next = { ...previous };
    if (transfer) next[id] = transfer;
    else delete next[id];
    return next;
  });
}
export function dismissTransfer(id: string) {
  if (inFlight.has(id)) return;
  report(id);
  forgetDownload(id);
  refresh();
}
export function cancelTransfer(id: string) {
  inFlight.get(id)?.abort();
}
export function showDownloads() {
  openSubView("library");
  setStore((s) => {
    s.config.libraryTab = "downloads";
    s.nav.player.state = false;
    s.downloadNotice = undefined;
  });
  requestAnimationFrame(() => {
    document
      .querySelector(".right-panel")
      ?.scrollIntoView({ behavior: "instant" });
    store.nav.library.ref?.scrollTo({ top: 0, behavior: "instant" });
  });
}
export function progressText(job: Transfer) {
  if (job.status === "failed")
    return t(job.quota ? "download_space" : "download_failed");
  if (!job.received) return t("download_preparing");
  const bytes = formatBytes(job.received, store.locale);
  return job.percent === undefined
    ? bytes
    : job.percent +
        "% · " +
        bytes +
        " / " +
        formatBytes(job.expected, store.locale);
}
function notify(id: string, finished = false) {
  clearTimeout(noticeTimeout);
  const active = Object.values(transfers()).find(
    (job) => !job.automatic && job.status === "saving",
  );
  const next = active?.track.id || id;
  setStore((s) => {
    s.downloadNotice = next;
  });
  if (finished && !active)
    noticeTimeout = setTimeout(() => {
      setStore((s) => {
        if (s.downloadNotice === next) s.downloadNotice = undefined;
      });
    }, 5500);
}

// Only the index is consulted for playback. Commit it after the browser has
// closed and verified the complete audio file, including after an export.
export async function saveDownload(
  item: TrackItem,
  exportFile = false,
  automatic = false,
) {
  const { id, title, author, authorId, duration } = item;
  const track = { id, title, author, authorId, duration };
  const keep = store.config.cachingMode !== "off";
  if (!id || id.startsWith("nd:") || inFlight.has(id) || (!keep && !exportFile))
    return;
  if (
    automatic &&
    (store.offline ||
      getCachedTrackIdsSync().includes(id) ||
      readDownloads().some(
        (entry) => entry.id === id && entry.status === "removed",
      ))
  )
    return;
  const controller = new AbortController();
  const { signal } = controller;
  inFlight.set(id, controller);
  const job: Transfer = {
    track,
    status: "saving",
    exportFile,
    automatic,
    received: 0,
    expected: 0,
  };
  report(id, job);
  if (!automatic) notify(id);
  let partial = false;
  let committed = false;
  let failed = false;
  let logged = false;
  try {
    let file =
      keep && getCachedTrackIdsSync().includes(id) ? await readAudio(id) : null;
    signal.throwIfAborted();
    if (!file) {
      if (getCachedTrackIdsSync().includes(id))
        writeCachedIds(getCachedTrackIdsSync().filter((key) => key !== id));
      if (!automatic) {
        rememberDownload(track, "saving", exportFile);
        logged = true;
      }
      if (navigator.onLine === false) throw new Error("Offline");
      const { downloadSource } = await import("./downloadSource");
      const res = await downloadSource(id, signal, exportFile);
      signal.throwIfAborted();
      partial = keep;
      file = await writeAudio(id, res, signal, keep, (received, expected) => {
        report(id, {
          ...job,
          received,
          expected,
          percent: expected
            ? Math.min(99, Math.floor((100 * received) / expected))
            : undefined,
        });
      });
    }
    if (keep) {
      if (!getTrack(id)) await putTrack({ ...track, modified: Date.now() });
      signal.throwIfAborted();
      touchCachedTrack(id);
      if (!getCachedTrackIdsSync().includes(id))
        throw new DOMException("Index full", "QuotaExceededError");
      committed = true;
      partial = false;
    }
    if (!automatic)
      rememberDownload(track, keep ? "saved" : "file", exportFile, file.size);
    if (exportFile) {
      const { exportAudio } = await import("./downloadSource");
      signal.throwIfAborted();
      const artist = stripTopic(author || "");
      await exportAudio(
        file,
        id,
        artist ? artist + " - " + title : title || id,
      );
    }
    if (keep && store.config.loadImage && !store.offline)
      void cacheTrackThumbnail(id, isTopicAuthor(author))
        .then((ok) => {
          if (ok) refresh();
        })
        .catch(() => {});
  } catch (error) {
    if (!signal.aborted) {
      failed = true;
      const quota =
        error instanceof DOMException && error.name === "QuotaExceededError";
      if (!automatic && !committed)
        rememberDownload(track, "failed", exportFile);
      report(id, { ...job, status: "failed", quota });
    } else if (
      logged &&
      !committed &&
      store.config.cachingMode !== "off" &&
      readDownloads().some(
        (entry) => entry.id === id && entry.status === "saving",
      )
    ) {
      rememberDownload(track, "cancelled", exportFile);
    }
  } finally {
    if (partial) await removeAudio(id, await getOpfsAudioDir());
    inFlight.delete(id);
    if (!failed) report(id);
    refresh();
    if (!automatic) notify(signal.aborted ? "" : id, true);
  }
}

export async function cacheTracks(ids: string[], automatic = false) {
  for (const id of ids) {
    if (store.config.cachingMode === "off") break;
    const track = getTrack(id);
    if (track) await saveDownload(track, false, automatic);
  }
  return enforceCacheLimit();
}

export async function enforceCacheLimit(): Promise<string[]> {
  if (store.config.cachingMode === "off") return [];
  const evicted: string[] = [];
  for (const id of evictionCandidates(
    getCachedTrackIdsSync(),
    readDownloads(),
  )) {
    if (inFlight.has(id)) continue;
    if (await deleteCachedOpus(id)) evicted.push(id);
  }
  if (evicted.length) {
    writeCachedIds(
      getCachedTrackIdsSync().filter((id) => !evicted.includes(id)),
    );
    refresh();
  }
  return evicted;
}

export async function audioSizes(ids: string[]) {
  const sizes = new Map<string, number>();
  if (!ids.length) return sizes;
  const dir = await getOpfsAudioDir();
  for (const id of ids) {
    const file = await readAudio(id, dir);
    if (file) sizes.set(id, file.size);
  }
  return sizes;
}
