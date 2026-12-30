import { createSignal, onSettled, Show } from "solid-js";
import "./Queue.css";
import {
  store,
  setStore,
  t,
  totalQueueDuration,
  openSubView,
  shuffleQueue,
} from "@stores";
import List from "./List";
import { generateImageUrl, playerTitle, stripTopic } from "@utils";
import { PlayButton } from "@components/MediaPartials";
import { focusSearchInput } from "@components/HeaderNav";
import Dropdown from "./Dropdown";
import HeaderNav from "@components/HeaderNav";

export default function () {
  let queueSection!: HTMLDivElement;
  const [removeMode, setRemoveMode] = createSignal(false);

  const [removed, setRemoved] = createSignal<{
    items: TrackItem[];
    history?: TrackItem[];
    index: number;
  } | null>(null);
  let undoTimeout: ReturnType<typeof setTimeout> | undefined;

  function remove(index: number) {
    const item = store.queue.list[index];
    if (!item) return;
    remember({ items: [{ ...item }], index });
    setStore((s) => {
      s.queue.list.splice(index, 1);
    });
  }
  function clearQueue() {
    if (!store.queue.list.length) return;
    remember({
      items: store.queue.list.map((item) => ({ ...item })),
      index: 0,
      history: store.queue.history.map((item) => ({ ...item })),
    });
    setStore((s) => {
      s.queue.list = [];
      s.queue.history = [];
    });
    setRemoveMode(false);
  }
  function remember(change: NonNullable<ReturnType<typeof removed>>) {
    setRemoved(change);
    clearTimeout(undoTimeout);
    undoTimeout = setTimeout(() => setRemoved(null), 8000);
  }

  function undo() {
    const last = removed();
    if (!last) return;
    clearTimeout(undoTimeout);
    setStore((s) => {
      // Manual queues can contain several copies of the same audio.
      s.queue.list.splice(last.index, 0, ...last.items);
      if (last.history) s.queue.history.push(...last.history);
    });
    setRemoved(null);
    setRemoveMode(false);
  }

  onSettled(() => {
    setStore((s) => {
      s.nav.queue.ref = queueSection;
    });
    queueSection.scrollIntoView();
    return () => clearTimeout(undoTimeout);
  });

  const scrollToTop = () => {
    queueSection.scrollTo({ top: 0, behavior: "smooth" });
  };

  return (
    <section class="queueSection" ref={queueSection}>
      <header class="sticky-bar">
        <HeaderNav
          title={
            <p onClick={scrollToTop} style={{ cursor: "pointer" }}>
              {t("nav_queue")}
            </p>
          }
        />
        <div class="right-group">
          <Show when={store.queue.list.length > 0 && !removeMode()}>
            <button
              type="button"
              class="ri-shuffle-line"
              aria-label={t("queue_shuffle")}
              onClick={shuffleQueue}
            />
          </Show>
          <Show when={store.queue.list.length || removeMode()}>
            <button
              type="button"
              class="queue-edit"
              onClick={() => setRemoveMode((v) => !v)}
            >
              {t(removeMode() ? "queue_done" : "queue_remove_mode")}
            </button>
          </Show>
        </div>

        <Dropdown clear={clearQueue} />
        <Show when={removed()}>
          {(last) => (
            <div class="undo-removal" role="status">
              <span class="truncate">
                {last().history
                  ? t("queue_cleared", String(last().items.length))
                  : t("queue_removed", last().items[0].title)}
              </span>
              <button type="button" onClick={undo}>
                {t("queue_undo")}
              </button>
            </div>
          )}
        </Show>
      </header>

      <Show when={store.player.stream.id}>
        <div class="queue-playing">
          <Show
            when={
              store.config.loadImage &&
              !store.player.stream.id.startsWith("nd:")
            }
          >
            <img
              alt=""
              src={generateImageUrl(
                store.player.stream.img || store.player.stream.id,
                "mq",
                true,
              )}
              onError={(e) => {
                e.currentTarget.hidden = true;
              }}
            />
          </Show>
          <div>
            <small>{t("player_now_playing")}</small>
            <strong class="truncate">
              {playerTitle(
                store.player.stream.title,
                store.player.stream.author,
              ) || store.player.status}
            </strong>
            <span class="truncate">
              {stripTopic(store.player.stream.author)}
            </span>
          </div>
          <PlayButton compact />
        </div>
      </Show>
      <Show when={store.queue.list.length > 0}>
        <div class="queue-subhead">
          <h2>
            {t("player_up_next")} · {store.queue.list.length}
          </h2>
          <span>{totalQueueDuration(store.queue.list)}</span>
        </div>
      </Show>
      <Show
        when={!store.queue.isLoading}
        fallback={<i class="ri-loader-3-line loading-spinner" />}
      >
        <Show
          when={store.queue.list.length > 0}
          fallback={
            <div class="queue-empty card">
              <i class="ri-order-play-fill" />
              <p class="queue-empty-title">{t("queue_empty")}</p>
              <p class="queue-empty-hint">{t("queue_empty_hint")}</p>
              <div class="queue-empty-actions">
                <button
                  type="button"
                  class="choice-chip"
                  onClick={() => {
                    openSubView("search");
                    focusSearchInput();
                  }}
                >
                  <i class="ri-search-2-line" />
                  {t("nav_search")}
                </button>
                <button
                  type="button"
                  class="choice-chip"
                  onClick={() => openSubView("library")}
                >
                  <i class="ri-archive-stack-line" />
                  {t("nav_library")}
                </button>
              </div>
            </div>
          }
        >
          <List removeMode={removeMode()} onRemove={remove} />
        </Show>
      </Show>
    </section>
  );
}
