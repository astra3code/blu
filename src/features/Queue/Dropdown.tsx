import "./Queue.css";
import {
  store,
  setStore,
  setConfig,
  t,
  addToQueue,
  groupQueueByAuthor,
} from "@stores";

export default function Dropdown(props: { clear: () => void }) {
  return (
    <details>
      <summary aria-label={t("settings_more_options")}>
        <i aria-hidden="true" class="ri-more-2-fill" />
      </summary>
      <ul class="queuetools" onClick={(e) => e.stopPropagation()}>
        <li>
          <button
            type="button"
            aria-pressed={store.config.persistentShuffle ? "true" : "false"}
            onClick={() => {
              setConfig("persistentShuffle", !store.config.persistentShuffle);
            }}
          >
            {t("queue_persistent_shuffle")}
          </button>
        </li>

        <li>
          <button
            type="button"
            aria-pressed={store.config.durationFilter ? "true" : "false"}
            onClick={() => {
              const val = store.config.durationFilter
                ? ""
                : prompt(t("queue_limit_prompt"), "10:00");
              if (val !== null) {
                setConfig("durationFilter", val);
                addToQueue(store.queue.list, { replace: true });
              }
            }}
          >
            {t("queue_duration_filter")}
          </button>
        </li>

        <li>
          <button
            type="button"
            aria-pressed={store.config.similarContent ? "true" : "false"}
            onClick={() => {
              setConfig("similarContent", !store.config.similarContent);
              setStore((s) => {
                s.snackbar = t("queue_change_notification");
              });
            }}
          >
            {t("queue_similar_content")}
          </button>
        </li>

        <li>
          <button
            type="button"
            aria-pressed={store.config.contextualFill ? "true" : "false"}
            onClick={() => {
              setConfig("contextualFill", !store.config.contextualFill);
            }}
          >
            {t("queue_contextual_fill")}
          </button>
        </li>

        <li>
          <button
            type="button"
            aria-pressed={store.config.authorGrouping ? "true" : "false"}
            onClick={() => {
              const authorGrouping = !store.config.authorGrouping;
              setConfig("authorGrouping", authorGrouping);
              if (authorGrouping) {
                setStore((s) => {
                  s.queue.list = groupQueueByAuthor(s.queue.list);
                });
              }
            }}
          >
            {t("queue_author_grouping")}
          </button>
        </li>

        <li>
          <button
            type="button"
            disabled={!store.queue.list.length}
            onClick={(e) => {
              e.currentTarget.closest("details")?.removeAttribute("open");
              props.clear();
            }}
          >
            {t("queue_clear")}
          </button>
        </li>
      </ul>
    </details>
  );
}
