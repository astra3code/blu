import { Show, createMemo } from "solid-js";
import { store, t, setStore } from "@stores";
import { transferFor, progressText, showDownloads } from "@modules/offline";
import { readDownloads } from "@modules/downloadHistory";
import DownloadIcon from "./DownloadIcon";
import "./DownloadNotice.css";

export default function DownloadNotice() {
  const id = () => store.downloadNotice || "";
  const job = () => transferFor(id());
  const record = createMemo(() => {
    void store.libraryUpdated;
    return readDownloads().find((item) => item.id === id());
  });
  const title = () => job()?.track.title || record()?.title || t("downloads");
  const status = () =>
    job()
      ? progressText(job()!)
      : t(record()?.status === "file" ? "download_exported" : "download_saved");
  return (
    <aside class="download-notice" aria-label={t("downloads")}>
      <button type="button" class="download-link" onClick={showDownloads}>
        <DownloadIcon />
        <span>
          <strong class="truncate">{title()}</strong>
          <small class="truncate" role="status">
            {status()}
          </small>
          <Show when={job()?.status === "saving"}>
            <progress
              max="100"
              value={job()?.percent}
              aria-label={t("offline_saving")}
            />
          </Show>
        </span>
      </button>
      <button
        type="button"
        class="ri-close-line tooltip-right"
        aria-label={t("close")}
        onClick={() =>
          setStore((s) => {
            s.downloadNotice = undefined;
          })
        }
      />
    </aside>
  );
}
