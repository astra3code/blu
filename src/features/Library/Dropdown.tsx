import "./Dropdown.css";
import { store, setConfig, setStore, t } from "@stores";
import { CACHED_COLLECTION, getTracksMap } from "@modules/library";
import { clearOpusCache } from "@modules/audioCache";
import { downloadJSON, lsGetJSON, lsKeys, lsRemove, lsSetJSON } from "@utils";
import { createSignal, lazy, Show } from "solid-js";
import { render } from "@solidjs/web";
import ConfigureModal from "./ConfigureModal";

const Login = lazy(() => import("@components/Login"));

export default function Dropdown() {
  const [showConfigure, setShowConfigure] = createSignal(false);
  let detailsRef!: HTMLDetailsElement;

  async function importLibrary(e: Event) {
    const importBtn = e.target as HTMLInputElement & { files: FileList };
    const importedData = JSON.parse(await importBtn.files[0].text());

    if (importedData.meta) {
      // Check for V2 library
      // Deconsolidate V2 library
      for (const key in importedData) {
        if (importedData.hasOwnProperty(key)) {
          // Device-local: it indexes OPFS audio that never travels with the file.
          if (key === CACHED_COLLECTION) continue;
          lsSetJSON("library_" + key, importedData[key]);
        }
      }
      setStore((s) => {
        s.snackbar = t("library_imported"); // Reusing existing translation key
      });
      location.reload();
    } else {
      // Assume V1 library
      lsSetJSON("library", importedData);
      setStore((s) => {
        s.snackbar = t("library_migration_v1_v2");
      });
      location.reload(); // Trigger migration
    }
  }

  function exportLibrary() {
    const date = new Date().toISOString().split("T")[0];
    const filename = `blu_library_${date}.json`;

    const exportedData: { [key: string]: any } = {};
    for (const key of lsKeys("library_")) {
      const name = key.slice(8);
      // Device-local: the cached ids point at audio absent on any other device.
      if (name === CACHED_COLLECTION) continue;
      exportedData[name] = lsGetJSON(key, null);
    }

    downloadJSON(filename, exportedData);
  }

  async function cleanLibrary() {
    // Count items in V2 library
    let count = 0;
    const tracksMap = getTracksMap();
    count = Object.keys(tracksMap).length;

    if (confirm(t("library_clean_prompt", count.toString()))) {
      // Remove all V2 library_ keys
      for (const key of lsKeys("library")) {
        lsRemove(key);
      }

      // Cached audio lives in OPFS, which a localStorage wipe does not touch.
      await clearOpusCache();
      const { forgetDownload } = await import("@modules/downloadHistory");
      forgetDownload();

      location.reload();
    }
  }

  return (
    <>
      <details ref={detailsRef}>
        <summary aria-label={t("settings_more_options")}>
          <i aria-hidden="true" class="ri-more-2-fill" />
        </summary>
        <ul
          class="library-actions"
          onClick={(e) => {
            if ((e.target as Element).closest("button"))
              detailsRef?.removeAttribute("open");
          }}
        >
          <li>
            <button type="button" onClick={() => setShowConfigure(true)}>
              <i aria-hidden="true" class="ri-archive-stack-line" />
              {t("library_configure")}
            </button>
          </li>
          <li>
            <button
              type="button"
              onClick={() => document.getElementById("upload_ytify")?.click()}
            >
              <i aria-hidden="true" class="ri-import-line" />
              {t("library_import")}
            </button>
            <input
              hidden
              type="file"
              accept=".json,application/json"
              id="upload_ytify"
              onChange={importLibrary}
            />
          </li>
          <li>
            <button type="button" id="exportBtn" onClick={exportLibrary}>
              <i aria-hidden="true" class="ri-export-line" />
              {t("library_export")}
            </button>
          </li>
          <li>
            <button
              type="button"
              onClick={() =>
                document.getElementById("upload_songshift")?.click()
              }
            >
              <i aria-hidden="true" class="ri-refresh-line" />
              {t("library_songshift")}
            </button>
            <input
              hidden
              type="file"
              id="upload_songshift"
              onChange={async (e) => {
                const file = e.currentTarget.files?.[0];
                if (file)
                  (await import("@modules/importSongshiftStreams")).default(
                    file,
                  );
              }}
            />
          </li>
          <li>
            <button
              type="button"
              id="importYTPlaylistBtn"
              onClick={async () => {
                (await import("@modules/importYouTubePlaylist")).default();
              }}
            >
              <i aria-hidden="true" class="ri-youtube-fill youtube-icon" />
              {t("library_import_yt_playlist")}
            </button>
          </li>
          <li>
            <button
              type="button"
              onClick={async () => {
                if (!store.config.dbsync) {
                  render(() => <Login />, document.body);
                  return;
                }
                const { cleanupSyncState } = await import("@modules/cloudSync");
                cleanupSyncState();
                setConfig("dbsync", "");
                location.reload();
              }}
            >
              <i aria-hidden="true" class="ri-cloud-fill" />
              {t(store.config.dbsync ? "menu_logout" : "guide_sync_title")}
            </button>
          </li>
          <li>
            <button type="button" id="cleanLibraryBtn" onClick={cleanLibrary}>
              <i aria-hidden="true" class="ri-delete-bin-2-line" />
              {t("library_clean")}
            </button>
          </li>
        </ul>
      </details>
      <Show when={showConfigure()}>
        <ConfigureModal close={() => setShowConfigure(false)} />
      </Show>
    </>
  );
}
