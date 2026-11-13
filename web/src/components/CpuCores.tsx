import { useEffect, useRef, useState } from "react";
import type { History, Live } from "../api";
import { clock } from "../format";
import { cssVar, type Theme } from "../theme";
import type { Range } from "./TimeChart";
import { useScale } from "../scale";

const STEPS = [10, 25, 40, 55, 70, 85]; // bucket edges in percent -> 7 colors
const GUTTER = 58; // aligns with the y axis of the other charts

function bucket(v: number): number {
  let i = 0;
  while (i < STEPS.length && v >= STEPS[i]) i++;
  return i;
}

interface Props {
  history: History | null;
  live: Live | null;
  theme: Theme;
  selection: Range | null;
  onSelect: (r: Range) => void;
  fill?: boolean;
}

/**
 * Load of every CPU core over time as a heatmap (one row per core), plus the current
 * load per core and the threads that use the most CPU. A core stuck at 100 % shows up as a
 * solid dark/bright stripe, which a total CPU % never shows.
 */
export default function CpuCores({ history, live, theme, selection, onSelect, fill }: Props) {
  const wrap = useRef<HTMLDivElement>(null);
  const canvas = useRef<HTMLCanvasElement>(null);
  const [width, setWidth] = useState(600);
  const [avail, setAvail] = useState(200);
  const scale = useScale();
  const [tip, setTip] = useState<{ x: number; y: number; text: string } | null>(null);

  const cores = history?.cores ?? [];
  const coreCount = cores.reduce((m, c) => Math.max(m, c.length), 0) || live?.cores?.length || 0;
  const rowH = fill
    ? Math.max(3, Math.min(28, Math.floor((avail - 44) / Math.max(1, coreCount))))
    : coreCount > 32 ? 5 : coreCount > 16 ? 8 : 12;
  const height = Math.max(40, coreCount * rowH);

  useEffect(() => {
    const el = wrap.current;
    if (!el) return;
    const ro = new ResizeObserver(() => {
      setWidth(el.clientWidth);
      setAvail(el.clientHeight);
    });
    ro.observe(el);
    setWidth(el.clientWidth);
    setAvail(el.clientHeight);
    return () => ro.disconnect();
  }, []);

  const t = history?.t ?? [];
  const t0 = t[0] ?? 0;
  const t1 = t[t.length - 1] ?? 1;
  const plotW = Math.max(10, width - GUTTER);
  const xOf = (time: number) => GUTTER + ((time - t0) / Math.max(1, t1 - t0)) * plotW;

  useEffect(() => {
    const c = canvas.current;
    if (!c) return;
    const dpr = window.devicePixelRatio || 1;
    c.width = width * dpr;
    c.height = (height + 18) * dpr;
    const ctx = c.getContext("2d")!;
    ctx.scale(dpr, dpr);
    ctx.clearRect(0, 0, width, height + 18);
    const colors = Array.from({ length: 7 }, (_, i) => cssVar(`--heat-${i}`));
    const res = (history?.resolution ?? 1) * 1000;

    for (let i = 0; i < t.length; i++) {
      const row = cores[i];
      if (!row) continue;
      const x0 = xOf(t[i]);
      const next = i + 1 < t.length && t[i + 1] - t[i] <= res * 3.5 ? t[i + 1] : t[i] + res;
      const w = Math.max(1, xOf(next) - x0 + 0.5);
      for (let k = 0; k < row.length; k++) {
        ctx.fillStyle = colors[bucket(row[k])];
        ctx.fillRect(x0, k * rowH, w, rowH - (rowH > 6 ? 1 : 0));
      }
    }

    // core labels
    ctx.fillStyle = cssVar("--muted");
    ctx.font = "11px Inter, system-ui, sans-serif";
    ctx.textAlign = "right";
    ctx.textBaseline = "middle";
    const every = Math.ceil(12 / rowH);
    for (let k = 0; k < coreCount; k += every) ctx.fillText(`Kern ${k}`, GUTTER - 6, k * rowH + rowH / 2);

    // time labels
    ctx.textAlign = "center";
    ctx.textBaseline = "top";
    if (t.length > 1) {
      for (let j = 0; j <= 4; j++) {
        const time = t0 + ((t1 - t0) * j) / 4;
        ctx.textAlign = j === 0 ? "left" : j === 4 ? "right" : "center";
        ctx.fillText(clock(time, t1 - t0 > 2 * 86400_000).slice(0, t1 - t0 > 600_000 ? -3 : undefined), xOf(time), height + 4);
      }
    }

    if (selection) {
      const x0 = Math.max(GUTTER, xOf(selection.from));
      const x1 = Math.min(width, xOf(selection.to));
      ctx.strokeStyle = cssVar("--text");
      ctx.lineWidth = 1.5;
      ctx.strokeRect(x0, 0.75, Math.max(2, x1 - x0), height - 1.5);
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [history, width, height, theme, selection, coreCount]);

  const locate = (e: React.MouseEvent) => {
    const r = canvas.current!.getBoundingClientRect();
    const x = (e.clientX - r.left) / scale;
    const y = (e.clientY - r.top) / scale;
    if (x < GUTTER || y > height || !t.length) return null;
    const time = t0 + ((x - GUTTER) / plotW) * (t1 - t0);
    let idx = 0;
    while (idx < t.length - 1 && Math.abs(t[idx + 1] - time) < Math.abs(t[idx] - time)) idx++;
    const core = Math.floor(y / rowH);
    return { x, y, idx, core };
  };

  const liveCores = live?.cores ?? [];
  const threads = live?.threads ?? [];
  const busiest = liveCores.reduce((m, v) => Math.max(m, v), 0);

  return (
    <section className={`card ${fill ? "fill" : ""}`}>
      <header className="card-head">
        <div>
          <h3 title="Ein Kern dauerhaft am Anschlag bei moderater Gesamtlast = ein Thread ist das Limit, meist der Main-Thread.">CPU pro Kern</h3>
          <p className="card-hint" hidden={fill}>
            Ein Kern dauerhaft am Anschlag (heller/dunkler Streifen) bei moderater Gesamtlast = ein Thread ist das Limit, meist der Main-Thread.
          </p>
        </div>
        <div className="card-headline">max {Math.round(busiest)} %</div>
      </header>

      <div className={`cores-layout ${fill ? "compact" : ""}`}>
        <div ref={wrap} className="heatmap">
          {coreCount === 0 ? (
            <p className="muted small">Kerndaten werden gesammelt … (auf manchen Systemen nicht verfügbar)</p>
          ) : (
            <>
              <canvas
                ref={canvas}
                style={{ width, height: height + 18, display: "block", cursor: "crosshair" }}
                onMouseMove={(e) => {
                  const p = locate(e);
                  if (!p) return setTip(null);
                  const v = cores[p.idx]?.[p.core];
                  setTip({ x: p.x, y: p.y, text: `Kern ${p.core} · ${clock(t[p.idx])} · ${v == null ? "–" : Math.round(v) + " %"}` });
                }}
                onMouseLeave={() => setTip(null)}
                onClick={(e) => {
                  const p = locate(e);
                  if (!p) return;
                  const res = (history?.resolution ?? 1) * 1000;
                  onSelect({ from: t[p.idx] - res / 2, to: t[p.idx] + res / 2 });
                }}
                role="img"
                aria-label={`CPU-Auslastung von ${coreCount} Kernen über die Zeit`}
              />
              {tip && (
                <div className="tooltip" style={{ left: Math.min(tip.x + 12, width - 180), top: tip.y + 12 }}>
                  {tip.text}
                </div>
              )}
              <div className="heat-legend small muted">
                <span>0 %</span>
                {Array.from({ length: 7 }, (_, i) => (
                  <i key={i} style={{ background: `var(--heat-${i})` }} />
                ))}
                <span>100 %</span>
              </div>
            </>
          )}
        </div>

        <div className="cores-side">
          <h4>Jetzt</h4>
          <div className="core-bars" role="list">
            {liveCores.map((v, i) => (
              <div key={i} className="core-bar" role="listitem" title={`Kern ${i}: ${Math.round(v)} %`}>
                <span style={{ height: `${Math.max(2, v)}%`, background: `var(--heat-${Math.max(3, bucket(v))})` }} />
              </div>
            ))}
          </div>
          <h4 style={{ marginTop: 12 }}>Threads nach CPU</h4>
          {threads.length === 0 ? (
            <p className="muted small">–</p>
          ) : (
            <table className="table">
              <tbody>
                {threads.slice(0, fill ? 4 : 8).map((th) => (
                  <tr key={th.name}>
                    <td title={th.name}>{th.name === "Server thread" ? <strong>Server thread (Main)</strong> : th.name}</td>
                    <td className="num strong">{Math.round(th.cpu)} %</td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          {!fill && <p className="muted small">% eines Kerns. 100 % = Thread lastet einen Kern komplett aus.</p>}
        </div>
      </div>
    </section>
  );
}
