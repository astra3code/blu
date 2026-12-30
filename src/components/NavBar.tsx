import { For, Show } from "solid-js";
import { store, t } from "@stores";
import { handleNavClick } from "./HeaderNav";

const destinations = [
  { id: "queue", icon: "ri-order-play-fill", label: "nav_queue" },
  { id: "search", icon: "", label: "nav_search" },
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
