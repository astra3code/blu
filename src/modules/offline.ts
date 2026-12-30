import { expectedAudioBytes, completeAudio } from "./offlineTransfer";
import { createSignal } from "solid-js";
import { store, setStore } from "@stores";
import { proxyHandler } from "./playback";
import {
  inFlight,
  getOpfsAudioDir,
  isTrackCached,
  isThumbnailCached,
  cacheTrackThumbnail,
  touchCachedTrack,
  getCachedTrackIdsSync,
  writeCachedIds,
  thumbIdFromFileName,
  removeThumbnailFiles,
} from "./audioCache";

// Only successful saves belong in the persistent offline index.
type Transfer = { status: "saving" | "failed"; percent?: number };
const [transfers, setTransfers] = createSignal<Record<string, Transfer>>({});
export const transferFor = (id: string) => transfers()[id];
export const offlineJobs = transfers;
export function clearTransfers() {
  setTransfers({});
}
function report(id: string, transfer?: Transfer) {
  setTransfers((previous) => {
    const next = { ...previous };
    if (transfer) next[id] = transfer;
    else delete next[id];
    return next;
  });
}
export async function offlineBytes() {
  const dir = await getOpfsAudioDir();
  if (!dir) return null;
  const sizes = await measure(dir);
  return Array.from(sizes.values()).reduce((n, size) => n + size, 0);
}

/**
 * Fetches and saves the highest-quality Opus audio stream directly to OPFS.
 * Prioritizes itag 251 (~160 kbps Opus), with fallbacks to other Opus bitrates.
 * Also caches the track thumbnail alongside the audio track.
 */
async function cacheHighestQualityOpus(
  id: string,
  music?: boolean,
): Promise<boolean> {
  if (!id || store.config.cachingMode === "off") return false;
  if (inFlight.has(id) || id.startsWith("nd:")) return false;
  const controller = new AbortController();
  const { signal } = controller;
  inFlight.set(id, controller);
  report(id, { status: "saving" });
  let partial: FileSystemDirectoryHandle | undefined;
  let saved = false;
  try {
    if (getCachedTrackIdsSync().includes(id) && (await isTrackCached(id))) {
      if (signal.aborted) return false;
      saved = true;
      touchCachedTrack(id);
      if (!(await isThumbnailCached(id, music))) {
        cacheTrackThumbnail(id, music).catch(() => {});
      }
      return true;
    }

    if (signal.aborted) return false;
    // Drop a stale id left by an interrupted save in an older version.
    if (getCachedTrackIdsSync().includes(id))
      writeCachedIds(getCachedTrackIdsSync().filter((entry) => entry !== id));
    const getStreamData = await import("@modules/getStreamData").then(
      (m) => m.default,
    );
    const data = await getStreamData(id, signal);

    if (
      !data ||
      !("adaptiveFormats" in data) ||
      !Array.isArray(data.adaptiveFormats)
    ) {
      return false;
    }

    const audioStreams = data.adaptiveFormats.filter(
      (s: { type?: string; url?: string }) =>
        s.type?.startsWith("audio/") && s.url,
    );

    if (audioStreams.length === 0) return false;

    // 1. Prioritize itag 251 (Opus ~160kbps, YouTube's highest audio quality)
    let bestStream = audioStreams.find((s: { url: string }) =>
      s.url.includes("itag=251"),
    );

    // 2. Fallback: highest bitrate Opus stream
    if (!bestStream) {
      const opusStreams = audioStreams
        .filter((s: { type: string }) => s.type.includes("opus"))
        .sort(
          (a: { bitrate?: string }, b: { bitrate?: string }) =>
            parseInt(b.bitrate || "0", 10) - parseInt(a.bitrate || "0", 10),
        );
      if (opusStreams.length > 0) bestStream = opusStreams[0];
    }

    // 3. Fallback: highest bitrate audio stream of any format
    if (!bestStream) {
      bestStream = audioStreams.sort(
        (a: { bitrate?: string }, b: { bitrate?: string }) =>
          parseInt(b.bitrate || "0", 10) - parseInt(a.bitrate || "0", 10),
      )[0];
    }

    if (!bestStream?.url) return false;

    const streamUrl = proxyHandler(bestStream.url, true);
    const res = await fetch(streamUrl, { signal });
    const expected = expectedAudioBytes(res);
    if (expected === null || !res.body) return false;

    const dir = await getOpfsAudioDir();
    if (!dir) return false;

    signal.throwIfAborted();
    partial = dir;
    const fileHandle = await dir.getFileHandle(`${id}.opus`, { create: true });
    const writable = await fileHandle.createWritable();
    let received = 0;
    let previous = -1;
    const counter = new TransformStream<Uint8Array, Uint8Array>({
      transform(chunk, stream) {
        received += chunk.byteLength;
        const percent = expected
          ? Math.min(99, Math.floor((100 * received) / expected))
          : 0;
        if (expected && percent !== previous) {
          previous = percent;
          report(id, { status: "saving", percent });
        }
        stream.enqueue(chunk);
      },
    });
    await res.body.pipeThrough(counter).pipeTo(writable, { signal });
    const file = await fileHandle.getFile();
    if (!completeAudio(expected, received, file.size) || signal.aborted)
      return false;

    touchCachedTrack(id);
    if (!getCachedTrackIdsSync().includes(id)) return false;
    saved = true;
    partial = undefined;
    report(id);
    setStore((s) => {
      s.libraryUpdated++;
    });

    // Cache thumbnail alongside the opus audio track
    await cacheTrackThumbnail(id, music).catch(() => {});

    console.log(
      `[OPFS] Successfully cached highest quality Opus and thumbnail for: ${id}`,
    );
    return true;
  } catch (err) {
    console.warn(`[OPFS] Failed to cache track ${id}:`, err);
    return false;
  } finally {
    if (partial) await partial.removeEntry(id + ".opus").catch(() => {});
    inFlight.delete(id);
    report(id, saved || signal.aborted ? undefined : { status: "failed" });
    setStore((s) => {
      s.libraryUpdated++;
    });
  }
}

