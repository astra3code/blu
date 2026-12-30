import { expect, test } from "bun:test";
import { chartRows, loadChart } from "../api/tanzania.js";
import {
  expectedAudioBytes,
  completeAudio,
} from "../src/modules/offlineTransfer";
import en from "../src/locales/en.json";
import sw from "../src/locales/sw.json";

test("Kiswahili has every English message and preserves substitutions", () => {
  expect(Object.keys(sw).sort()).toEqual(Object.keys(en).sort());
  for (const key of Object.keys(en) as (keyof typeof en)[]) {
    expect(sw[key].trim()).not.toBe("");
    expect(sw[key].split("$").length).toBe(en[key].split("$").length);
  }
});
test("the chart only exposes rank, title and artist and never promotes missing entries", () => {
  const row = {
    name: " Example ",
    artistName: " Studio ",
    url: "private",
    artworkUrl100: "private",
  };
  expect(chartRows({ results: [null, {}, row] })).toEqual([
    { rank: 3, title: "Example", artist: "Studio" },
  ]);
  expect(chartRows({ results: Array(30).fill(row) })).toHaveLength(25);
  expect(chartRows(null)).toEqual([]);
});
test("the Tanzania chart retries on a second host and handles unavailable feeds", async () => {
  const hosts = new Set<string>();
  const rows = await loadChart(async (url: string) => {
    hosts.add(new URL(url).host);
    if (hosts.size === 1) throw new Error("offline");
    return Response.json({
      feed: { results: [{ name: "Sample", artistName: "Studio" }] },
    });
  });
  expect(hosts.size).toBe(2);
  expect(rows[0]?.title).toBe("Sample");
  expect(
    await loadChart(async () => new Response(null, { status: 503 })),
  ).toEqual([]);
  expect(await loadChart(async () => new Response("invalid"))).toEqual([]);
});
test("offline saves reject errors and incomplete ranges", () => {
  const media = (status: number, range: string) =>
    new Response(new Uint8Array(5), {
      status,
      headers: {
        "Content-Type": "audio/webm",
        "Content-Range": range,
        "Content-Length": "5",
      },
    });
  expect(expectedAudioBytes(media(403, ""))).toBeNull();
  expect(
    expectedAudioBytes(
      new Response("<html>error</html>", {
        headers: { "Content-Type": "text/html" },
      }),
    ),
  ).toBeNull();
  expect(expectedAudioBytes(Response.json({ error: true }))).toBeNull();
  expect(expectedAudioBytes(media(206, "bytes 1-5/6"))).toBeNull();
  expect(expectedAudioBytes(media(206, "bytes 0-4/6"))).toBeNull();
  expect(expectedAudioBytes(media(206, "bytes 0-4/5"))).toBe(5);
  expect(expectedAudioBytes(media(200, ""))).toBe(5);
});
test("offline saves require nonempty matching bytes after the file closes", () => {
  expect(completeAudio(5, 4, 4)).toBe(false);
  expect(completeAudio(5, 5, 4)).toBe(false);
  expect(completeAudio(0, 0, 0)).toBe(false);
  expect(completeAudio(0, 5, 5)).toBe(true);
  expect(completeAudio(5, 5, 5)).toBe(true);
});
