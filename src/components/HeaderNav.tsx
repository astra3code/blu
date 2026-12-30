import { Show } from "solid-js";
import type { JSX } from "@solidjs/web";
import {
  store,
  setStore,
  setConfig,
  clearSearch,
  openSubView,
  t,
  getList,
} from "@stores";
import { stripTopic } from "@utils";

interface HeaderNavProps {
  title?: JSX.Element;
  extra?: JSX.Element;
}

export function expandPlayer() {
  if (matchMedia("(orientation: landscape) and (max-width: 900px)").matches) {
    setStore((s) => {
      s.nav.player.state = true;
    });
  } else setConfig("playerCompact", false);
}

export function focusSearchInput(attempt = 0) {
  const input = document.querySelector<HTMLInputElement>(".superInput");
  if (input && !input.closest("[inert]")) input.focus();
  else if (attempt < 20)
    requestAnimationFrame(() => focusSearchInput(attempt + 1));
}

export function handleNavClick(
  feature: "queue" | "search" | "library" | "navidrome" | "list",
) {
  if (feature === "search") {
    clearSearch();
    const input = document.querySelector<HTMLInputElement>(".superInput");
    if (input) {
      input.blur();
      input.value = "";
    }
  }
  if (store.nav.active === feature) {
    store.nav[feature].ref?.scrollTo({ top: 0, behavior: "smooth" });
  } else if (feature === "list") {
    if (store.drawer.lastList) {
      const { id, type, shared } = store.drawer.lastList;
      if (type === "collection")
        void import("@modules/library").then((m) =>
          m.fetchCollection(id, shared),
        );
      else getList(id, type as any);
    } else {
      openSubView("list");
    }
  } else {
    openSubView(feature);
  }
}

export default function HeaderNav(props: HeaderNavProps) {
  const listDisplayName = () => {
    if (store.list.showStreamsNumber) {
      const count = store.list.length || store.list.list?.length || 0;
      return t("list_streams_count", count.toString());
    }
    return store.list.name || t("nav_list");
  };

  return (
    <>
      <div class="header-title">{props.title}</div>

      <nav class="header-nav">
        <Show when={store.player.stream.id}>
          <button
            type="button"
            class="header-now-playing"
            onClick={expandPlayer}
            title={`${store.player.stream.title}${store.player.stream.author ? ` — ${stripTopic(store.player.stream.author)}` : ""}`}
          >
            <span class="header-now-playing-title">
              {store.player.stream.title}
            </span>
            <Show when={store.player.stream.author}>
              <span class="header-now-playing-author">
                {stripTopic(store.player.stream.author)}
              </span>
            </Show>
          </button>
        </Show>

        <button
          type="button"
          class={["header-nav-item", { active: store.nav.active === "queue" }]}
          aria-current={store.nav.active === "queue" ? "page" : undefined}
          onClick={() => handleNavClick("queue")}
        >
          {t("nav_queue")}
        </button>
        <button
          type="button"
          class={["header-nav-item", { active: store.nav.active === "search" }]}
          aria-current={store.nav.active === "search" ? "page" : undefined}
          onClick={() => handleNavClick("search")}
        >
          {t("nav_home")}
        </button>
        <button
          type="button"
          class={[
            "header-nav-item",
            { active: store.nav.active === "library" },
          ]}
          aria-current={store.nav.active === "library" ? "page" : undefined}
          onClick={() => handleNavClick("library")}
        >
          {t("nav_library")}
        </button>
        <Show when={store.config.navidrome}>
          <button
            type="button"
            class={[
              "header-nav-item",
              { active: store.nav.active === "navidrome" },
            ]}
            aria-current={store.nav.active === "navidrome" ? "page" : undefined}
            onClick={() => handleNavClick("navidrome")}
          >
            {t("nav_navidrome")}
          </button>
        </Show>
        <Show when={store.nav.active === "list"}>
          <button
            type="button"
            class={[
              "header-nav-item header-nav-list",
              { active: store.nav.active === "list" },
            ]}
            onClick={() => {
              setStore((s) => {
                s.list.showStreamsNumber = !s.list.showStreamsNumber;
              });
            }}
            title={listDisplayName()}
          >
            {listDisplayName()}
          </button>
        </Show>

        <Show when={props.extra}>
          <div class="header-nav-extra">{props.extra}</div>
        </Show>
      </nav>
    </>
  );
}
