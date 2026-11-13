import { useEffect, useState } from "react";

/** Reads a CSS custom property from :root (canvas charts need real color values). */
export function cssVar(name: string): string {
  return getComputedStyle(document.documentElement).getPropertyValue(name).trim() || "#888";
}

export type Theme = "dark" | "light";

/** Current effective theme; charts re-create themselves when it changes. */
export function useTheme(): [Theme, (t: Theme) => void] {
  const read = (): Theme => {
    const forced = document.documentElement.dataset.theme;
    if (forced === "dark" || forced === "light") return forced;
    return window.matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark";
  };
  const [theme, setThemeState] = useState<Theme>(read);

  useEffect(() => {
    const mq = window.matchMedia("(prefers-color-scheme: light)");
    const onChange = () => setThemeState(read());
    mq.addEventListener("change", onChange);
    return () => mq.removeEventListener("change", onChange);
  }, []);

  const setTheme = (t: Theme) => {
    document.documentElement.dataset.theme = t;
    try {
      localStorage.setItem("fp-theme", t);
    } catch {
      /* ignore */
    }
    setThemeState(t);
  };
  return [theme, setTheme];
}

export function applyStoredTheme() {
  try {
    const t = localStorage.getItem("fp-theme");
    if (t === "dark" || t === "light") document.documentElement.dataset.theme = t;
  } catch {
    /* ignore */
  }
}
