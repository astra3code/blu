import { describe, expect, test } from "bun:test";
import { createDefaultConfig } from "../src/config";
import {
  preferencesForExport,
  readPreferences,
} from "../src/features/Settings/preferences";

describe("settings backups", () => {
  const locales = ["en", "cnr"];
  const read = (settings: unknown) =>
    readPreferences(JSON.stringify(settings), locales);

  test("round trips preferences without transferring the sync account", () => {
    const config = createDefaultConfig();
    config.dbsync = "keep-local";
    config.language = "cnr";
    config.history = false;
    config.quality = "high";
    config.librarySections.favorites = false;
    const backup = preferencesForExport(config);
    expect("dbsync" in backup).toBe(false);
    expect(config.dbsync).toBe("keep-local");
    expect(read(backup)).toEqual(backup);
    expect(read({ ...backup, dbsync: "another-account" })).toEqual(backup);
  });
  test("retains known keys from older backups without adding unknown preferences", () => {
    expect(read({ theme: "light", oldKey: "discard", language: "cn" })).toEqual(
      { theme: "light", language: "cnr" },
    );
  });
  test("rejects invalid data before applying any preference", () => {
    expect(() => readPreferences("invalid JSON", locales)).toThrow();
    for (const invalid of [
      null,
      {},
      [],
      { unknown: true },
      { theme: "blu" },
      { history: false, quality: "invalid" },
      { volume: "152" },
      { volume: "NaN" },
      { language: "unknown" },
      { librarySections: { history: "yes" } },
      { cachingMode: 5 },
      { panelRatio: "1:0" },
    ]) {
      expect(() => read(invalid)).toThrow();
    }
  });
});
