import {
  createSignal,
  createMemo,
  onSettled,
  onCleanup,
  For,
  Show,
} from "solid-js";
import { Portal } from "@solidjs/web";
import { store, t } from "@stores";
import { stripTopic, normalizeText } from "@utils";
import { getCachedTrackIdsSync } from "@modules/audioCache";
import { getTrack } from "@modules/trackStore";
import { player } from "@modules/playback";
import { find } from "./Discovery";
import "./ArtistProfile.css";

type Release = { title: string; year: string; art: string };
type Profile = { key: string; albums: Release[]; tracks: Release[] };
let catalog: Profile[] | undefined;

export default function ArtistProfile(props: {
  artist: readonly [string, string];
  close: () => void;
}) {
  let panel!: HTMLDialogElement;
  const [profile, setProfile] = createSignal<Profile>();
  const [loading, setLoading] = createSignal(true);
  const portrait = () => "/artists/" + props.artist[0] + ".jpg";
  const name = () => props.artist[1];
  const controller = new AbortController();
  onCleanup(() => controller.abort());

  async function load() {
    try {
      if (!catalog) {
        const res = await fetch("/artists/catalog.json", {
          signal: AbortSignal.any([
            controller.signal,
            AbortSignal.timeout(5500),
          ]),
        });
        if (!res.ok) return;
        const rows: Profile[] = await res.json();
        if (!Array.isArray(rows)) return;
        catalog = rows;
      }
      if (!controller.signal.aborted)
        setProfile(catalog.find((row) => row.key === props.artist[0]));
    } catch {
      // The artist and downloaded items remain usable without catalog metadata.
    } finally {
      if (!controller.signal.aborted) setLoading(false);
    }
  }
  onSettled(() => {
    panel.showModal();
    void load();
  });
  const local = createMemo(() => {
    void store.libraryUpdated;
    if (store.config.cachingMode === "off") return [];
    const key = normalizeText(name());
    return getCachedTrackIdsSync()
      .flatMap((id) => {
        const item = getTrack(id);
        return item && normalizeText(stripTopic(item.author) || "") === key
          ? [item]
          : [];
      })
      .slice(0, 5);
  });
  function search(title = "") {
    panel.close();
    find([name(), title].join(" ").trim());
  }
  function release(row: Release, album: boolean) {
    return (
      <button
        type="button"
        class={album ? "record" : "track"}
        onClick={() => search(row.title)}
        disabled={store.offline}
      >
        <Show when={store.config.loadImage}>
          <img
            alt=""
            loading="lazy"
            referrerpolicy="no-referrer"
            src={store.offline ? portrait() : row.art}
            onError={(e) => {
              const image = e.currentTarget;
              if (image.getAttribute("src") !== portrait())
                image.src = portrait();
              else image.hidden = true;
            }}
          />
        </Show>
        <span>
          <strong>{row.title}</strong>
          <small>{row.year}</small>
        </span>
        <Show when={!album && !store.offline}>
          <i aria-hidden="true" class="ri-search-2-line" />
        </Show>
      </button>
    );
  }
  return (
    <Portal>
      <dialog
        class="artist-profile"
        aria-labelledby="artist-name"
        ref={panel}
        onClose={() => props.close()}
        onClick={(e) => {
          if (e.target === panel) panel.close();
        }}
      >
        <section>
          <header>
            <Show when={store.config.loadImage}>
              <img alt="" src={portrait()} />
            </Show>
            <div>
              <h2 id="artist-name">{name()}</h2>
              <Show
                when={!store.offline}
                fallback={<small>{t("home_offline")}</small>}
              >
                <button
                  type="button"
                  class="catalog-search"
                  onClick={() => search()}
                >
                  {t("artist_search")}
                </button>
              </Show>
            </div>
            <button
              type="button"
              class="ri-close-large-line"
              onClick={() => panel.close()}
              aria-label={t("close")}
            />
          </header>
          <Show when={local().length}>
            <h3>{t("hub_cached")}</h3>
            <For each={local()}>
              {(item) => (
                <button
                  type="button"
                  class="track"
                  onClick={() => {
                    panel.close();
                    player(item.id);
                  }}
                >
                  <i aria-hidden="true" class="ri-play-circle-line" />
                  {item.title}
                </button>
              )}
            </For>
          </Show>
          <Show
            when={profile()}
            fallback={
              <p role="status">
                {loading() ? t("loading") : t("artist_unavailable")}
              </p>
            }
          >
            {(data) => (
              <>
                <h3>{t("artist_albums")}</h3>
                <div class="records">
                  <For each={data().albums}>{(row) => release(row, true)}</For>
                </div>
                <h3>{t("artist_picks")}</h3>
                <Show when={!store.offline}>
                  <p>{t("artist_credits")}</p>
                </Show>
                <For each={data().tracks}>{(row) => release(row, false)}</For>
              </>
            )}
          </Show>
        </section>
      </dialog>
    </Portal>
  );
}
