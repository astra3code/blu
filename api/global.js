import { artwork } from "./tanzania.js";

const source =
  "https://music.apple.com/us/playlist/top-100-global/pl.d25f5d1181894928af76c85c967f8f31";

// Only send the normalized public chart to clients, never the source page or preview media.
export function globalRows(html) {
  try {
    const raw = html.match(
      /<script\b[^>]*\bid=["']serialized-server-data["'][^>]*>([\s\S]*?)<\/script>/i,
    )?.[1];
    if (!raw) return [];
    for (const block of JSON.parse(raw).data ?? []) {
      for (const section of block?.data?.sections ?? []) {
        if (!Array.isArray(section?.items)) continue;
        const items = section.items.slice(0, 100).flatMap((entry, index) => {
          if (
            typeof entry?.title !== "string" ||
            typeof entry.artistName !== "string"
          )
            return [];
          const title = entry.title.trim(),
            artist = entry.artistName.trim();
          if (!title || !artist) return [];
          const template = entry.artwork?.dictionary?.url;
          const cover =
            typeof template === "string"
              ? artwork(
                  template
                    .replace("{w}", "300")
                    .replace("{h}", "300")
                    .replace("{f}", "jpg"),
                )
              : undefined;
          return [
            { rank: index + 1, title, artist, ...(cover ? { cover } : {}) },
          ];
        });
        if (items.length) return items;
      }
    }
  } catch {
    return [];
  }
  return [];
}

export default async function handler(_request, response) {
  try {
    const page = await fetch(source, {
      signal: AbortSignal.timeout(7500),
      redirect: "error",
    });
    if (page.ok) {
      const items = globalRows(await page.text());
      if (items.length) {
        response.setHeader(
          "Cache-Control",
          "public, s-maxage=21600, stale-while-revalidate=86400",
        );
        return response.status(200).json({ items });
      }
    }
  } catch {
    // Regional and personal shelves handle a missing global feed independently.
  }
  return response.status(503).json({ items: [] });
}
