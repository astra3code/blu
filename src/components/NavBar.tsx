import { For, Show } from "solid-js";
import { store, openSubView, t } from "@stores";
import { handleNavClick, focusSearchInput } from "./HeaderNav";

const destinations = [
  { id: "search", icon: "", label: "nav_home" },
  { id: "find", icon: "ri-search-2-line", label: "nav_search" },
  { id: "library", icon: "ri-archive-stack-line", label: "nav_library" },
  { id: "queue", icon: "ri-order-play-fill", label: "nav_queue" },
  { id: "navidrome", icon: "ri-server-line", label: "nav_navidrome" },
] as const;

export default function NavBar() {
  const active = () =>
    store.nav.active === "search" &&
    (store.search.query || store.search.focused)
      ? "find"
      : store.nav.active;
  return (
    <nav class="app-navbar">
      <For each={destinations}>
        {(item) => (
          <Show when={item.id !== "navidrome" || store.config.navidrome}>
            <button
              type="button"
              aria-current={active() === item.id ? "page" : undefined}
              onClick={() => {
                if (item.id === "find") {
                  openSubView("search");
                  focusSearchInput();
                } else handleNavClick(item.id);
              }}
            >
              <Show
                when={item.icon}
                fallback={
                  <svg
                    aria-hidden="true"
                    width="23"
                    height="23"
                    viewBox="0 0 24 24"
                    fill="none"
                    stroke="currentColor"
                    stroke-width="1.9"
                    stroke-linejoin="round"
                  >
                    <path d="M3 10 12 2l9 8v10a1 1 0 0 1-1 1h-5v-8H9v8H4a1 1 0 0 1-1-1Z" />
                  </svg>
                }
              >
                <i aria-hidden="true" class={item.icon} />
              </Show>
              <span>{t(item.label)}</span>
            </button>
          </Show>
        )}
      </For>
    </nav>
  );
}
