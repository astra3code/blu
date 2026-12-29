import { For, Show } from "solid-js";
import { store, t } from "@stores";
import { handleNavClick } from "./HeaderNav";

const destinations = [
  { id: "queue", icon: "ri-order-play-fill", label: "nav_queue" },
  { id: "search", icon: "ri-search-2-line", label: "nav_search" },
  { id: "library", icon: "ri-archive-stack-line", label: "nav_library" },
  { id: "navidrome", icon: "ri-server-line", label: "nav_navidrome" },
] as const;

export default function NavBar() {
  return (
    <nav class="app-navbar">
      <For each={destinations}>
        {(item) => (
          <Show when={item.id !== "navidrome" || store.config.navidrome}>
            <button
              type="button"
              aria-current={store.nav.active === item.id ? "page" : undefined}
              onClick={() => handleNavClick(item.id)}
            >
              <i aria-hidden="true" class={item.icon} />
              <span>{t(item.label)}</span>
            </button>
          </Show>
        )}
      </For>
    </nav>
  );
}
