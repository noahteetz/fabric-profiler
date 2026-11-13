import { useEffect, useMemo, useRef } from "react";
import uPlot from "uplot";
import "uplot/dist/uPlot.min.css";
import type { History } from "../api";
import { cssVar, type Theme } from "../theme";
import { useScale } from "../scale";

export interface SeriesDef {
  key: string;            // series key from the API, or a function of all series
  label: string;
  color: string;          // CSS variable name
  compute?: (s: Record<string, number[]>, i: number) => number;
  dash?: boolean;
}

export interface Threshold {
  value: number;
  label: string;
  color?: string;         // CSS variable name
}

export interface Range {
  from: number;
  to: number;
}

interface Props {
  title: string;
  hint?: string;
  history: History | null;
  series: SeriesDef[];
  format: (v: number) => string;
  theme: Theme;
  stacked?: boolean;
  height?: number;
  yMin?: number;
  yMax?: number;
  /** Cap the y axis near the 98th percentile so one huge spike does not flatten the chart. */
  clipOutliers?: boolean;
  thresholds?: Threshold[];
  selection?: Range | null;
  onSelect?: (r: Range) => void;
  headline?: string;
  /** Fill the parent panel: the chart takes whatever height is left (monitor mode). */
  fill?: boolean;
}

const SYNC_KEY = "fp-sync";

/** Builds uPlot data: time in seconds, nulls for gaps (server offline), optional stacking. */
function buildData(h: History, defs: SeriesDef[], stacked: boolean) {
  const gap = h.resolution * 1000 * 3.5;
  const t: number[] = [];
  const raw: (number | null)[][] = defs.map(() => []);
  for (let i = 0; i < h.t.length; i++) {
    if (i > 0 && h.t[i] - h.t[i - 1] > gap) {
      t.push((h.t[i - 1] + h.resolution * 1000) / 1000);
      raw.forEach((r) => r.push(null));
    }
    t.push(h.t[i] / 1000);
    defs.forEach((d, j) => raw[j].push(d.compute ? d.compute(h.series, i) : h.series[d.key]?.[i] ?? null));
  }
  if (!stacked) return { data: [t, ...raw] as uPlot.AlignedData, raw };
  const acc = new Array(t.length).fill(0);
  const stackedSeries = raw.map((r) =>
    r.map((v, i) => (v == null ? null : (acc[i] += v))),
  );
  return { data: [t, ...stackedSeries] as uPlot.AlignedData, raw };
}

