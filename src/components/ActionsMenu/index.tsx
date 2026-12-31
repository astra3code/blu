import {
  addToCollection,
  CACHED_COLLECTION,
  getCollection,
  removeFromCollection,
} from "@modules/library";
import "./ActionsMenu.css";
import {
  transferFor,
  progressText,
  saveDownload,
  showDownloads,
  cancelTransfer,
} from "@modules/offline";
import DownloadIcon from "@components/DownloadIcon";
import { onSettled, Show, createSignal } from "solid-js";
import { render } from "@solidjs/web";
import { LikeButton } from "@components/MediaPartials";
import CollectionSelector from "./CollectionSelector";
import StreamItem from "@components/StreamItem";
import { isTopicAuthor, stripTopic } from "@utils";
import { setStore, store, t, getList, addToQueue, openSubView } from "@stores";

export default function () {
  const isNavidrome = () => Boolean(store.actionsMenu?.id.startsWith("nd:"));
  const isMusic = isTopicAuthor(store.actionsMenu?.author) || isNavidrome();
  let dialog!: HTMLDialogElement;

  function closeDialog() {
    dialog.close();
    setStore((s) => {
      s.actionsMenu = undefined;
    });
  }
  onSettled(() => {
    dialog.showModal();
  });

  const [isListenLater, setIsListenLater] = createSignal(() => {
    const id = store.actionsMenu?.id;
    return id ? getCollection("listenLater").includes(id) : false;
  });
  const isCached = () => {
    void store.libraryUpdated;
    return getCollection(CACHED_COLLECTION).includes(
      store.actionsMenu?.id || "",
    );
  };
  const transfer = () => transferFor(store.actionsMenu?.id || "");
  const saving = () => transfer()?.status === "saving";
  const offlineText = () =>
    saving()
      ? t("offline_saving")
      : transfer()?.status === "failed"
        ? t("search_retry")
        : isCached()
          ? t("offline_saved")
          : t("home_offline");
  const [isViewingAuthor, setIsViewingAuthor] = createSignal(false);
  const [isViewingAlbum, setIsViewingAlbum] = createSignal(false);
  const canDownload = () => {
    const id = store.actionsMenu?.id;
    return Boolean(id && !isNavidrome());
  };

  return (
    <dialog
      id="actionsMenu"
      aria-label={store.actionsMenu?.title || t("player_more")}
      ref={dialog}
      onCancel={closeDialog}
      class={{ "is-music": Boolean(isMusic) }}
      onClick={() => !isViewingAuthor() && !isViewingAlbum() && closeDialog()}
    >
      <button
        type="button"
        class="sheet-close ri-close-line tooltip-right"
        aria-label={t("close")}
        onClick={(e) => {
          e.stopPropagation();
          closeDialog();
        }}
      />
      <div inert class="menu-summary">
        <StreamItem
          id={store.actionsMenu?.id || ""}
          title={store.actionsMenu?.title || ""}
          authorId={store.actionsMenu?.authorId || ""}
          author={store.actionsMenu?.author || ""}
          duration={store.actionsMenu?.duration || ""}
          img={store.actionsMenu?.img}
          albumId={store.actionsMenu?.albumId}
          albumTitle={store.actionsMenu?.albumTitle}
          audioMeta={store.actionsMenu?.audioMeta}
          type={isMusic ? "song" : "video"}
          context={store.actionsMenu?.context}
        />
      </div>

      <div class="track-actions" onClick={(e: Event) => e.stopPropagation()}>
        <div class="clxnShelf">
          <div class="like-tile">
            <LikeButton menu />
            <span>{t(isMusic ? "menu_favorite" : "menu_like")}</span>
          </div>
          <Show when={!isNavidrome()}>
            <button
              type="button"
              aria-pressed={isListenLater() ? "true" : "false"}
              aria-label={t("library_listen_later")}
              onClick={() => {
                const item = store.actionsMenu;
                if (!item) return;
                if (isListenLater())
                  removeFromCollection("listenLater", [item.id]);
                else addToCollection("listenLater", [item]);
                setIsListenLater(!isListenLater());
              }}
            >
              <i
                aria-hidden="true"
                class={
                  isListenLater()
                    ? "ri-calendar-schedule-fill"
                    : "ri-calendar-schedule-line"
                }
              />
              {t("menu_later")}
            </button>
            <Show when={store.config.cachingMode !== "off"}>
              <button
                type="button"
                class="offline-button"
                aria-label={offlineText()}
                aria-busy={saving() ? "true" : "false"}
                disabled={saving()}
                aria-pressed={isCached() ? "true" : "false"}
                onClick={() => {
                  const item = store.actionsMenu;
                  if (!item || saving()) return;
                  if (isCached()) {
                    if (confirm(t("download_remove_prompt", item.title)))
                      removeFromCollection(CACHED_COLLECTION, [item.id]);
                  } else
                    void saveDownload(item, transfer()?.exportFile || false);
                }}
              >
                <i
                  aria-hidden="true"
                  class={
                    saving()
                      ? "ri-loader-3-line loading-spinner"
                      : isCached()
                        ? "ri-check-line"
                        : transfer()?.status === "failed"
                          ? "ri-refresh-line"
                          : "ri-thunderstorms-line"
                  }
                />
                {saving() && transfer()?.percent != null
                  ? String(transfer()?.percent) + "%"
                  : offlineText()}
              </button>
            </Show>
            <label class="collect-tile">
              <i aria-hidden="true" class="ri-play-list-add-fill" />
              {t("menu_collect")}
              <CollectionSelector
                close={closeDialog}
                data={[store.actionsMenu as TrackItem]}
              />
            </label>
          </Show>
        </div>
        <div class="offline-feedback" role="status">
          <Show when={saving()}>
            <span>{transfer() ? progressText(transfer()!) : ""}</span>
            <progress
              value={transfer()?.percent}
              max="100"
              aria-label={t("offline_saving")}
            />
          </Show>
          <Show when={transfer()?.status === "failed"}>
            {t(transfer()?.quota ? "download_space" : "offline_failure")}
          </Show>
          <Show when={canDownload() && (isCached() || transfer())}>
            <div class="offline-links">
              <button
                type="button"
                onClick={() => {
                  closeDialog();
                  showDownloads();
                }}
              >
                {t("download_view")}
              </button>
              <Show when={saving()}>
                <button
                  type="button"
                  onClick={() => cancelTransfer(store.actionsMenu!.id)}
                >
                  {t("login_cancel")}
                </button>
              </Show>
            </div>
          </Show>
        </div>
        <button
          type="button"
          onClick={() => {
            const { actionsMenu } = store;
            if (actionsMenu)
              addToQueue(
                [
                  {
                    ...actionsMenu,
                    context: { src: "", id: Date.now().toString() },
                  },
                ],
                { prepend: true },
              );

            closeDialog();
          }}
        >
          <i class="ri-skip-forward-fill" aria-hidden="true" />
          {t("player_play_next")}
        </button>

        <button
          type="button"
          onClick={() => {
            const { actionsMenu } = store;
            if (actionsMenu)
              addToQueue([
                {
                  ...actionsMenu,
                  context: { src: "", id: Date.now().toString() },
                },
              ]);
            closeDialog();
          }}
        >
          <i class="ri-list-check-2" aria-hidden="true" />
          {t("actions_menu_enqueue")}
        </button>

        <button
          type="button"
          onClick={async () => {
            const id = store.actionsMenu?.id;
            const currentTitle = store.actionsMenu?.title;
            if (!id) return;

            setStore((s) => {
              s.queue.isLoading = true;
            });
            const topicOnly = isTopicAuthor(store.actionsMenu?.author);
            const fetchRadio = id.startsWith("nd:")
              ? import("@modules/navidrome/playback").then((mod) =>
                  mod.getNavidromeRadio(id),
                )
              : import("@modules/getRadio").then((mod) =>
                  mod.default(id, topicOnly),
                );
            fetchRadio
              .then((data) => {
                setStore((s) => {
                  s.queue.list = [];
                });
                addToQueue(
                  data.map((item) => ({
                    ...item,
                    context: { src: "queue", id: `Radio: ${currentTitle}` },
                  })),
                );
                openSubView("queue");
              })
              .catch((e) => {
                setStore((s) => {
                  s.snackbar = e instanceof Error ? e.message : "Unknown error";
                });
              })
              .finally(() => {
                setStore((s) => {
                  s.queue.isLoading = false;
                });
                closeDialog();
              });
          }}
        >
          <i
            class={
              store.queue.isLoading
                ? "ri-loader-3-line loading-spinner"
                : "ri-radio-line"
            }
            aria-hidden="true"
          />
          {t("actions_menu_start_radio")}
        </button>

        <button
          type="button"
          hidden={!store.actionsMenu?.authorId}
          onClick={async () => {
            if (isViewingAuthor()) return;
            const { author, authorId } = store.actionsMenu as TrackItem;

            if (author)
              setStore((s) => {
                s.list.name = isTopicAuthor(author)
                  ? "Artist - " + stripTopic(author)
                  : "";
              });

            if (authorId) {
              setIsViewingAuthor(true);
              try {
                await getList(authorId, isMusic ? "artist" : "channel");
              } finally {
                setIsViewingAuthor(false);
                closeDialog();
              }
            }
          }}
        >
          <i
            class={
              isViewingAuthor()
                ? "ri-loader-3-line loading-spinner"
                : "ri-user-3-line"
            }
            aria-hidden="true"
          />
          {t(
            isMusic ? "actions_menu_view_artist" : "actions_menu_view_channel",
          )}
        </button>

        <Show when={store.actionsMenu?.albumId}>
          <button
            type="button"
            onClick={async () => {
              if (isViewingAlbum()) return;
              const albumId = store.actionsMenu?.albumId;
              if (albumId) {
                setIsViewingAlbum(true);
                try {
                  await getList(albumId, "album");
                } finally {
                  setIsViewingAlbum(false);
                  closeDialog();
                }
              }
            }}
          >
            <i
              class={
                isViewingAlbum()
                  ? "ri-loader-3-line loading-spinner"
                  : "ri-album-fill"
              }
              aria-hidden="true"
            />
            {t("actions_menu_view_album")}
          </button>
        </Show>

        <Show when={canDownload()}>
          <button
            type="button"
            class="download-file"
            disabled={saving()}
            onClick={() => {
              const item = store.actionsMenu;
              if (!item) return;
              void saveDownload(item, true);
              closeDialog();
            }}
          >
            <DownloadIcon />
            <span>
              {t("actions_menu_download_audio")}
              <small>
                {t(
                  store.config.cachingMode === "off"
                    ? "download_file_only"
                    : "download_both",
                )}
              </small>
            </span>
          </button>
        </Show>

        <Show when={!isNavidrome()}>
          <button
            type="button"
            onClick={() => {
              const id = store.actionsMenu?.id;
              if (id) {
                const shareUrl = `${location.origin}/?s=${id}`;
                if (navigator.share) {
                  navigator
                    .share({
                      title: store.actionsMenu?.title || "Shared Link",
                      url: shareUrl,
                    })
                    .catch(console.error);
                } else {
                  navigator.clipboard.writeText(shareUrl);
                  setStore((s) => {
                    s.snackbar = t("menu_copied");
                  });
                }
              }
              closeDialog();
            }}
          >
            <i class="ri-share-forward-line" aria-hidden="true" />
            {t("actions_menu_share")}
          </button>

          <button
            type="button"
            onClick={() => {
              open("https://www.youtube.com/watch?v=" + store.actionsMenu?.id);
            }}
          >
            <i class="ri-youtube-fill" aria-hidden="true" />
            {t("actions_menu_yt_link")}
          </button>
        </Show>
        <button
          type="button"
          onClick={() => {
            const output = store.actionsMenu || store.player.data;
            const P = () => {
              let z!: HTMLDialogElement;
              onSettled(() => {
                z.showModal();
              });
              return (
                <dialog
                  onClick={() => {
                    z.close();
                    z.remove();
                  }}
                  ref={z}
                  class="displayer"
                >
                  <p>{JSON.stringify(output, null, 4)}</p>
                </dialog>
              );
            };
            render(() => <P />, document.body);

            closeDialog();
          }}
        >
          <i class="ri-braces-line" aria-hidden="true" />
          {t("actions_menu_debug_info")}
        </button>
      </div>
    </dialog>
  );
}
