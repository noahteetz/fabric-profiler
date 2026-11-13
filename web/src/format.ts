const nf0 = new Intl.NumberFormat("de-DE", { maximumFractionDigits: 0 });
const nf1 = new Intl.NumberFormat("de-DE", { maximumFractionDigits: 1, minimumFractionDigits: 1 });
const nf2 = new Intl.NumberFormat("de-DE", { maximumFractionDigits: 2, minimumFractionDigits: 2 });

export const int = (v: number | undefined) => (v == null || !isFinite(v) ? "–" : nf0.format(v));
export const dec1 = (v: number | undefined) => (v == null || !isFinite(v) ? "–" : nf1.format(v));
export const dec2 = (v: number | undefined) => (v == null || !isFinite(v) ? "–" : nf2.format(v));

export function ms(v: number | undefined): string {
  if (v == null || !isFinite(v)) return "–";
  if (v >= 100) return nf0.format(v) + " ms";
  if (v >= 10) return nf1.format(v) + " ms";
  return nf2.format(v) + " ms";
}

export function mb(v: number | undefined): string {
  if (v == null || !isFinite(v)) return "–";
  return v >= 1024 ? nf1.format(v / 1024) + " GB" : nf0.format(v) + " MB";
}

export function pct(v: number | undefined): string {
  return v == null || !isFinite(v) ? "–" : nf0.format(v) + " %";
}

export function duration(msTotal: number): string {
  const s = Math.floor(msTotal / 1000);
  const d = Math.floor(s / 86400);
  const h = Math.floor((s % 86400) / 3600);
  const m = Math.floor((s % 3600) / 60);
  if (d > 0) return `${d}d ${h}h`;
  if (h > 0) return `${h}h ${m}m`;
  if (m > 0) return `${m}m ${s % 60}s`;
  return `${s}s`;
}

export function clock(t: number, withDate = false): string {
  const d = new Date(t);
  const time = d.toLocaleTimeString("de-DE", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
  return withDate ? d.toLocaleDateString("de-DE", { day: "2-digit", month: "2-digit" }) + " " + time : time;
}

/** "minecraft:zombie_villager" -> "zombie_villager", modded ids keep their namespace. */
export function shortId(id: string): string {
  return id.startsWith("minecraft:") ? id.slice(10) : id;
}
