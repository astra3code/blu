import { store } from "@stores";
import {
  extractUrlExpiry,
  generateImageUrl,
  hasLS,
  lsGetJSON,
  lsRemove,
  lsSetJSON,
} from "@utils";

const OPFS_DIR = "opus_cache";
const CACHED_STORAGE_KEY = "library_cached";

// In-memory cache for Object URLs to avoid duplicate createObjectURL allocations.
// Keyed by file name, since a track can hold both a landscape and a square thumb.
const thumbnailObjectUrls = new Map<string, string>();

// Tracks whose bytes are being written right now, so reconciliation never
// deletes a file out from under an in-flight cache write.
export const inFlight = new Map<string, AbortController>();

// Music ("- Topic") tracks are shown square, everything else stays 16:9, so each
// variant gets its own file instead of one file serving the wrong aspect ratio.
function thumbFileName(id: string, music?: boolean): string {
  return `${id}${music ? ".sq" : ""}.thumb`;
}

function thumbFileNames(id: string): string[] {
  return [`${id}.thumb`, `${id}.sq.thumb`];
}

export function thumbIdFromFileName(name: string): string {
  return name.replace(/\.thumb$/, "").replace(/\.sq$/, "");
}

export async function removeThumbnailFiles(
  dir: FileSystemDirectoryHandle,
  id: string,
) {
  for (const name of thumbFileNames(id)) {
    await dir?.removeEntry(name).catch(() => {});
    if (thumbnailObjectUrls.has(name)) {
      URL.revokeObjectURL(thumbnailObjectUrls.get(name)!);
      thumbnailObjectUrls.delete(name);
    }
  }
}

/**
 * Returns the track IDs currently cached in local cache state, synchronously.
 * The list is kept most-recently-used first and doubles as the LRU eviction order.
 */
export function getCachedTrackIdsSync(): string[] {
  const parsed = lsGetJSON<unknown>(CACHED_STORAGE_KEY, []);
  return Array.isArray(parsed) ? (parsed as string[]) : [];
}

export function writeCachedIds(ids: string[]) {
  lsSetJSON(CACHED_STORAGE_KEY, ids);
}

/**
 * Returns the FileSystemDirectoryHandle for the OPFS opus audio cache, or null if unsupported.
 */
export async function getOpfsAudioDir(): Promise<FileSystemDirectoryHandle | null> {
  if (
    typeof navigator === "undefined" ||
    !("storage" in navigator) ||
    typeof navigator.storage?.getDirectory !== "function"
  ) {
    return null;
  }
  try {
    const root = await navigator.storage.getDirectory();
    return await root.getDirectoryHandle(OPFS_DIR, { create: true });
  } catch (err) {
    console.warn("[OPFS] Failed to access OPFS directory:", err);
    return null;
  }
}

/**
 * Moves a track to the head of the recency list, marking it as most recently used.
 */
export function touchCachedTrack(id: string) {
  if (!id) return;
  const ids = getCachedTrackIdsSync();
  const index = ids.indexOf(id);
  if (index === 0) return;
  if (index > 0) ids.splice(index, 1);
  ids.unshift(id);
  writeCachedIds(ids);
}

/**
 * Reconciles OPFS against the cached-id list. The list is authoritative: entries
 * with no audio file are dropped, and files no entry vouches for are deleted.
 * This is what keeps a cleaned, re-imported or re-synced library from leaving
 * the origin holding audio that is unreachable from the cached collection.
 * Returns the surviving ids in recency order.
 */
