import {
  type AppConfig,
  createDefaultConfig,
  CACHING_MODES,
  PLAYER_BACKGROUNDS,
  LIBRARY_TABS,
  LIBRARY_SORTS,
} from "@config";

const choices: Partial<Record<keyof AppConfig, readonly string[]>> = {
  theme: ["auto", "light", "dark"],
  quality: ["worst", "low", "medium", "high"],
  shareAction: ["play", "watch"],
  panelRatio: ["1:1", "2:3", "3:4", "1:2", "2:5"],
  cachingMode: CACHING_MODES,
  playerBackground: PLAYER_BACKGROUNDS,
  libraryTab: LIBRARY_TABS,
  librarySort: LIBRARY_SORTS,
  sortOrder: ["asc", "desc"],
  sortBy: ["modified", "name", "artist", "duration"],
};

// Older Blu exports can contain an account identifier. Never transfer it.
export function preferencesForExport(config: AppConfig) {
  const { dbsync: _, ...preferences } = config;
  return preferences;
}

export function readPreferences(text: string, locales: string[]) {
  const raw = JSON.parse(text);
  if (!raw || typeof raw !== "object" || Array.isArray(raw))
    throw new Error("Invalid backup");
  const defaults = preferencesForExport(createDefaultConfig());
  const changes: Partial<typeof defaults> = {};
  for (const key of Object.keys(defaults) as (keyof typeof defaults)[]) {
    if (!Object.hasOwn(raw, key)) continue;
    const value = key === "language" && raw[key] === "cn" ? "cnr" : raw[key];
    if (
      typeof value !== typeof defaults[key] ||
      value === null ||
      (choices[key] && !choices[key]?.includes(value))
    ) {
      throw new Error("Invalid preference");
    }
    if (key === "language" && value && !locales.includes(value))
      throw new Error("Unsupported language");
    if (
      key === "volume" &&
      (!value.trim() || !(Number(value) >= 0 && Number(value) <= 100))
    )
      throw new Error("Invalid volume");
    if (key === "invidiousInstance" && value) {
      const url = new URL(value);
      if (
        !["http:", "https:"].includes(url.protocol) ||
        url.username ||
        url.password
      )
        throw new Error("Invalid instance");
    }
    if (key === "librarySections") {
      if (Array.isArray(value)) throw new Error("Invalid sections");
      const sections = { ...defaults.librarySections };
      for (const section of Object.keys(
        sections,
      ) as (keyof typeof sections)[]) {
        if (!Object.hasOwn(value, section)) continue;
        if (typeof value[section] !== "boolean")
          throw new Error("Invalid section");
        sections[section] = value[section];
      }
      changes[key] = sections;
    } else changes[key] = value;
  }
  if (!Object.keys(changes).length)
    throw new Error("No recognized preferences");
  return changes;
}
