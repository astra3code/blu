import { Accessor, Show, createSignal } from "solid-js";
import "./StreamItem.css";
import {
  hostResolver,
  generateImageUrl,
  isTopicAuthor,
  stripTopic,
} from "@utils";
import { store, setStore, t } from "@stores";
import { getCollectionItems } from "@modules/library";
import { player } from "@modules/playback";
import { getCachedThumbnailUrl } from "@modules/audioCache";

export default function (
  data: YTItem & {
    draggable?: boolean;
    inQueue?: boolean;
    context?: {
      src: Context;
      id: string;
    };
    mark?: {
      mode: Accessor<boolean>;
      set: (id: string) => void;
      get: (id: string) => boolean;
    };
    resume?: boolean;
  },
) {
  const isAlbum =
    data.context?.id.startsWith("MPREb") || store.list.type === "album";
  const isNavidrome = data.id.startsWith("nd:");
  const isFromArtist = data.context?.id?.startsWith("Artist - ");
  const isMusic = isTopicAuthor(data.author) || isNavidrome;
  const music =
    data.type === "song" ||
    data.context?.id === "favorites" ||
    isFromArtist ||
    isNavidrome ||
    (data.context?.src === "queue" && isMusic);

  const [getImage, setImage] = createSignal(
    store.config.loadImage && !isAlbum
      ? generateImageUrl(data.img || data.id, "mq", music)
      : "",
  );

  let parent!: HTMLDivElement;

  function handleThumbnailLoad(e: Event) {
    const src = getImage();
    if (src.startsWith("blob:") || src.includes("/logo/x192.png")) {
      parent.classList.remove("ravel");
      return;
    }

    const img = e.target as HTMLImageElement;

    // YouTube returns a 120x90 image for deleted/unavailable video thumbnails on i.ytimg.com
    if (
      src.includes("i.ytimg.com") &&
      img.naturalWidth === 120 &&
      img.naturalHeight === 90
    ) {
      if (src.includes("vi_webp")) {
        setImage(src.replace(".webp", ".jpg").replace("vi_webp", "vi"));
        return;
      }
      // Artwork availability is not a reliable signal that audio was deleted.
      setImage("/logo/x192.png");
      parent.classList.remove("ravel");
      return;
    }

    parent.classList.remove("ravel");
  }

  function handleThumbnailError() {
    if (getImage() === "/logo/x192.png") {
      parent.classList.remove("ravel");
      return;
    }
    if (isNavidrome) {
      setImage("/logo/x192.png");
      parent.classList.remove("ravel");
      return;
    }
    getCachedThumbnailUrl(data.id, music).then((cached) => {
      if (cached) {
        setImage(cached);
        parent.classList.remove("ravel");
        return;
      }
      const src = getImage();
      // 1. If custom data.img failed, try the video's YouTube thumbnail via proxy
      if (data.img && src.includes(data.img) && data.id) {
        setImage(generateImageUrl(data.id, "mq", music));
        return;
      }
      // 2. If webp via proxy failed, try jpg via proxy
      if (src.includes("vi_webp")) {
        setImage(src.replace(".webp", ".jpg").replace("vi_webp", "vi"));
        return;
      }
      // 3. If proxy failed or jpg via proxy failed, try direct i.ytimg.com
      if (src.includes("wsrv.nl") && data.id) {
        setImage(`https://i.ytimg.com/vi/${data.id}/mqdefault.jpg`);
        return;
      }
      // 4. Final fallback to logo
      setImage("/logo/x192.png");
      parent.classList.remove("ravel");
    });
  }

  if (store.config.loadImage && !isAlbum && !isNavidrome) {
    getCachedThumbnailUrl(data.id, music).then((cached) => {
      if (cached) setImage(cached);
    });
  }

  return (
    <div
      class={[
        "streamItem card card--interactive",
        {
          ravel: store.config.loadImage && !isAlbum,
          marked: data.mark?.get(data.id),
        },
      ]}
      ref={parent}
    >
      <a
        aria-keyshortcuts={
          data.draggable ? "Alt+ArrowUp Alt+ArrowDown" : undefined
        }
        aria-description={data.draggable ? t("drag_item") : undefined}
        class="stream-link"
        href={hostResolver("/watch?v=" + data.id)}
        onClick={(e) => {
          e.preventDefault();

          if (data.mark?.mode()) {
            data.mark.set(data.id);
            return;
          }

          if (store.player.stream.id) {
            setStore((s) => {
              s.queue.history.unshift({ ...s.player.stream });
            });
          }

          const watch =
            !!store.config.watchMode &&
            !store.offline &&
            data.context?.id !== "cached";
          setStore((s) => {
            s.player.isWatching = watch;
            s.player.stream = {
              id: data.id,
              title: data.title,
              author: data.author || "",
              duration: data.duration,
              authorId: data.authorId || "",
              ...(data.img ? { img: data.img } : {}),
              ...(data.albumId ? { albumId: data.albumId } : {}),
              ...(data.albumTitle ? { albumTitle: data.albumTitle } : {}),
              ...(data.audioMeta ? { audioMeta: data.audioMeta } : {}),
            };
            s.player.context = {
              id: data.context?.id || "",
              src: data.context?.src || "",
            };
          });

          const isPortrait = matchMedia("(orientation:portrait)").matches;

          if (isPortrait) {
            setStore((s) => {
              s.nav.player.state = watch;
            });

            if (watch) store.nav.player.ref?.scrollIntoView();
          }

          if (
            store.config.contextualFill &&
            (data.context?.src === "collection" ||
              data.context?.src === "playlists") &&
            data.context?.id !== "history"
          ) {
            const collectionItems =
              data.context.src === "collection"
                ? getCollectionItems(data.context.id)
                : store.list.list;
            const currentIndex = collectionItems.findIndex(
              (item) => item.id === data.id,
            );
            if (currentIndex !== -1) {
              const zigzagQueue: TrackItem[] = [];
              let left = currentIndex - 1;
              let right = currentIndex + 1;
              const len = collectionItems.length;

              const historyIds = new Set(store.queue.history.map((i) => i.id));

              while (left >= 0 || right < len) {
                if (right < len) {
                  const item = collectionItems[right++];
                  if (!historyIds.has(item.id)) zigzagQueue.push(item);
                }
                if (left >= 0) {
                  const item = collectionItems[left--];
                  if (!historyIds.has(item.id)) zigzagQueue.push(item);
                }
              }
              setStore((s) => {
                s.queue.list = zigzagQueue;
              });
            }
          }

          player(data.id);

          setStore((s) => {
            const index = s.queue.list.findIndex(
              (item) =>
                item.id === data.id &&
                item.context?.id === data.context?.id &&
                item.context?.src === data.context?.src,
            );
            if (index !== -1) s.queue.list.splice(index, 1);
          });
        }}
      >
        <span>
          <Show
            when={!isAlbum && store.config.loadImage}
            fallback={data.duration}
          >
            <img
              alt=""
              crossorigin="anonymous"
              onError={handleThumbnailError}
              onLoad={handleThumbnailLoad}
              src={getImage()}
            />
            <p class="duration">{data.duration}</p>
          </Show>
        </span>
        <div class="metadata">
          <p class="title" title={data.title}>
            {data.title}
          </p>
          <div class="avu">
            <p class="author truncate">{stripTopic(data.author)}</p>
            <Show when={!isAlbum}>
              <p class="viewsXuploaded truncate">{data.subtext}</p>
            </Show>
          </div>
        </div>
      </a>
      <Show when={data.draggable}>
        <i aria-hidden="true" title={t("drag_item")} class="ri-draggable" />
      </Show>
      <Show when={data.resume}>
        <i class="ri-play-circle-fill" aria-hidden="true" />
      </Show>
      <Show
        when={
          !data.draggable && !data.inQueue && !data.resume && !data.mark?.mode()
        }
      >
        <button
          type="button"
          aria-label={t("player_more") + " · " + data.title}
          aria-haspopup="dialog"
          class="ri-more-2-fill"
          onClick={() => {
            setStore((s) => {
              s.actionsMenu = {
                id: data.id,
                title: data.title,
                author: data.author,
                duration: data.duration,
                authorId: data.authorId,
                context: data.context,
                ...(data.img ? { img: data.img } : {}),
                ...(data.albumId ? { albumId: data.albumId } : {}),
                ...(data.albumTitle ? { albumTitle: data.albumTitle } : {}),
                ...(data.audioMeta ? { audioMeta: data.audioMeta } : {}),
              };
            });
          }}
        />
      </Show>
    </div>
  );
}