export async function getCachedTrackIds(): Promise<string[]> {
  const known = getCachedTrackIdsSync();
  try {
    const dir = await getOpfsAudioDir();
    const { readAudio } = await import("./offlineFiles");

    const files = new Map<string, string[]>();
    // @ts-ignore - values() iterator exists on modern FileSystemDirectoryHandle
    for await (const entry of dir?.values() ?? []) {
      if (entry.kind !== "file") continue;
      const id = entry.name.endsWith(".opus")
        ? entry.name.replace(/\.opus$/, "")
        : entry.name.endsWith(".thumb")
          ? thumbIdFromFileName(entry.name)
          : null;
      if (!id) continue;
      const names = files.get(id);
      if (names) names.push(entry.name);
      else files.set(id, [entry.name]);
    }

    const survivors = new Set<string>();
    const vouched = new Set(getCachedTrackIdsSync());
    const missing: string[] = [];
    for (const id of vouched) {
      if (inFlight.has(id) || (await readAudio(id, dir))) survivors.add(id);
      else missing.push(id);
    }
    if (missing.length) {
      const { markRemoved } = await import("./downloadHistory");
      markRemoved(missing.filter((id) => !inFlight.has(id)));
    }

    let pruned = 0;
    for (const [id, names] of files) {
      if (
        survivors.has(id) ||
        inFlight.has(id) ||
        (!vouched.has(id) && getCachedTrackIdsSync().includes(id))
      )
        continue;
      for (const name of names) {
        await dir?.removeEntry(name).catch(() => {});
        if (thumbnailObjectUrls.has(name)) {
          URL.revokeObjectURL(thumbnailObjectUrls.get(name)!);
          thumbnailObjectUrls.delete(name);
        }
        pruned++;
      }
    }
    if (pruned) console.log(`[OPFS] Pruned ${pruned} orphaned cache file(s)`);

    const ordered = getCachedTrackIdsSync().filter(
      (id) => survivors.has(id) || !known.includes(id) || inFlight.has(id),
    );
    writeCachedIds(ordered);
    return ordered;
  } catch {
    return known;
  }
}

/**
 * Retrieves a playable Object URL for a cached Opus audio track, or null if not found.
 */
export async function getCachedOpusUrl(id: string): Promise<string | null> {
  if (
    !id ||
    store.config.cachingMode === "off" ||
    !getCachedTrackIdsSync().includes(id)
  )
    return null;
  const { readAudio } = await import("./offlineFiles");
  const file = await readAudio(id);
  if (!file) return null;
  touchCachedTrack(id);
  return URL.createObjectURL(file);
}

/**
 * Checks whether a track's thumbnail image is cached in OPFS for the given variant.
 */
export async function isThumbnailCached(
  id: string,
  music?: boolean,
): Promise<boolean> {
  if (!id) return false;
  try {
    const dir = await getOpfsAudioDir();
    if (!dir) return false;
    const fileHandle = await dir.getFileHandle(thumbFileName(id, music));
    const file = await fileHandle.getFile();
    return Boolean(file && file.size > 0);
  } catch {
    return false;
  }
}

/**
 * Retrieves an Object URL for a cached track thumbnail, or null if not found.
 * Pass the same music flag used to build the image url so the cached blob keeps
 * the aspect ratio the caller is about to render.
 */
export async function getCachedThumbnailUrl(
  id: string,
  music?: boolean,
): Promise<string | null> {
  if (!id || store.config.cachingMode === "off") return null;
  const name = thumbFileName(id, music);
  if (thumbnailObjectUrls.has(name)) {
    return thumbnailObjectUrls.get(name)!;
  }
  try {
    const dir = await getOpfsAudioDir();
    if (!dir) return null;
    const fileHandle = await dir.getFileHandle(name);
    const file = await fileHandle.getFile();
    if (!file || file.size === 0) return null;
    const blob = file.type ? file : file.slice(0, file.size, "image/webp");
    const url = URL.createObjectURL(blob);
    thumbnailObjectUrls.set(name, url);
    return url;
  } catch {
    return null;
  }
}

/**
 * Fetches and saves the track's artwork directly to OPFS as part of the audio cache.
 * The primary source is the exact wsrv url the player renders, so a cached thumbnail
 * is never a different crop or aspect ratio than the live one.
 */