export default function TimeChart(p: Props) {
  const wrap = useRef<HTMLDivElement>(null);
  const plot = useRef<uPlot | null>(null);
  const rawRef = useRef<(number | null)[][]>([]);
  const propsRef = useRef(p);
  propsRef.current = p;
  const scaleRef = useRef(1);
  scaleRef.current = useScale();

  const built = useMemo(
    () => (p.history ? buildData(p.history, p.series, !!p.stacked) : null),
    [p.history, p.series, p.stacked],
  );
  rawRef.current = built?.raw ?? [];

  const defsKey = p.series.map((s) => s.key + s.color).join("|");

  // Create the chart (again when series, theme or stacking change).
  useEffect(() => {
    const el = wrap.current;
    if (!el) return;
    const grid = cssVar("--grid");
    const axis = cssVar("--muted");
    const surface = cssVar("--surface");
    const { series, stacked, format } = propsRef.current;

    const opts: uPlot.Options = {
      width: el.clientWidth || 600,
      height: propsRef.current.height ?? 200,
      cursor: {
        sync: { key: SYNC_KEY },
        // Mouse offsets arrive in screen px; the chart lives inside the zoomed content.
        move: (_u, left, top) => [left / scaleRef.current, top / scaleRef.current],
        drag: { x: true, y: false, setScale: false },
        points: { size: 8, width: 2, stroke: surface },
      },
      select: { show: true, left: 0, top: 0, width: 0, height: 0 },
      legend: { live: true },
      scales: {
        x: { time: true },
        y: {
          range: (u, min, max) => {
            const lo = propsRef.current.yMin ?? Math.min(0, min);
            let hi = propsRef.current.yMax ?? max;
            // Keep single huge spikes from flattening everything else; they are listed under Lag-Spikes.
            if (propsRef.current.clipOutliers && propsRef.current.yMax == null) {
              const vals: number[] = [];
              for (let s = 1; s < u.data.length; s++) for (const x of u.data[s]) if (x != null) vals.push(x as number);
              if (vals.length > 20) {
                vals.sort((a, b) => a - b);
                const p98 = vals[Math.floor(vals.length * 0.98)];
                hi = Math.min(hi, Math.max(p98 * 1.6, ...(propsRef.current.thresholds ?? []).map((t) => t.value * 1.3)));
              }
            }
            for (const th of propsRef.current.thresholds ?? []) hi = Math.max(hi, th.value * 1.1);
            if (!isFinite(hi) || hi <= lo) hi = lo + 1;
            return [lo, propsRef.current.yMax ?? hi * 1.08];
          },
        },
      },
      axes: [
        {
          stroke: axis,
          grid: { stroke: grid, width: 1 },
          ticks: { stroke: grid, width: 1 },
          font: "11px Inter, system-ui, sans-serif",
          values: (_u, splits) => {
            const step = splits.length > 1 ? splits[1] - splits[0] : 0;
            const span = splits.length > 1 ? splits[splits.length - 1] - splits[0] : 0;
            return splits.map((s) => {
              const d = new Date(s * 1000);
              if (span > 2 * 86400) return d.toLocaleDateString("de-DE", { day: "2-digit", month: "2-digit" }) + " " + d.toLocaleTimeString("de-DE", { hour: "2-digit", minute: "2-digit" });
              if (step >= 60) return d.toLocaleTimeString("de-DE", { hour: "2-digit", minute: "2-digit" });
              return d.toLocaleTimeString("de-DE", { hour: "2-digit", minute: "2-digit", second: "2-digit" });
            });
          },
        },
        {
          stroke: axis,
          grid: { stroke: grid, width: 1 },
          ticks: { show: false },
          size: 58,
          font: "11px Inter, system-ui, sans-serif",
          values: (_u, vals) => vals.map((v) => format(v)),
        },
      ],
      series: [
        {
          label: "Zeit",
          value: (u, v) => {
            const t = v ?? (u.data[0].length ? (u.data[0][u.data[0].length - 1] as number) : null);
            return t == null ? "–" : new Date(t * 1000).toLocaleTimeString("de-DE");
          },
        },
        ...series.map((s, i) => {
          const color = cssVar(s.color);
          return {
            label: s.label,
            stroke: color,
            width: stacked ? 1 : 2,
            dash: s.dash ? [6, 4] : undefined,
            fill: stacked ? color + "d0" : undefined,
            points: { show: false },
            spanGaps: false,
            value: (_u: uPlot, _v: number | null, _si: number, idx: number | null) => {
              const raw = rawRef.current[i] ?? [];
              // Not hovering: show the latest non-empty value.
              let at = idx;
              if (at == null) for (at = raw.length - 1; at >= 0 && raw[at] == null; at--);
              const r = at != null && at >= 0 ? raw[at] : null;
              return r == null ? "–" : format(r);
            },
          } as uPlot.Series;
        }),
      ],
      bands: stacked
        ? series.slice(1).map((_, i) => ({ series: [i + 2, i + 1] as [number, number] }))
        : undefined,
      hooks: {
        draw: [
          (u) => {
            const ctx = u.ctx;
            const { left, top, width, height } = u.bbox;
            const sel = propsRef.current.selection;
            if (sel) {
              const x0 = Math.max(left, u.valToPos(sel.from / 1000, "x", true));
              const x1 = Math.min(left + width, u.valToPos(sel.to / 1000, "x", true));
              if (x1 > x0 - 2) {
                ctx.save();
                ctx.fillStyle = cssVar("--select");
                ctx.fillRect(x0 - 1, top, Math.max(2, x1 - x0 + 2), height);
                ctx.restore();
              }
            }
            for (const th of propsRef.current.thresholds ?? []) {
              const y = u.valToPos(th.value, "y", true);
              if (y < top || y > top + height) continue;
              ctx.save();
              ctx.strokeStyle = cssVar(th.color ?? "--critical");
              ctx.setLineDash([4, 4]);
              ctx.lineWidth = 1 * devicePixelRatio;
              ctx.beginPath();
              ctx.moveTo(left, y);
              ctx.lineTo(left + width, y);
              ctx.stroke();
              ctx.setLineDash([]);
              ctx.fillStyle = cssVar("--muted");
              ctx.font = `${11 * devicePixelRatio}px Inter, system-ui, sans-serif`;
              ctx.textAlign = "right";
              ctx.fillText(th.label, left + width - 4 * devicePixelRatio, y - 4 * devicePixelRatio);
              ctx.restore();
            }
          },
        ],
        setSelect: [
          (u) => {
            const s = u.select;
            if (s.width > 4 && propsRef.current.onSelect) {
              const from = u.posToVal(s.left, "x") * 1000;
              const to = u.posToVal(s.left + s.width, "x") * 1000;
              propsRef.current.onSelect({ from, to });
            }
            u.setSelect({ left: 0, top: 0, width: 0, height: 0 }, false);
          },
        ],
      },
    };

    const u = new uPlot(opts, built?.data ?? [[], ...series.map(() => [])], el);
    plot.current = u;

    // Click (without dragging) selects the clicked moment.
    let downX = 0;
    const onDown = (e: MouseEvent) => (downX = e.clientX);
    const onUp = (e: MouseEvent) => {
      if (Math.abs(e.clientX - downX) > 4 || !propsRef.current.onSelect) return;
      const x = (e.clientX - u.over.getBoundingClientRect().left) / scaleRef.current;
      const idx = u.valToIdx(u.posToVal(x, "x"));
      if (idx == null || u.data[0][idx] == null) return;
      const t = (u.data[0][idx] as number) * 1000;
      const res = (propsRef.current.history?.resolution ?? 1) * 1000;
      propsRef.current.onSelect({ from: t - res / 2, to: t + res / 2 });
    };
    u.over.addEventListener("mousedown", onDown);
    u.over.addEventListener("mouseup", onUp);

    const resize = () => {
      if (el.clientWidth <= 0) return;
      let h = propsRef.current.height ?? 200;
      if (propsRef.current.fill) {
        const legend = (u.root.querySelector(".u-legend") as HTMLElement | null)?.offsetHeight ?? 0;
        h = Math.max(60, el.clientHeight - legend - 4);
      }
      u.setSize({ width: el.clientWidth, height: h });
    };
    resize();
    const ro = new ResizeObserver(resize);
    ro.observe(el);
    return () => {
      ro.disconnect();
      u.destroy();
      plot.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [defsKey, p.theme, p.stacked, p.height, p.fill]);

  useEffect(() => {
    if (plot.current && built) plot.current.setData(built.data);
  }, [built]);

  useEffect(() => {
    plot.current?.redraw(false);
  }, [p.selection]);

  return (
    <section className={`card chart-card ${p.fill ? "fill" : ""}`}>
      <header className="card-head">
        <div>
          <h3 title={p.hint}>{p.title}</h3>
          {p.hint && !p.fill && <p className="card-hint">{p.hint}</p>}
        </div>
        {p.headline && <div className="card-headline">{p.headline}</div>}
      </header>
      <div ref={wrap} className="chart" />
    </section>
  );
}