/**
 * Caches a batch of tracks in descending priority, then trims the cache to the
 * configured ceiling. Returns the track IDs that eviction removed.
 */
export async function cacheTracks(
  ids: string[],
  music?: boolean,
): Promise<string[]> {
  if (store.config.cachingMode === "off") return [];

  for (const id of ids) {
    if (id) await cacheHighestQualityOpus(id, music);
  }

  return enforceCacheLimit();
}

/**
 * Evicts least-recently-used tracks until the cache fits within storage limits.
 * Returns the evicted track IDs.
 */
export async function enforceCacheLimit(): Promise<string[]> {
  if (store.config.cachingMode === "off") return [];

  const dir = await getOpfsAudioDir();
  if (!dir) return [];

  const sizes = await measure(dir);
  // Oldest first, so the tail of the recency list is the first to go.
  const known = getCachedTrackIdsSync();
  const byAge = [
    ...known.filter((id) => sizes.has(id)),
    ...[...sizes.keys()].filter((id) => !known.includes(id)),
  ].reverse();

  const evicted: string[] = [];
  // Preserve the existing cache policy of trimming to 50 when it exceeds 100.
  if (byAge.length > 100) {
    for (const id of byAge) {
      if (byAge.length - evicted.length <= 50) break;
      if (inFlight.has(id)) continue;
      try {
        await dir.removeEntry(`${id}.opus`);
      } catch {}
      await removeThumbnailFiles(dir, id);

      evicted.push(id);
    }
  }

  if (evicted.length) {
    writeCachedIds(
      getCachedTrackIdsSync().filter((id) => !evicted.includes(id)),
    );
    setStore((s) => {
      s.libraryUpdated++;
    });
    console.log(`[OPFS] Evicted ${evicted.length} track(s)`);
  }

  return evicted;
}

async function measure(dir: FileSystemDirectoryHandle) {
  const sizes = new Map<string, number>();
  // @ts-ignore - values() iterator exists on modern FileSystemDirectoryHandle
  for await (const entry of dir.values()) {
    if (entry.kind === "file") {
      if (inFlight.has(entry.name.replace(/\.opus$/, ""))) continue;
      if (entry.name.endsWith(".opus")) {
        const id = entry.name.replace(/\.opus$/, "");
        sizes.set(id, (sizes.get(id) || 0) + (await entry.getFile()).size);
      } else if (entry.name.endsWith(".thumb")) {
        const id = thumbIdFromFileName(entry.name);
        sizes.set(id, (sizes.get(id) || 0) + (await entry.getFile()).size);
      }
    }
  }

  return sizes;
}
