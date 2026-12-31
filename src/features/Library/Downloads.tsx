import { For, Show, createEffect, createMemo, createSignal } from "solid-js";
import { store, setStore, t } from "@stores";
import {
  getCachedTrackIdsSync,
  getCachedThumbnailUrl,
} from "@modules/audioCache";
import { getTrack } from "@modules/trackStore";
import {
  readDownloads,
  formatBytes,
  type DownloadRecord,
} from "@modules/downloadHistory";
import {
  audioSizes,
  saveDownload,
  offlineJobs,
  cancelTransfer,
  dismissTransfer,
  progressText,
  showDownloads,
} from "@modules/offline";
import {
  CACHED_COLLECTION,
  removeFromCollection,
  setCachingMode,
} from "@modules/library";
import { isTopicAuthor, stripTopic, playerTitle, normalizeText } from "@utils";
import { player } from "@modules/playback";
import DownloadIcon from "@components/DownloadIcon";
import "./Downloads.css";

function Cover(props: { track: TrackItem; ready: boolean }) {
  const [src, setSrc] = createSignal<string | null>(null);
  createEffect(
    () => [props.track.id, props.ready && store.config.loadImage] as const,
    ([id, images]) => {
      if (!images) return;
      let current = true;
      void getCachedThumbnailUrl(id, isTopicAuthor(props.track.author)).then(
        (url) => {
          if (current) setSrc(url);
        },
      );
      return () => {
        current = false;
      };
    },
  );
  return (
    <span class="download-cover" aria-hidden="true">
      <Show
        when={src() && store.config.loadImage}
        fallback={<i class="ri-music-2-line" />}
      >
        <img alt="" src={src()!} onError={() => setSrc(null)} />
      </Show>
    </span>
  );
}

export function DownloadsShortcut() {
  const count = () => {
    void store.libraryUpdated;
    return getCachedTrackIdsSync().length;
  };
  const job = () =>
    Object.values(offlineJobs()).find((item) => item.status === "saving");
  return (
    <button type="button" class="offline-summary" onClick={showDownloads}>
      <span class="download-glyph">
        <DownloadIcon />
      </span>
      <span>
        <strong>{t("downloads")}</strong>
        <small>
          {job() ? progressText(job()!) : t("download_count", String(count()))}
        </small>
      </span>
      <i class="ri-arrow-right-s-line" aria-hidden="true" />
    </button>
  );
}

