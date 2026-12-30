import { createSignal, Show } from "solid-js";
import { store, t, setStore } from "@stores";
import { createDefaultConfig, type AppConfig } from "@config";
import { downloadJSON } from "@utils";
import { preferencesForExport, readPreferences } from "./preferences";

export default function SettingsActions(props: {
  visible: (label: TranslationKeys) => boolean;
}) {
  let upload!: HTMLInputElement;
  const [message, setMessage] = createSignal<TranslationKeys>();
  const [busy, setBusy] = createSignal(false);

  function apply(config: Partial<AppConfig>) {
    const next = { ...store.config, ...config, dbsync: store.config.dbsync };
    // Update the store as well so pagehide never flushes a stale edit over the import.
    try {
      localStorage.setItem("config", JSON.stringify(next));
    } catch {
      setMessage("settings_save_failed");
      return;
    }
    setStore((s) => {
      s.config = next;
    });
    location.reload();
  }

  async function clearCache() {
    if (!confirm(t("settings_app_cache_prompt"))) return;
    setBusy(true);
    try {
      if ("caches" in window) {
        const keys = await caches.keys();
        await Promise.all(
          keys
            .filter((key) => key.startsWith("ytify-"))
            .map((key) => caches.delete(key)),
        );
      }
      if ("serviceWorker" in navigator) {
        const reg = await navigator.serviceWorker.getRegistration();
        if (reg) await reg.unregister();
      }
      location.reload();
    } catch {
      setMessage("settings_cache_failed");
      setBusy(false);
    }
  }
  async function importSettings() {
    const file = upload.files?.[0];
    if (!file) return;
    upload.value = "";
    setMessage(undefined);
    try {
      const preferences = readPreferences(await file.text(), Locales);
      if (confirm(t("settings_import_prompt"))) apply(preferences);
    } catch {
      setMessage("settings_invalid_backup");
    }
  }
  function exportSettings() {
    setMessage(undefined);
    const date = new Date().toISOString().split("T")[0];
    downloadJSON(
      `blu_settings_${date}.json`,
      preferencesForExport(store.config),
    );
  }
  return (
    <>
      <button
        type="button"
        class="setting-row action"
        hidden={!props.visible("settings_export")}
        onClick={exportSettings}
      >
        <span>
          {t("settings_export")}
          <small>{t("settings_backup_hint")}</small>
        </span>
        <i aria-hidden="true" class="ri-export-line" />
      </button>
      <button
        type="button"
        class="setting-row action"
        hidden={!props.visible("settings_import")}
        onClick={() => upload.click()}
      >
        {t("settings_import")}
        <i aria-hidden="true" class="ri-import-line" />
      </button>
      <input
        type="file"
        ref={upload}
        id="importSettingsBtn"
        accept=".json,application/json"
        hidden
        onChange={importSettings}
      />
      <button
        type="button"
        class="setting-row action"
        disabled={busy()}
        hidden={!props.visible("settings_clear_cache")}
        onClick={clearCache}
      >
        <span>
          {t("settings_clear_cache")}
          <small>{t("settings_app_cache_hint")}</small>
        </span>
        <i aria-hidden="true" class="ri-delete-bin-2-line" />
      </button>
      <button
        type="button"
        class="setting-row action restore"
        hidden={!props.visible("settings_restore")}
        onClick={() => {
          if (confirm(t("settings_reset_prompt"))) apply(createDefaultConfig());
        }}
      >
        {t("settings_restore")}
        <i aria-hidden="true" class="ri-refresh-line" />
      </button>
      <Show when={message()}>
        {(key) => (
          <p class="settings-error" role="alert">
            {t(key())}
          </p>
        )}
      </Show>
    </>
  );
}
