import { store } from "@stores";
import { type PanelRatio } from "@config";

const style =
  typeof document !== "undefined"
    ? document.documentElement.style
    : ({} as CSSStyleDeclaration);
const cssVar = style.setProperty ? style.setProperty.bind(style) : () => {};
const tabColor =
  typeof document !== "undefined"
    ? <HTMLMetaElement>document.head?.children?.namedItem("theme-color")
    : ({} as HTMLMetaElement);
const systemDark =
  typeof window !== "undefined"
    ? matchMedia("(prefers-color-scheme:dark)")
    : ({
        matches: false,
        addEventListener: () => {},
      } as unknown as MediaQueryList);

// Keep the browser chrome and all controls independent of the cover's hue.
export function themer(theme = store.config.theme) {
  const scheme =
    theme === "auto" ? (systemDark.matches ? "dark" : "light") : theme;
  cssVar("color-scheme", scheme);
  if (tabColor) tabColor.content = scheme === "dark" ? "#1c1c1d" : "#fffafa";
}

export function applyPanelRatio(ratio: PanelRatio | string) {
  const [left, right] = (ratio || "2:5").split(":");
  if (typeof document !== "undefined" && document.documentElement) {
    document.documentElement.style.setProperty("--panelRatioLeft", left || "2");
    document.documentElement.style.setProperty(
      "--panelRatioRight",
      right || "5",
    );
  }
}

systemDark.addEventListener("change", () => themer());

export { cssVar };