export async function cacheTrackThumbnail(
  id: string,
  music?: boolean,
): Promise<boolean> {
  if (!id || store.config.cachingMode === "off") return false;
  if (await isThumbnailCached(id, music)) return true;

  try {
    const dir = await getOpfsAudioDir();
    if (!dir) return false;

    const candidates = [
      generateImageUrl(id, "maxres", music),
      generateImageUrl(id, "hq", music),
      generateImageUrl(id, "mq", music),
    ];

    let res: Response | null = null;
    for (const url of candidates) {
      if (!url) continue;
      try {
        const attempt = await fetch(url);
        if (attempt.ok && attempt.body) {
          res = attempt;
          break;
        }
      } catch {}
    }

    if (!res) {
      try {
        res = await fetch(`https://i.ytimg.com/vi/${id}/mqdefault.jpg`);
      } catch {}
    }

    if (!res || !res.ok || !res.body || !getCachedTrackIdsSync().includes(id))
      return false;

    const fileHandle = await dir.getFileHandle(thumbFileName(id, music), {
      create: true,
    });
    const writable = await fileHandle.createWritable();
    await res.body.pipeTo(writable);

    console.log(`[OPFS] Successfully cached thumbnail for: ${id}`);
    return true;
  } catch (err) {
    console.warn(`[OPFS] Failed to cache thumbnail for ${id}:`, err);
    return false;
  }
}

/**
 * Deletes a cached Opus track and its thumbnail from OPFS.
 */
export async function deleteCachedOpus(id: string): Promise<boolean> {
  if (!id) return false;
  inFlight.get(id)?.abort();
  try {
    const dir = await getOpfsAudioDir();
    const { removeAudio } = await import("./offlineFiles");
    await removeAudio(id, dir);
    if (dir) await removeThumbnailFiles(dir, id);
    return true;
  } catch {
    return false;
  }
}

/**
 * Clears all cached Opus audio files and thumbnails in OPFS.
 */
export async function clearOpusCache(): Promise<void> {
  for (const controller of inFlight.values()) controller.abort();
  writeCachedIds([]);
  const { clearTransfers } = await import("./offline");
  clearTransfers();
  const { deleteBlob } = await import("./offlineFiles");
  await deleteBlob().catch(() => {});
  for (const url of thumbnailObjectUrls.values()) URL.revokeObjectURL(url);
  thumbnailObjectUrls.clear();
  if (!navigator.storage?.getDirectory) return;
  try {
    const root = await navigator.storage.getDirectory();
    await root.removeEntry(OPFS_DIR, { recursive: true });
  } catch (err) {
    console.warn("[OPFS] Failed to clear opus cache:", err);
  }
}

const STREAM_CACHE_PREFIX = "streamData_";

interface CachedStreamEntry {
  data: Invidious;
  expiresAt: number;
}

function getStreamExpiry(data: Invidious): number | null {
  const formats = Array.isArray(data?.adaptiveFormats)
    ? data.adaptiveFormats.filter((f) => f.type?.startsWith("audio"))
    : [];
  let earliest: number | null = null;
  for (const f of formats) {
    const exp = extractUrlExpiry(f.url);
    if (exp !== null && (earliest === null || exp < earliest)) {
      earliest = exp;
    }
  }
  return earliest;
}

export const streamCache = {
  get: (id: string): Invidious | null => {
    const key = `${STREAM_CACHE_PREFIX}${id}`;
    const entry = lsGetJSON<CachedStreamEntry | null>(key, null);
    if (!entry || typeof entry !== "object" || !("data" in entry)) {
      if (entry !== null) lsRemove(key);
      return null;
    }
    if (typeof entry.expiresAt !== "number" || entry.expiresAt <= Date.now()) {
      lsRemove(key);
      return null;
    }
    return entry.data;
  },
  set: (id: string, data: Invidious) => {
    const expiresAt = getStreamExpiry(data);
    if (!expiresAt || expiresAt <= Date.now()) return;
    lsSetJSON(`${STREAM_CACHE_PREFIX}${id}`, { data, expiresAt });
  },
  remove: (id: string) => {
    lsRemove(`${STREAM_CACHE_PREFIX}${id}`);
  },
  clear: () => {
    if (!hasLS()) return;
    try {
      Object.keys(localStorage).forEach((key) => {
        if (key.startsWith(STREAM_CACHE_PREFIX)) {
          lsRemove(key);
        }
      });
    } catch {
      // ignore storage errors
    }
  },
};
