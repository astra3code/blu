import { createSignal, lazy, Match, onSettled, Show, Switch } from "solid-js";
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
const EasyUsageGuide = lazy(() => import("./EasyUsageGuide"));

type HelpTab = "about" | "guide" | "changelog";

export default function () {
  let searchRef!: HTMLElement;
  let help!: HTMLDialogElement;
  const [helpTab, setHelpTab] = createSignal<HelpTab>("guide");
  const [showHelp, setShowHelp] = createSignal(false);
  const [community, setCommunity] = createSignal(false);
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
        <HeaderNav title={<p>{t("nav_search")}</p>} />
        <button
          class="help-button ri-information-line"
          type="button"
          aria-label={t("home_help")}
          aria-haspopup="dialog"
          onClick={openHelp}
        />
        <HeaderActions />
      </header>

      <div class="searchDock">
        <Input />
        <Show when={isSearching() || store.config.searchFilter !== "all"}>
          <Filters />
        </Show>
      </div>

      <Show
        when={isSearching()}
        fallback={
          <div class="listening-home">
            <Show
              when={!community()}
              fallback={
                <>
                  <button
                    class="home-link"
                    type="button"
                    onClick={() => setCommunity(false)}
                  >
                    <i class="ri-arrow-left-s-line" aria-hidden="true" />
                    {t("nav_search")}
                  </button>
                  <Community />
                </>
              }
            >
              <Home
                openHelp={() => {
                  setHelpTab("guide");
                  openHelp();
                }}
              />
              <button
                class="home-link"
                type="button"
                onClick={() => {
                  setCommunity(true);
                  searchRef.scrollTop = 0;
                }}
              >
                <i class="ri-user-heart-fill" aria-hidden="true" />
                {t("home_tab_community")}
                <i class="ri-arrow-right-s-line" aria-hidden="true" />
              </button>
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
