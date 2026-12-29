import { store, setStore } from "@stores";

export default function () {
  let imgRef!: HTMLImageElement;

  function tryFallback() {
    const src = imgRef.src;
    if (src.endsWith("/logo/x192.png")) return;
    const next = src.includes("maxresdefault")
      ? src
          .replace("maxresdefault", "mqdefault")
          .replace(".webp", ".jpg")
          .replace("vi_webp", "vi")
      : "/logo/x192.png";
    setStore((s) => {
      s.player.mediaArtwork = next;
    });
  }

  return (
    <img
      ref={imgRef}
      class={{ "is-music": Boolean(store.player.isMusic) }}
      src={store.player.mediaArtwork}
      crossorigin="anonymous"
      alt={
        store.player.stream.title
          ? "Media Artwork for " + store.player.stream.title
          : "ytify"
      }
      onLoad={() => {
        if (
          imgRef.src.includes("i.ytimg.com") &&
          imgRef.naturalWidth === 120 &&
          imgRef.naturalHeight === 90
        )
          tryFallback();
      }}
      onError={tryFallback}
    />
  );
}
