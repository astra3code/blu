import { store, setStore } from "@stores";

export default function () {
  let imgRef!: HTMLImageElement;

  function tryFallback() {
    const src = imgRef.src;
    if (src.endsWith("/logo/x192.png")) return;
    const id = store.player.stream.id;
    let next = "/logo/x192.png";
    if (
      store.config.loadImage &&
      /^[a-zA-Z0-9_-]{11}$/.test(id) &&
      src.includes("i.ytimg.com")
    ) {
      if (src.includes("maxresdefault")) {
        next = src.replace("maxresdefault", "hqdefault");
      } else if (src.includes("wsrv.nl")) {
        next = "https://i.ytimg.com/vi/" + id + "/hqdefault.jpg";
      }
    }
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
          : "Blu"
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