export default function Downloads() {
  const [history, setHistory] = createSignal(false);
  const [query, setQuery] = createSignal("");
  const [sizes, setSizes] = createSignal(new Map<string, number>());
  const enabled = () => store.config.cachingMode !== "off";
  const ids = createMemo(() => {
    void store.libraryUpdated;
    return enabled() ? getCachedTrackIdsSync() : [];
  });
  const records = createMemo(() => {
    void store.libraryUpdated;
    return readDownloads();
  });
  const available = createMemo(() => new Set(ids()));
  const pending = () =>
    Object.values(offlineJobs()).filter((job) => job.status === "saving");
  const manual = createMemo(
    () => new Map(records().map((row) => [row.id, row])),
  );
  const rows = createMemo(() => {
    const saved = records().filter((row) => available().has(row.id));
    const cached = ids().flatMap((id) => {
      if (manual().has(id)) return [];
      const track = getTrack(id);
      if (!track) return [];
      return [
        {
          ...track,
          status: "saved" as const,
          at: 0,
          bytes: 0,
          exportFile: false,
        },
      ];
    });
    return [...saved, ...cached];
  });
  const visible = createMemo(() => {
    const search = normalizeText(query().trim());
    const list = history() ? records() : rows();
    return list.filter(
      (item) =>
        offlineJobs()[item.id]?.status !== "saving" &&
        (!search ||
          normalizeText(item.title + " " + item.author).includes(search)),
    );
  });
  const failures = createMemo(() =>
    records().filter(
      (row) =>
        !available().has(row.id) &&
        ["saving", "failed"].includes(row.status) &&
        offlineJobs()[row.id]?.status !== "saving",
    ),
  );
  // Recent saves already have an exact length. Only measure older, imported
  // or automatically saved tracks that lack download metadata.
  const unsized = createMemo(() =>
    ids().filter((id) => !manual().get(id)?.bytes),
  );
  createEffect(unsized, (list) => {
    let active = true;
    void audioSizes(list)
      .then((result) => {
        if (active) setSizes(result);
      })
      .catch(() => {
        if (active) setSizes(new Map());
      });
    return () => {
      active = false;
    };
  });
  const bytes = () =>
    ids()
      .map((id) => manual().get(id)?.bytes || sizes().get(id) || 0)
      .reduce((sum, n) => sum + n, 0);
  const playing = (item: TrackItem) =>
    store.player.stream.id === item.id &&
    store.player.playbackState === "playing";
  function play(item: TrackItem, all = false) {
    if (
      !all &&
      store.player.stream.id === item.id &&
      store.player.audio.src.startsWith("blob:")
    ) {
      if (playing(item)) store.player.audio.pause();
      else void store.player.audio.play().catch(() => {});
      return;
    }
    const context = { src: "collection" as const, id: CACHED_COLLECTION };
    const tracks = visible().filter((row) => available().has(row.id));
    const start = tracks.findIndex((row) => row.id === item.id);
    setStore((s) => {
      if (s.player.stream.id && s.player.stream.id !== item.id)
        s.queue.history.unshift({ ...s.player.stream });
      s.player.isWatching = false;
      s.player.stream = { ...item, context };
      s.player.context = context;
      if (all || s.config.contextualFill)
        s.queue.list = tracks
          .slice(start + 1)
          .map((track) => ({ ...track, context }));
    });
    void player(item.id, true, true);
  }
  function subtitle(row: DownloadRecord) {
    if (available().has(row.id)) {
      const size = sizes().get(row.id) || row.bytes;
      return [
        !row.at ? t("download_auto") : "",
        row.duration,
        size ? formatBytes(size, store.locale) : "",
      ]
        .filter(Boolean)
        .join(" · ");
    }
    if (offlineJobs()[row.id]?.quota) return t("download_space");
    if (row.status === "file") return t("download_exported");
    if (row.status === "cancelled") return t("download_cancelled");
    if (row.status === "saving") return t("download_interrupted");
    return t(row.status === "failed" ? "download_failed" : "download_removed");
  }
  function retry(item: DownloadRecord) {
    void saveDownload(
      item,
      item.exportFile &&
        (!enabled() || ["saving", "cancelled", "failed"].includes(item.status)),
    );
  }
  function remove(item: DownloadRecord) {
    if (confirm(t("download_remove_prompt", item.title)))
      removeFromCollection(CACHED_COLLECTION, [item.id]);
  }
  const date = (at: number) =>
    new Intl.DateTimeFormat(store.locale, {
      month: "short",
      day: "numeric",
      year: "numeric",
      hour: "numeric",
      minute: "2-digit",
    }).format(at);
  return (
    <div class="downloads">
      <div class="download-hero">
        <div class="download-glyph">
          <DownloadIcon />
        </div>
        <div>
          <h2>{t("downloads")}</h2>
          <p>
            {t("download_count", String(ids().length))} ·{" "}
            <span>{formatBytes(bytes(), store.locale)}</span>
          </p>
        </div>
        <Show when={!history() && visible().length}>
          <button
            class="download-play-all tooltip-right"
            type="button"
            aria-label={t("nd_play_all")}
            onClick={() => play(visible()[0], true)}
          >
            <i class="ri-play-large-line" aria-hidden="true" />
            <span>{t("nd_play_all")}</span>
          </button>
        </Show>
      </div>
      <Show when={store.offline}>
        <p class="local-note" role="status">
          <i class="ri-check-line" aria-hidden="true" />
          {t("download_disconnected")}
        </p>
      </Show>
      <Show when={!enabled()}>
        <div class="download-hint">
          <p>{t("download_disabled")}</p>
          <button type="button" onClick={() => setCachingMode("on-demand")}>
            {t("download_enable")}
          </button>
        </div>
      </Show>
      <Show when={pending().length}>
        <div class="download-activity" aria-label={t("offline_saving")}>
          <For each={pending()}>
            {(job) => (
              <div class="downloading">
                <span>
                  <strong class="truncate">{job.track.title}</strong>
                  <small>{progressText(job)}</small>
                  <progress
                    max="100"
                    value={job.percent}
                    aria-label={job.track.title}
                  />
                </span>
                <button
                  type="button"
                  class="ri-close-line tooltip-right"
                  aria-label={t("login_cancel") + " · " + job.track.title}
                  onClick={() => cancelTransfer(job.track.id)}
                />
              </div>
            )}
          </For>
        </div>
      </Show>
      <Show when={!history() && failures().length}>
        <div class="download-hint">
          <span>{t("download_need_retry", String(failures().length))}</span>
          <button
            type="button"
            onClick={() => {
              setQuery("");
              setHistory(true);
            }}
          >
            {t("download_review")}
          </button>
        </div>
      </Show>
      <div class="download-tools">
        <div class="download-switch" role="group" aria-label={t("downloads")}>
          <button
            type="button"
            aria-pressed={history() ? "false" : "true"}
            onClick={() => setHistory(false)}
          >
            {t("download_device")}
          </button>
          <button
            type="button"
            aria-pressed={history() ? "true" : "false"}
            onClick={() => setHistory(true)}
          >
            {t("download_history")}
          </button>
        </div>
        <Show when={visible().length || query()}>
          <label class="download-search">
            <i class="ri-search-2-line" aria-hidden="true" />
            <input
              type="search"
              aria-label={t("download_search")}
              placeholder={t("download_search")}
              value={query()}
              onInput={(e) => setQuery(e.currentTarget.value)}
            />
          </label>
        </Show>
      </div>
      <Show when={history() && records().length}>
        <p class="history-note">{t("download_history_note")}</p>
      </Show>
      <div class="download-list">
        <For
          each={visible()}
          fallback={
            <Show when={!pending().length}>
              <div class="no-downloads">
                <DownloadIcon />
                <h3>
                  {t(
                    query()
                      ? "download_no_match"
                      : history()
                        ? "download_history_empty"
                        : "download_empty",
                  )}
                </h3>
                <p>{t(query() ? "download_adjust" : "download_help")}</p>
              </div>
            </Show>
          }
        >
          {(row) => {
            const ready = () => available().has(row.id);
            return (
              <div class={["download-row", { current: playing(row) }]}>
                <button
                  type="button"
                  class="download-item"
                  disabled={!ready()}
                  onClick={() => play(row)}
                  aria-label={
                    (ready()
                      ? t(
                          playing(row) ? "player_pause" : "player_play_button",
                        ) + " · "
                      : "") + row.title
                  }
                >
                  <span class="artwork">
                    <Cover track={row} ready={ready()} />
                    <Show when={ready()}>
                      <i
                        aria-hidden="true"
                        class={
                          playing(row)
                            ? "ri-pause-circle-fill"
                            : "ri-play-circle-fill"
                        }
                      />
                    </Show>
                  </span>
                  <span class="download-description">
                    <strong class="truncate">
                      {playerTitle(row.title, row.author) || row.title}
                    </strong>
                    <span class="truncate">{stripTopic(row.author)}</span>
                    <small>{subtitle(row)}</small>
                  </span>
                </button>
                <Show when={row.at && (history() || !ready())}>
                  <time datetime={new Date(row.at).toISOString()}>
                    {date(row.at)}
                  </time>
                </Show>
                <div class="download-actions">
                  <Show
                    when={ready()}
                    fallback={
                      <>
                        <Show when={enabled() || row.exportFile}>
                          <button
                            type="button"
                            class="download-retry tooltip-right"
                            disabled={store.offline}
                            aria-label={t("search_retry") + " · " + row.title}
                            onClick={() => retry(row)}
                          >
                            <i aria-hidden="true" class="ri-refresh-line" />
                            <span>{t("search_retry")}</span>
                          </button>
                        </Show>
                        <button
                          type="button"
                          class="ri-close-line tooltip-right"
                          aria-label={t("download_forget") + " · " + row.title}
                          onClick={() => dismissTransfer(row.id)}
                        />
                      </>
                    }
                  >
                    <button
                      type="button"
                      class="ri-more-2-fill tooltip-right"
                      aria-label={t("player_more") + " · " + row.title}
                      onClick={() =>
                        setStore((s) => {
                          s.actionsMenu = {
                            ...row,
                            context: {
                              src: "collection",
                              id: CACHED_COLLECTION,
                            },
                          };
                        })
                      }
                    />
                    <button
                      type="button"
                      class="ri-delete-bin-2-line tooltip-right"
                      aria-label={t("download_remove") + " · " + row.title}
                      onClick={() => remove(row)}
                    />
                  </Show>
                </div>
              </div>
            );
          }}
        </For>
      </div>
    </div>
  );
}
