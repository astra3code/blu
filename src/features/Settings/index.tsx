import {
  createEffect,
  createMemo,
  createSignal,
  For,
  lazy,
  onSettled,
  Show,
} from "solid-js";
import type { JSX } from "@solidjs/web";
import {
  store,
  t,
  setStore,
  updateLang,
  closeSubView,
  setConfig,
  setPlayerBackground,
} from "@stores";
import type {
  AppConfig,
  CachingMode,
  PanelRatio,
  PlayerBackground,
} from "@config";
import { Selector } from "@components/Selector";
import {
  CACHED_COLLECTION,
  setCachingMode,
  deleteCollection,
  getCollection,
} from "@modules/library";
import { quickSwitch } from "@modules/playback";
import { themer, applyPanelRatio } from "@modules/theme";
import { normalizeText } from "@utils";
import SettingsActions from "./SettingsActions";
import "./Settings.css";

const NavidromeSettings = lazy(() => import("./NavidromeSettings"));
const InvidiousSettings = lazy(() => import("./InvidiousSettings"));

const sections = {
  appearance: ["settings_appearance", "ri-compass-3-line"],
  playback: ["settings_playback", "ri-music-2-line"],
  search: ["nav_search", "ri-search-2-line"],
  library: ["settings_library", "ri-archive-stack-line"],
  connections: ["settings_connections", "ri-server-line"],
  backup: ["settings_backup", "ri-refresh-line"],
} as const;
type Section = keyof typeof sections;
const categories = Object.keys(sections) as Section[];
const themes = [
  ["auto", "settings_theming_scheme_system"],
  ["light", "settings_theming_scheme_light"],
  ["dark", "settings_theming_scheme_dark"],
] as const;

function ThemePicker() {
  return (
    <fieldset id="themeSelector" class="themes">
      <legend>{t("settings_theming_scheme")}</legend>
      <For each={themes}>
        {([theme, label]) => (
          <label>
            <input
              type="radio"
              name="blu-theme"
              value={theme}
              checked={store.config.theme === theme}
              onChange={() => {
                setConfig("theme", theme);
                themer(theme);
              }}
            />
            <span class={["theme-preview", theme]} aria-hidden="true">
              <span class="theme-record" />
              <span class="theme-lines" />
              <span class="theme-progress" />
            </span>
            <span class="theme-name">{t(label)}</span>
          </label>
        )}
      </For>
    </fieldset>
  );
}

