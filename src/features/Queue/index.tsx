import { createSignal, onSettled, Show } from "solid-js";
import "./Queue.css";
import { store, setStore, t, totalQueueDuration, openSubView } from "@stores";
import { shuffle } from "@utils";
import List from "./List";
import Dropdown from "./Dropdown";
import HeaderNav from "@components/HeaderNav";

export default function () {
  let queueSection!: HTMLDivElement;
  const [removeMode, setRemoveMode] = createSignal(false);

  const [removed, setRemoved] = createSignal<{
    item: TrackItem;
    index: number;
  } | null>(null);
  let undoTimeout: ReturnType<typeof setTimeout> | undefined;

  function remove(index: number) {
    const item = store.queue.list[index];
    if (!item) return;
    setRemoved({ item: { ...item }, index });
    setStore((s) => {
      s.queue.list.splice(index, 1);
    });
    clearTimeout(undoTimeout);
    undoTimeout = setTimeout(() => setRemoved(null), 8000);
  }

  function undo() {
    const last = removed();
    if (!last) return;
    clearTimeout(undoTimeout);
    setStore((s) => {
      // Manual queues can contain several copies of the same audio.
      s.queue.list.splice(last.index, 0, last.item);
    });
    setRemoved(null);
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
              {store.queue.list.length === 0
                ? t("nav_queue")
                : totalQueueDuration(store.queue.list)}
            </p>
          }
          extra={
            <Show when={store.queue.list.length > 0}>
              <span
                class="header-nav-badge queue-duration-badge"
                onClick={scrollToTop}
                style={{ cursor: "pointer" }}
              >
                {totalQueueDuration(store.queue.list)}
              </span>
            </Show>
          }
        />
        <div class="right-group">
          <Show when={store.queue.list.length > 0 && !removeMode()}>
            <button
              type="button"
              class="ri-shuffle-line"
              aria-label={t("queue_shuffle")}
              onClick={() => {
                setStore((s) => {
                  s.queue.list = shuffle(s.queue.list);
                });
              }}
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

        <Dropdown />
        <Show when={removed()}>
          {(last) => (
            <div class="undo-removal" role="status">
              <span class="truncate">
                {t("queue_removed", last().item.title)}
              </span>
              <button type="button" onClick={undo}>
                {t("queue_undo")}
              </button>
            </div>
          )}
        </Show>
      </header>

      <Show
        when={!store.queue.isLoading}
        fallback={<i class="ri-loader-3-line loading-spinner"></i>}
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
                  onClick={() => openSubView("search")}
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
