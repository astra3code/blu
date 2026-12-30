import {
  createSignal,
  For,
  lazy,
  Match,
  onSettled,
  Show,
  Switch,
} from "solid-js";
import "./Search.css";
import Results from "./Results";
import Input from "./Input";
import { store, setStore, t } from "@stores";
import Filters from "./Filters";
import Home from "./Home";
import ChoiceChips from "@components/ChoiceChips";
import HeaderNav from "@components/HeaderNav";
import HeaderActions from "@components/HeaderActions";

const About = lazy(() => import("./About"));
const Changelog = lazy(() => import("./Changelog"));
const Community = lazy(() => import("./Community"));
const categories = [
  ["discover", "home_discover"],
  ["podcasts", "home_podcasts"],
  ["favorites", "library_favorites"],
  ["community", "home_tab_community"],
] as const;
const EasyUsageGuide = lazy(() => import("./EasyUsageGuide"));

type HelpTab = "about" | "guide" | "changelog";

export default function () {
  let searchRef!: HTMLElement;
  let help!: HTMLDialogElement;
  const [helpTab, setHelpTab] = createSignal<HelpTab>("guide");
  const [showHelp, setShowHelp] = createSignal(false);
  const [category, setCategory] =
    createSignal<(typeof categories)[number][0]>("discover");
  const isSearching = () =>
    Boolean(store.search.isLoading || store.search.query);

  onSettled(() => {
    setStore((s) => {
      s.nav.search.ref = searchRef;
    });
    searchRef.scrollIntoView();
  });

  function openHelp() {
    setShowHelp(true);
    help.showModal();
  }

  return (
    <section class="search" ref={searchRef}>
      <header class="sticky-bar">
        <div class="blu-brand">
          <svg
            width="30"
            height="30"
            viewBox="0 0 30 30"
            fill="none"
            aria-hidden="true"
          >
            <path
              d="M3 12v6 M9 6v18 M15 2v26 M21 8v14 M27 12v6"
              stroke="currentColor"
              stroke-width="3.5"
              stroke-linecap="round"
            />
          </svg>
          Blu
        </div>
        <HeaderNav />
        <Input />
        <button
          class="help-button ri-information-line"
          type="button"
          aria-label={t("home_help")}
          aria-haspopup="dialog"
          onClick={openHelp}
        />
        <HeaderActions />
      </header>

      <Show when={isSearching() || store.config.searchFilter !== "all"}>
        <Filters />
      </Show>

      <Show
        when={isSearching()}
        fallback={
          <div class="listening-home">
            <div>
              <h1>{t("home_browse")}</h1>
              <div
                class="browse-tabs"
                role="group"
                aria-label={t("home_browse")}
              >
                <For each={categories}>
                  {([id, label]) => (
                    <Show
                      when={
                        id !== "favorites" ||
                        store.config.librarySections.favorites
                      }
                    >
                      <button
                        type="button"
                        aria-pressed={category() === id ? "true" : "false"}
                        onClick={() => setCategory(id)}
                      >
                        {t(label)}
                      </button>
                    </Show>
                  )}
                </For>
              </div>
            </div>
            <Show when={category() !== "community"} fallback={<Community />}>
              <Home category={category()} />
            </Show>
          </div>
        }
      >
        <Results />
      </Show>

      <dialog
        class="home-help"
        ref={help}
        aria-label={t("home_help")}
        onClose={() => setShowHelp(false)}
      >
        <div class="help-heading">
          <h2>{t("home_help")}</h2>
          <button
            type="button"
            class="ri-close-large-line"
            aria-label={t("close")}
            onClick={() => help.close()}
          />
        </div>
        <Show when={showHelp()}>
          <ChoiceChips<HelpTab>
            class="homeTabs"
            name="help-tabs"
            ariaLabel={t("home_help")}
            value={helpTab()}
            onSelect={setHelpTab}
            options={[
              { value: "guide", label: t("about_learn_more") },
              { value: "about", label: t("home_tab_about") },
              { value: "changelog", label: t("home_tab_changelog") },
            ]}
          />
          <Switch fallback={<EasyUsageGuide />}>
            <Match when={helpTab() === "about"}>
              <About />
            </Match>
            <Match when={helpTab() === "changelog"}>
              <Changelog />
            </Match>
          </Switch>
        </Show>
      </dialog>
    </section>
  );
}