export default function Settings() {
  let panel!: HTMLElement;
  let search!: HTMLInputElement;
  let heading!: HTMLHeadingElement;
  let categoriesNav!: HTMLElement;
  const installed = matchMedia("(display-mode: standalone)").matches;
  const [query, setQuery] = createSignal("");
  const [searchOpen, setSearchOpen] = createSignal(false);
  const [active, setActive] = createSignal<Section>("appearance");
  // Mount on first expansion, then keep any unsaved server URL when collapsed.
  const [instanceOpen, setInstanceOpen] = createSignal<boolean>();
  const terms = createMemo(() =>
    normalizeText(query()).split(/\s+/).filter(Boolean),
  );
  const historyCount = createMemo(() => {
    void store.libraryUpdated;
    return getCollection("history").length;
  });
  const languages = createMemo(() => {
    const names = new Intl.DisplayNames(store.locale, { type: "language" });
    return Locales.map((code) => ({ code, label: names.of(code) || code }));
  });
  onSettled(() => {
    setStore((s) => {
      s.nav.settings.ref = panel;
    });
    panel.scrollIntoView({ block: "nearest", inline: "start" });
    heading.focus({ preventScroll: true });
    function handleEscape(e: KeyboardEvent) {
      if (
        e.key !== "Escape" ||
        e.defaultPrevented ||
        document.querySelector("dialog[open]")
      )
        return;
      // A just-disabled button can move focus to the page body.
      if (e.target !== document.body && !panel.contains(e.target as Node))
        return;
      e.preventDefault();
      if (searchOpen() || query() || document.activeElement === search)
        exitSearch();
      else closeSubView();
    }
    document.addEventListener("keydown", handleEscape);
    return () => document.removeEventListener("keydown", handleEscape);
  });
  createEffect(
    () => store.locale,
    (locale) => {
      if (document.documentElement.lang !== locale) void updateLang();
    },
  );

  function changeSearch(value: string) {
    setQuery(value);
    panel.scrollTop = 0;
    setActive("appearance");
  }
  function exitSearch() {
    changeSearch("");
    setSearchOpen(false);
    requestAnimationFrame(() => heading?.focus({ preventScroll: true }));
  }
  function jump(id: Section) {
    const group = panel.querySelector<HTMLElement>("#settings-" + id);
    group?.scrollIntoView({ block: "start" });
    group?.focus({ preventScroll: true });
    setActive(id);
  }
  function trackSection() {
    if (!categoriesNav?.offsetWidth) return;
    const top =
      panel.getBoundingClientRect().top +
      heading.parentElement!.offsetHeight +
      32;
    let current: Section = "appearance";
    for (const section of panel.querySelectorAll<HTMLElement>(
      ".settings-group",
    )) {
      if (section.getBoundingClientRect().top > top) break;
      current = section.dataset.group as Section;
    }
    if (
      panel.scrollTop > 0 &&
      panel.scrollTop + panel.clientHeight >= panel.scrollHeight - 2
    ) {
      // The last two groups can share the same scroll position.
      const focused = panel.querySelector<HTMLElement>(".settings-group:focus");
      current =
        focused && focused.getBoundingClientRect().top >= top - 34
          ? (focused.dataset.group as Section)
          : "backup";
    }
    setActive(current);
  }
  function matches(id: Section, ...keys: TranslationKeys[]) {
    if (!terms().length) return true;
    const text = normalizeText(
      [sections[id][0], ...keys].map((key) => t(key)).join(" "),
    );
    return terms().every((term) => text.includes(term));
  }
  function Group(props: { id: Section; children: JSX.Element }) {
    return (
      <div
        class="settings-group"
        id={"settings-" + props.id}
        data-group={props.id}
        role="group"
        aria-labelledby={"heading-" + props.id}
        tabindex="-1"
      >
        <h2 id={"heading-" + props.id}>
          <i aria-hidden="true" class={sections[props.id][1]} />
          {t(sections[props.id][0])}
        </h2>
        <div class="setting-list">{props.children}</div>
      </div>
    );
  }
  function Toggle(props: {
    group: Section;
    label: TranslationKeys;
    hint?: TranslationKeys;
    checked: boolean;
    onClick: () => void;
    disabled?: boolean;
  }) {
    return (
      <button
        type="button"
        role="switch"
        class="setting-row switch-row"
        aria-checked={props.checked ? "true" : "false"}
        disabled={props.disabled}
        aria-labelledby={props.label}
        aria-describedby={props.hint}
        hidden={!matches(props.group, props.label, props.hint || props.label)}
        onClick={() => props.onClick()}
      >
        <span>
          <span id={props.label}>{t(props.label)}</span>
          <Show when={props.hint}>
            {(hint) => <small id={hint()}>{t(hint())}</small>}
          </Show>
        </span>
        <span class="switch-track" aria-hidden="true" />
      </button>
    );
  }
  function changeCache(select: HTMLSelectElement) {
    const mode = select.value as CachingMode;
    if (
      mode === "off" &&
      getCollection(CACHED_COLLECTION).length &&
      !confirm(t("settings_cache_prompt"))
    ) {
      select.value = store.config.cachingMode;
      return;
    }
    setCachingMode(mode);
  }
  function clearHistory() {
    if (confirm(t("settings_clear_history", String(historyCount())))) {
      deleteCollection("history");
      setStore((s) => {
        s.libraryUpdated++;
      });
    }
  }
  return (
    <section
      class={[
        "settingsSection",
        { "search-open": searchOpen(), filtering: terms().length > 0 },
      ]}
      ref={panel}
      onScroll={trackSection}
      onKeyDown={(e) => {
        if (
          e.key === "/" &&
          !(
            e.target instanceof HTMLInputElement ||
            e.target instanceof HTMLSelectElement
          )
        ) {
          e.preventDefault();
          setSearchOpen(true);
          requestAnimationFrame(() => search.focus());
        }
      }}
    >
      <header class="settings-head">
        <button
          type="button"
          aria-label={t("close")}
          class="settings-back tooltip-left"
          onClick={closeSubView}
        >
          <svg
            aria-hidden="true"
            viewBox="0 0 24 24"
            width="23"
            height="23"
            fill="none"
            stroke="currentColor"
            stroke-width="1.8"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="M20 12H4m7-7-7 7 7 7" />
          </svg>
        </button>
        <h1 ref={heading} tabindex="-1">
          {t("nav_settings")}
        </h1>
        <button
          type="button"
          class="open-filter ri-search-2-line tooltip-right"
          aria-label={t("settings_find")}
          onClick={() => {
            setSearchOpen(true);
            requestAnimationFrame(() => search.focus());
          }}
        />
        <div class="settings-search" role="search">
          <span aria-hidden="true" class="ri-search-2-line" />
          <input
            type="search"
            autocomplete="off"
            placeholder={t("settings_find")}
            aria-label={t("settings_find")}
            ref={search}
            value={query()}
            onInput={(e) => changeSearch(e.currentTarget.value)}
          />
          <button
            type="button"
            class="close-filter ri-close-line tooltip-right"
            aria-label={t(query() ? "nd_clear_filters" : "close")}
            onClick={() => {
              if (query()) {
                changeSearch("");
                search.focus();
              } else exitSearch();
            }}
          />
        </div>
      </header>
      <div class="settings-body">
        <nav
          ref={categoriesNav}
          aria-label={t("nav_settings")}
          class="settings-nav"
        >
          <For each={categories}>
            {(id) => (
              <button
                type="button"
                aria-current={active() === id ? "location" : undefined}
                onClick={() => jump(id)}
              >
                <i class={sections[id][1]} aria-hidden="true" />
                {t(sections[id][0])}
              </button>
            )}
          </For>
        </nav>
        <div class="settings-groups">
          <Group id="appearance">
            <div
              class="setting-row theme-row"
              hidden={
                !matches(
                  "appearance",
                  "settings_theming_scheme",
                  "settings_theming_scheme_light",
                  "settings_theming_scheme_dark",
                  "settings_theming_scheme_system",
                )
              }
            >
              <ThemePicker />
            </div>
            <Selector
              label="settings_language"
              id="languageSelector"
              value={store.locale}
              hidden={!matches("appearance", "settings_language")}
              onChange={(e) => {
                const locale = e.target.value;
                setStore((s) => {
                  s.config.language = locale;
                  s.locale = locale;
                });
              }}
            >
              <For each={languages()}>
                {(item) => <option value={item.code}>{item.label}</option>}
              </For>
            </Selector>
            <Selector
              label="settings_player_background"
              id="playerBackgroundSelector"
              value={store.config.playerBackground}
              hidden={
                !matches(
                  "appearance",
                  "settings_player_background",
                  "settings_bg_frost_motion",
                  "settings_bg_blur_motion",
                )
              }
              onChange={(e) =>
                setPlayerBackground(e.target.value as PlayerBackground)
              }
            >
              <option value="none">{t("settings_bg_none")}</option>
              <option value="frost">{t("settings_bg_frost")}</option>
              <option value="frost-motion">
                {t("settings_bg_frost_motion")}
              </option>
              <option value="blur">{t("settings_bg_blur")}</option>
              <option value="blur-motion">
                {t("settings_bg_blur_motion")}
              </option>
            </Selector>
            <Selector
              label="settings_panel_ratio"
              id="panelRatioSelector"
              value={store.config.panelRatio}
              hidden={!matches("appearance", "settings_panel_ratio")}
              onChange={(e) => {
                const val = e.target.value as PanelRatio;
                applyPanelRatio(val);
                setConfig("panelRatio", val);
              }}
            >
              <For each={["1:1", "2:3", "3:4", "1:2", "2:5"]}>
                {(ratio) => <option value={ratio}>{ratio}</option>}
              </For>
            </Selector>
            <Toggle
              group="appearance"
              label="settings_load_images"
              checked={store.config.loadImage}
              onClick={() => setConfig("loadImage", !store.config.loadImage)}
            />
          </Group>
          <Group id="playback">
            <Selector
              label="settings_audio_quality"
              id="qualityPreference"
              value={store.config.quality}
              hidden={
                !matches(
                  "playback",
                  "settings_audio_quality",
                  "settings_quality_worst",
                  "settings_quality_low",
                  "settings_quality_medium",
                  "settings_quality_high",
                )
              }
              onChange={(e) => {
                setConfig("quality", e.target.value as AppConfig["quality"]);
                void quickSwitch();
              }}
            >
              <option value="worst">{t("settings_quality_worst")}</option>
              <option value="low">{t("settings_quality_low")}</option>
              <option value="medium">{t("settings_quality_medium")}</option>
              <option value="high">{t("settings_quality_high")}</option>
            </Selector>
            <Toggle
              group="playback"
              label="settings_stable_volume"
              hint="settings_volume_hint"
              checked={store.config.stableVolume}
              onClick={() => {
                setConfig("stableVolume", !store.config.stableVolume);
                void quickSwitch();
              }}
            />
            <Toggle
              group="playback"
              label="settings_watchmode"
              hint="settings_watch_hint"
              checked={!!store.config.watchMode}
              onClick={() =>
                setConfig("watchMode", store.config.watchMode ? "" : "144p")
              }
            />
            <Toggle
              group="playback"
              label="settings_sponsorblock"
              hint="settings_sponsor_hint"
              checked={store.config.sponsorblock}
              onClick={() =>
                setConfig("sponsorblock", !store.config.sponsorblock)
              }
            />
            <Show when={installed}>
              <Selector
                id="shareAction"
                label="settings_pwa_share_action"
                value={store.config.shareAction}
                hidden={
                  !matches(
                    "playback",
                    "settings_pwa_share_action",
                    "settings_pwa_watch",
                  )
                }
                onChange={(e) =>
                  setConfig(
                    "shareAction",
                    e.target.value as AppConfig["shareAction"],
                  )
                }
              >
                <option value="play">{t("player_play_button")}</option>
                <option value="watch">{t("settings_pwa_watch")}</option>
              </Selector>
            </Show>
          </Group>
          <Group id="search">
            <Toggle
              group="search"
              label="settings_display_suggestions"
              checked={store.config.searchSuggestions}
              onClick={() =>
                setConfig("searchSuggestions", !store.config.searchSuggestions)
              }
            />
            <Toggle
              group="search"
              label="settings_save_recent_searches"
              checked={store.config.saveRecentSearches}
              onClick={() =>
                setConfig(
                  "saveRecentSearches",
                  !store.config.saveRecentSearches,
                )
              }
            />
            <Toggle
              group="search"
              label="settings_link_capturing"
              checked={store.config.searchBarLinkCapture}
              onClick={() =>
                setConfig(
                  "searchBarLinkCapture",
                  !store.config.searchBarLinkCapture,
                )
              }
            />
          </Group>
          <Group id="library">
            <Selector
              label="settings_caching_mode"
              id="cachingModeSelector"
              value={store.config.cachingMode}
              hidden={
                !matches(
                  "library",
                  "settings_caching_mode",
                  "settings_caching_mode_auto",
                  "settings_caching_mode_on_demand",
                  "guide_offline_title",
                  "downloads",
                )
              }
              onChange={(e) => changeCache(e.target)}
            >
              <option value="auto">{t("settings_caching_mode_auto")}</option>
              <option value="on-demand">
                {t("settings_caching_mode_on_demand")}
              </option>
              <option value="off">{t("settings_caching_mode_off")}</option>
            </Selector>
            <button
              type="button"
              class="setting-row action"
              hidden={!matches("library", "downloads", "guide_offline_title")}
              onClick={async () => {
                const { showDownloads } = await import("@modules/offline");
                showDownloads();
              }}
            >
              <span>{t("downloads")}</span>
              <i aria-hidden="true" class="ri-arrow-right-s-line" />
            </button>
            <Toggle
              group="library"
              label="settings_store_history"
              checked={store.config.history}
              onClick={() => setConfig("history", !store.config.history)}
            />
            <button
              type="button"
              class="setting-row action"
              onClick={clearHistory}
              disabled={!historyCount()}
              hidden={!matches("library", "settings_erase_history")}
            >
              <span>
                {t("settings_erase_history")} ({historyCount()})
              </span>
              <i class="ri-delete-bin-2-line" aria-hidden="true" />
            </button>
            <Toggle
              group="library"
              label="community_share_label"
              hint={
                store.config.invidiousInstance
                  ? "settings_sharing_paused"
                  : "settings_share_hint"
              }
              disabled={!!store.config.invidiousInstance}
              checked={
                !store.config.invidiousInstance && store.config.communityShare
              }
              onClick={() =>
                setConfig("communityShare", !store.config.communityShare)
              }
            />
          </Group>
          <Group id="connections">
            <div
              class="setting-row plugin"
              hidden={
                !matches(
                  "connections",
                  "settings_navidrome_plugin",
                  "nd_server_url",
                  "nd_username",
                  "nd_password",
                  "nd_stream_format",
                  "nd_scrobble",
                )
              }
            >
              <button
                type="button"
                role="switch"
                class="switch-row"
                aria-checked={store.config.navidrome ? "true" : "false"}
                onClick={() => setConfig("navidrome", !store.config.navidrome)}
              >
                <span>{t("settings_navidrome_plugin")}</span>
                <span class="switch-track" aria-hidden="true" />
              </button>
              <Show when={store.config.navidrome}>
                <NavidromeSettings />
              </Show>
            </div>
            <div
              class="setting-row plugin"
              hidden={
                !matches(
                  "connections",
                  "settings_invidious_instance",
                  "nd_server_url",
                )
              }
            >
              <button
                type="button"
                class="action"
                aria-expanded={instanceOpen() ? "true" : "false"}
                onClick={() => {
                  setInstanceOpen(!instanceOpen());
                }}
              >
                <span>
                  {t("settings_invidious_instance")}
                  <small>
                    {store.config.invidiousInstance || t("settings_builtin")}
                  </small>
                </span>
                <i class="ri-arrow-right-s-line" aria-hidden="true" />
              </button>
              <div hidden={!instanceOpen()}>
                <Show when={instanceOpen() !== undefined}>
                  <InvidiousSettings />
                </Show>
              </div>
            </div>
          </Group>
          <Group id="backup">
            <SettingsActions visible={(key) => matches("backup", key)} />
          </Group>
          <div class="no-settings" role="status">
            <p>{t("search_empty", query())}</p>
            <button
              type="button"
              onClick={() => {
                changeSearch("");
                search.focus();
              }}
            >
              {t("settings_show_all")}
            </button>
          </div>
        </div>
      </div>
    </section>
  );
}
