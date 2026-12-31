import { expect, test } from "bun:test";
import {
  type DownloadRecord,
  updatedDownloads,
  evictionCandidates,
  formatBytes,
} from "../src/modules/downloadHistory";
import {
  expectedAudioBytes,
  completeAudio,
} from "../src/modules/offlineTransfer";

function row(
  id: string,
  status: DownloadRecord["status"] = "saved",
): DownloadRecord {
  return {
    id,
    title: "Item " + id,
    author: "Studio",
    authorId: "U",
    duration: "1:24",
    at: 1,
    bytes: 1024,
    status,
    exportFile: false,
  };
}

test("the latest manual attempt replaces the matching history row", () => {
  const saved = { ...row("first"), at: 2, bytes: 1280 };
  const list = updatedDownloads([row("second"), row("first", "failed")], saved);
  expect(list).toEqual([saved, row("second")]);
  expect(
    updatedDownloads(list, row("first", "removed")).map(
      (entry) => entry.status,
    ),
  ).toEqual(["removed", "saved"]);
});
test("a long failure history never discards active or saved items", () => {
  const history = Array.from({ length: 150 }, (_, index) =>
    row(String(index), "failed"),
  );
  const next = updatedDownloads(
    [...history, row("active", "saving"), row("saved")],
    row("new", "file"),
  );
  expect(next.length).toBe(102);
  expect(next[0].id).toBe("new");
  expect(next.slice(-2).map((item) => item.id)).toEqual(["active", "saved"]);
});
test("automatic cache cleanup protects manual downloads, including in-flight saves", () => {
  const auto = Array.from({ length: 101 }, (_, index) => String(index));
  const protectedIds = [row("manual"), row("saving", "saving")];
  expect(
    evictionCandidates(
      [...auto.slice(0, 100), "manual", "saving"],
      protectedIds,
    ),
  ).toEqual([]);
  const expired = evictionCandidates(
    [...auto, "manual", "saving"],
    protectedIds,
  );
  expect(expired).toEqual(auto.slice(50).reverse());
});
test("progress discloses received bytes even if total length is unknown", () => {
  const stream = new Response(new Uint8Array(4096), {
    headers: { "Content-Type": "audio/webm" },
  });
  expect(expectedAudioBytes(stream)).toBe(0);
  expect(completeAudio(0, 4096, 4096)).toBe(true);
  expect(formatBytes(4096, "en")).toBe("4 KB");
  expect(formatBytes(2621440, "en")).toBe("2.5 MB");
  expect(formatBytes(0, "sw")).toBe("0 B");
});
test("a server error body with a successful HTTP status is not audio", () => {
  for (const type of ["application/problem+json", "image/png", "text/html"]) {
    expect(
      expectedAudioBytes(
        new Response("error", { headers: { "Content-Type": type } }),
      ),
    ).toBeNull();
  }
});
