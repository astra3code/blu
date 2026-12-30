/*
> Get all related streams of a stream
> Check if stream exists in stream history or trash history or queue, if not enqueue it
> sometimes users will remove items from queue manually,
> we need to account for this using the trashHistory array
*/

import { store, setStore, addToQueue } from "@stores";
import { convertSStoHHMMSS, isTopicAuthor } from "@utils";

export default function (data: RecommendedVideo[]) {
  const { isMusic, stream } = store.player;
  const currentTitle = stream.title;

  const tracksToAdd: TrackItem[] = data
    .filter((item) => {
      const id = item.videoId;
      return (
        item.lengthSeconds > 45 &&
        !(sessionStorage.getItem("trashHistory") || "").includes(id) &&
        (!isMusic || isTopicAuthor(item.author))
      );
    })
    .map((item) => ({
      id: item.videoId,
      title: item.title,
      author: item.author,
      authorId: item.authorId,
      duration: convertSStoHHMMSS(item.lengthSeconds),
      context: {
        src: "queue",
        id: `Related to ${currentTitle}`,
      },
    }));

  if (tracksToAdd.length > 0) {
    addToQueue(tracksToAdd);
  }
}

export async function getRecommendations(id: string) {
  if (store.player.stream.id !== id) return;
  const currentTitle = store.player.stream.title;
  const title = encodeURIComponent(currentTitle);
  const artist = encodeURIComponent(
    store.player.stream.author?.slice(0, -8) ?? "",
  );
  try {
    const res = await fetch(
      `${store.api}/similar?title=${title}&artist=${artist}&limit=10`,
    );
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    const suggestions = await res.json();
    const { default: resolveSimilarStreams } =
      await import("@modules/resolveSimilarStreams");
    const items = await resolveSimilarStreams(suggestions);
    if (store.player.stream.id !== id) return;
    addToQueue(
      items.map((item) => ({
        ...item,
        context: { src: "queue", id: `Similar to ${currentTitle}` },
      })),
    );
  } catch (e) {
    setStore((s) => {
      s.snackbar = `Could not get recommendations for the track: ${(e as Error).message}`;
    });
  }
}
