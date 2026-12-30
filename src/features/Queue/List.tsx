import { lazy, Show } from "solid-js";
import { store, setStore, groupQueueByAuthor, t } from "@stores";
import { beginSwipe } from "@modules/swipe";
import StreamItem from "@components/StreamItem";

const SortableList = lazy(() => import("@modules/sortable"));

export default function (props: {
  removeMode: boolean;
  onRemove: (index: number) => void;
}) {
  return (
    <div id="queuelist">
      <SortableList
        items={store.queue.list}
        setItems={(items: TrackItem[]) => {
          let newList = items;
          if (store.config.authorGrouping)
            newList = groupQueueByAuthor(newList);
          setStore((s) => {
            s.queue.list = newList;
          });
        }}
        idField="id"
        animation={150}
        handle=".ri-draggable"
      >
        {(item: TrackItem, index) => (
          <div
            class="queue-row"
            onPointerDown={(e) => {
              if (!props.removeMode)
                beginSwipe(e, (left) => {
                  if (left) props.onRemove(index());
                });
            }}
          >
            <div inert={props.removeMode}>
              <StreamItem
                id={item.id}
                title={item.title}
                author={item.author}
                duration={item.duration}
                authorId={item.authorId}
                img={item.img}
                albumId={item.albumId}
                albumTitle={item.albumTitle}
                audioMeta={item.audioMeta}
                type={item.id.startsWith("nd:") ? "song" : "video"}
                draggable={!props.removeMode}
                context={item.context}
                inQueue={true}
              />
            </div>
            <Show when={props.removeMode}>
              <button
                type="button"
                class="queue-remove"
                aria-label={t("queue_remove_mode") + " " + item.title}
                onClick={() => props.onRemove(index())}
              >
                {t("queue_remove_mode")}
              </button>
            </Show>
          </div>
        )}
      </SortableList>
    </div>
  );
}
