import { openDB } from "idb";
import { completeAudio, expectedAudioBytes } from "./offlineTransfer";
import { getOpfsAudioDir } from "./audioCache";

// Store binary data in browser storage, never as base64 in localStorage.
// Browsers without writable OPFS handles can store Blob objects in IndexedDB.
const database = () =>
  openDB("blu_offline", 1, {
    upgrade(db) {
      db.createObjectStore("audio");
    },
  });
let db: ReturnType<typeof database> | undefined;
const blobs = () => (db ??= database());

export async function readAudio(
  id: string,
  dir?: FileSystemDirectoryHandle | null,
): Promise<Blob | null> {
  const folder = dir === undefined ? await getOpfsAudioDir() : dir;
  if (folder) {
    try {
      const file = await (await folder.getFileHandle(id + ".opus")).getFile();
      if (file.size) return file;
    } catch {}
  }
  try {
    const file: Blob | undefined = await (await blobs()).get("audio", id);
    return file?.size ? file : null;
  } catch {
    return null;
  }
}
export async function deleteBlob(id?: string) {
  if (!("indexedDB" in globalThis)) return;
  const storage = await blobs();
  if (id) await storage.delete("audio", id);
  else await storage.clear("audio");
}
export async function removeAudio(
  id: string,
  dir: FileSystemDirectoryHandle | null,
) {
  if (dir) await dir.removeEntry(id + ".opus").catch(() => {});
  await deleteBlob(id).catch(() => {});
}

export async function writeAudio(
  id: string,
  res: Response,
  signal: AbortSignal,
  keep: boolean,
  progress: (received: number, total: number) => void,
): Promise<Blob> {
  const expected = expectedAudioBytes(res);
  if (expected === null || !res.body) throw new Error("Invalid audio response");
  signal.throwIfAborted();
  const dir = keep ? await getOpfsAudioDir() : null;
  let received = 0,
    previous = -1;
  const stream = res.body.pipeThrough(
    new TransformStream<Uint8Array, Uint8Array>({
      transform(chunk, target) {
        received += chunk.byteLength;
        const step = expected
          ? Math.floor((100 * received) / expected)
          : Math.floor(received / 65536);
        if (step !== previous) {
          progress(received, expected);
          previous = step;
        }
        target.enqueue(chunk);
      },
    }),
    { signal },
  );
  let file: Blob;
  if (
    dir &&
    typeof FileSystemFileHandle !== "undefined" &&
    "createWritable" in FileSystemFileHandle.prototype
  ) {
    const handle = await dir.getFileHandle(id + ".opus", { create: true });
    await stream.pipeTo(await handle.createWritable(), { signal });
    file = await handle.getFile();
  } else {
    const blob = await new Response(stream, {
      headers: {
        "Content-Type": res.headers.get("content-type") || "audio/webm",
      },
    }).blob();
    if (keep) {
      signal.throwIfAborted();
      const storage = await blobs();
      await storage.put("audio", blob, id);
      file = await storage.get("audio", id);
    } else file = blob;
  }
  signal.throwIfAborted();
  if (!file || !completeAudio(expected, received, file.size))
    throw new Error("Incomplete audio");
  return file;
}
