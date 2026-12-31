// Public chart metadata only. No listener identifiers, preview URLs or audio.
const sources = [
  "https://rss.marketingtools.apple.com/api/v2/tz/music/most-played/25/songs.json",
  "https://rss.applemarketingtools.com/api/v2/tz/music/most-played/25/songs.json",
];

export function artwork(raw) {
  if (typeof raw !== "string") return;
  try {
    const url = new URL(raw);
    if (
      url.protocol === "https:" &&
      /^is\d+(?:-ssl)?\.mzstatic\.com$/i.test(url.host) &&
      !url.username &&
      !url.password &&
      !url.search &&
      !url.hash &&
      /\.(?:png|jpe?g|webp)$/i.test(url.pathname)
    )
      return url.href;
  } catch {
    // A missing image does not change the position of a chart item.
  }
}

export function chartRows(feed) {
  if (!Array.isArray(feed?.results)) return [];
  return feed.results.slice(0, 25).flatMap((row, index) => {
    if (
      typeof row?.name !== "string" ||
      !row.name.trim() ||
      typeof row.artistName !== "string" ||
      !row.artistName.trim()
    )
      return [];
    const cover = artwork(row.artworkUrl100);
    return [
      {
        ...(cover ? { cover } : {}),
        rank: index + 1,
        title: row.name.trim(),
        artist: row.artistName.trim(),
      },
    ];
  });
}

export async function loadChart(request = fetch) {
  for (const url of sources) {
    try {
      const source = await request(url, { signal: AbortSignal.timeout(3500) });
      if (!source.ok) continue;
      const { feed } = await source.json();
      const items = chartRows(feed);
      if (items.length) return items;
    } catch {
      // The search shortcuts remain available if both hosts fail.
    }
  }
  return [];
}

export default async function handler(_request, response) {
  const items = await loadChart();
  if (!items.length) return response.status(503).json({ items });
  response.setHeader(
    "Cache-Control",
    "public, s-maxage=3600, stale-while-revalidate=21600",
  );
  return response.status(200).json({ items });
}
