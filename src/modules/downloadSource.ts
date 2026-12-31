import { store } from "@stores";
import { streamCache } from "./audioCache";
import { expectedAudioBytes } from "./offlineTransfer";

export async function exportAudio(
  blob: Blob,
  id: string,
  filenameBase: string,
) {
  const safeName =
    filenameBase
      .replace(/[<>:"/\\|?*\p{Cc}]/gu, "")
      .replace(/\s+/g, " ")
      .trim() || id;
  // The stored .opus name is internal. Use the actual container for Files.
  const prefix = new Uint8Array(await blob.slice(0, 12).arrayBuffer());
  const ext =
    prefix[0] === 0x1a &&
    prefix[1] === 0x45 &&
    prefix[2] === 0xdf &&
    prefix[3] === 0xa3
      ? ".webm"
      : String.fromCharCode(...prefix.slice(4, 8)) === "ftyp"
        ? ".m4a"
        : ".opus";
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = safeName.toLowerCase().endsWith(ext)
    ? safeName
    : safeName + ext;
  document.body.appendChild(link);
  link.click();
  document.body.removeChild(link);
  setTimeout(() => URL.revokeObjectURL(url), 60000);
}

const pickBestAudio = (data: Invidious | Record<string, unknown>) => {
  if (
    !data ||
    !("adaptiveFormats" in data) ||
    !Array.isArray(data.adaptiveFormats)
  ) {
    return undefined;
  }
  const formats: AudioStream[] = data.adaptiveFormats.filter(
    (s: { type?: string; url?: string }) =>
      s.type?.startsWith("audio/") && s.url,
  );
  if (!formats.length) return undefined;
  const supported = formats.filter((format) =>
    store.player.audio.canPlayType(format.type),
  );
  const audioStreams = supported.length ? supported : formats;

  let best = audioStreams.find((s: { url: string }) =>
    s.url.includes("itag=251"),
  );
  if (!best) {
    const opusStreams = audioStreams
      .filter((s: { type: string }) => s.type.includes("opus"))
      .sort(
        (a: { bitrate?: string }, b: { bitrate?: string }) =>
          parseInt(b.bitrate || "0", 10) - parseInt(a.bitrate || "0", 10),
      );
    if (opusStreams.length) best = opusStreams[0];
  }
  if (!best) {
    best = audioStreams.sort(
      (a: { bitrate?: string }, b: { bitrate?: string }) =>
        parseInt(b.bitrate || "0", 10) - parseInt(a.bitrate || "0", 10),
    )[0];
  }
  return best;
};

export async function downloadSource(
  id: string,
  signal: AbortSignal,
  exportFile: boolean,
) {
  const { default: getStreamData } = await import("./getStreamData");
  const exclude: string[] = [];
  for (let attempt = 0; attempt < (exportFile ? 3 : 1); attempt++) {
    signal.throwIfAborted();
    if (attempt) streamCache.remove(id);
    const data = await getStreamData(id, signal, exclude);
    const stream = pickBestAudio(data);
    if (!stream?.url) break;
    const proxy = ("proxy" in data && data.proxy) || store.player.proxy;
    const candidates = [stream.url];
    if (proxy && !stream.url.includes("&fallback")) {
      try {
        const proxied = stream.url.replace(new URL(stream.url).origin, proxy);
        if (proxied !== stream.url) candidates.unshift(proxied);
      } catch {}
    }
    for (const url of candidates) {
      signal.throwIfAborted();
      try {
        const res = await fetch(url, { signal });
        if (expectedAudioBytes(res) !== null) return res;
        await res.body?.cancel();
      } catch {
        signal.throwIfAborted();
      }
    }
    if (!proxy || exclude.includes(proxy)) break;
    exclude.push(proxy);
  }
  throw new Error("Audio unavailable");
}
