import LikeButton from "./LikeButton";
import { playbackFailed } from "@modules/playback";
import { store, setStore, getList, t } from "@stores";
import { isTopicAuthor, stripTopic, playerTitle } from "@utils";

export default function () {
  const isNavidrome = () => store.player.stream.id.startsWith("nd:");

  return (
    <div class="mediaDetails">
      <div class="track-info">
        <button
          type="button"
          id="title"
          title={store.player.stream.title}
          onClick={(e) => {
            e.preventDefault();
            if (!store.player.stream.id) return;
            setStore((s) => {
              s.actionsMenu = store.player.stream;
            });
          }}
        >
          {playerTitle(store.player.stream.title, store.player.stream.author) ||
            store.player.status}
        </button>
        <p
          id="author"
          role="status"
          class={{
            clickable:
              !playbackFailed() && Boolean(store.player.stream.authorId),
          }}
          onClick={() => {
            const { authorId, author } = store.player.stream;
            if (!authorId || playbackFailed()) return;
            setStore((s) => {
              s.list.name = isTopicAuthor(author)
                ? "Artist - " + stripTopic(author)
                : "";
            });
            void getList(
              authorId,
              isTopicAuthor(author) || isNavidrome() ? "artist" : "channel",
            );
          }}
        >
          {playbackFailed()
            ? t("player_retry_hint")
            : stripTopic(store.player.stream.author || "")}
        </p>
      </div>
      <LikeButton />
    </div>
  );
}
