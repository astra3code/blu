import { lsGetJSON, lsSetJSON, lsRemove } from "@utils";

// Device-local. The library_* namespace is reserved for syncable collections.
const key = "drawer_downloads";
export type DownloadRecord = TrackItem & {
  at: number;
  status: "saving" | "saved" | "failed" | "cancelled" | "file" | "removed";
  bytes: number;
  exportFile: boolean;
};

export function readDownloads(): DownloadRecord[] {
  const log = lsGetJSON<DownloadRecord[]>(key, []);
  return Array.isArray(log)
    ? log.filter(
        (row) =>
          typeof row?.id === "string" &&
          row.id &&
          typeof row.title === "string" &&
          Number.isFinite(row.at) &&
          Math.abs(row.at) <= 8640000000000000,
      )
    : [];
}

export function updatedDownloads(rows: DownloadRecord[], next: DownloadRecord) {
  // Keep the latest attempt per track. Never age out a manual save or active job.
  let past = 0;
  return [next, ...rows.filter((row) => row.id !== next.id)].filter(
    (row) => row.status === "saved" || row.status === "saving" || ++past <= 100,
  );
}

export function rememberDownload(
  track: TrackItem,
  status: DownloadRecord["status"],
  exportFile = false,
  bytes = 0,
) {
  const { id, title, author, duration, authorId } = track;
  const next = {
    id,
    title,
    author,
    authorId,
    duration,
    bytes,
    status,
    exportFile,
    at: Date.now(),
  };
  lsSetJSON(key, updatedDownloads(readDownloads(), next));
}
export function forgetDownload(id?: string) {
  if (!id) {
    lsRemove(key);
    return;
  }
  lsSetJSON(
    key,
    readDownloads().filter((item) => item.id !== id),
  );
}
export function markRemoved(ids: string[]) {
  const removed = new Set(ids);
  const log = readDownloads();
  if (log.some((row) => removed.has(row.id) && row.status === "saved"))
    lsSetJSON(
      key,
      log.map((row) =>
        removed.has(row.id) && row.status === "saved"
          ? { ...row, status: "removed" }
          : row,
      ),
    );
}

export function evictionCandidates(ids: string[], records: DownloadRecord[]) {
  const pinned = new Set(
    records
      .filter((item) => item.status === "saved" || item.status === "saving")
      .map((item) => item.id),
  );
  const automatic = ids.filter((id) => !pinned.has(id));
  return automatic.length > 100 ? automatic.slice(50).reverse() : [];
}

export function formatBytes(bytes: number, locale: string) {
  const unit =
    bytes >= 1073741824 ? 3 : bytes >= 1048576 ? 2 : bytes >= 1024 ? 1 : 0;
  return (
    new Intl.NumberFormat(locale, {
      maximumFractionDigits: unit > 0 ? 1 : 0,
    }).format(bytes / 1024 ** unit) +
    " " +
    ["B", "KB", "MB", "GB"][unit]
  );
}
