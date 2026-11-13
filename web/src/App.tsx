import { useCallback, useEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { api, AuthError, setToken, type BreakdownData, type History, type Info, type Live, type Spike } from "./api";
import Analysis, { rangeTitle } from "./components/Analysis";
import CpuCores from "./components/CpuCores";
import Kpi, { type Status } from "./components/Kpi";
import Spikes from "./components/Spikes";
import TimeChart, { type Range, type SeriesDef } from "./components/TimeChart";
import MonitorGrid, { type GroupDef } from "./components/MonitorGrid";
import World, { Dimensions, EntityCounts, Players } from "./components/World";
import { dec1, duration, int, mb, ms, pct } from "./format";
import { diagnose, GROUPS, SECTION_KEYS } from "./sections";
import { useTheme } from "./theme";
import { ScaleContext } from "./scale";

const RANGES = [
  { label: "5 Min", seconds: 300 },
  { label: "15 Min", seconds: 900 },
  { label: "1 Std", seconds: 3600 },
  { label: "6 Std", seconds: 6 * 3600 },
  { label: "24 Std", seconds: 24 * 3600 },
  { label: "7 Tage", seconds: 7 * 24 * 3600 },
];

const LIVE_WINDOW_MS = 15_000;

type Selection = { kind: "range"; range: Range } | { kind: "spike"; spike: Spike } | null;

// ---- chart series definitions (stable references so charts are not re-created) ----
const sum = (keys: string[]) => (s: Record<string, number[]>, i: number) =>
  keys.reduce((a, k) => a + (s["s_" + k]?.[i] ?? 0), 0);

const SECTION_SERIES: SeriesDef[] = GROUPS.map((g) => ({
  key: "g_" + g.key,
  label: g.label,
  color: g.color,
  compute: sum(g.sections),
}));
const TPS_SERIES: SeriesDef[] = [{ key: "tps", label: "TPS", color: "--c1" }];
const MSPT_SERIES: SeriesDef[] = [
  { key: "mspt", label: "Durchschnitt", color: "--c1" },
  { key: "msptMax", label: "Maximum", color: "--c2" },
  { key: "chunkWait", label: "Warten auf Chunks", color: "--c3", dash: true },
];
const CPU_SERIES: SeriesDef[] = [
  { key: "cpuProcess", label: "Server-Prozess", color: "--c1" },
  { key: "cpuSystem", label: "System gesamt", color: "--c2" },
];
const RAM_SERIES: SeriesDef[] = [
  { key: "heapUsed", label: "Belegt", color: "--c1" },
  { key: "heapCommitted", label: "Reserviert", color: "--c2" },
  { key: "heapMax", label: "Maximum (-Xmx)", color: "--c3", dash: true },
];
const MAIN_SERIES: SeriesDef[] = [
  { key: "mainThreadCpu", label: "Main-Thread CPU", color: "--c1" },
  { key: "tickLoad", label: "Tick-Auslastung", color: "--c2" },
  { key: "cpuCoreMax", label: "Vollster Kern", color: "--c3", dash: true },
];
const GC_SERIES: SeriesDef[] = [{ key: "gcTime", label: "GC-Zeit", color: "--c7" }];
const CHUNK_SERIES: SeriesDef[] = [
  { key: "chunks", label: "Geladen", color: "--c1" },
  { key: "chunksTicking", label: "Simuliert", color: "--c2" },
  { key: "chunksView", label: "Max. Sicht Spieler", color: "--c1", dash: true },
  { key: "chunksSim", label: "Max. Sim. Spieler", color: "--c2", dash: true },
];
const CHUNK_RATE_SERIES: SeriesDef[] = [
  { key: "chunkLoads", label: "Geladen / s", color: "--c1" },
  { key: "chunkGens", label: "Neu generiert / s", color: "--c2" },
];
const ENTITY_SERIES: SeriesDef[] = [
  { key: "e_monster", label: "Monster", color: "--c1" },
  { key: "e_animal", label: "Tiere", color: "--c2" },
  { key: "e_villager", label: "Villager", color: "--c3" },
  { key: "e_water", label: "Wasser-Mobs", color: "--c4" },
  { key: "e_ambient", label: "Fledermäuse", color: "--c5" },
  { key: "e_item", label: "Items", color: "--c6" },
  { key: "e_other", label: "Sonstige", color: "--c7" },
];
const PLAYER_SERIES: SeriesDef[] = [{ key: "players", label: "Spieler", color: "--c1" }];
const BE_SERIES: SeriesDef[] = [{ key: "blockEntities", label: "Tickende Block Entities", color: "--c3" }];

const fmtMs = (v: number) => (v >= 10 ? v.toFixed(0) : v.toFixed(1)) + " ms";
const fmtInt = (v: number) => int(v);
const fmtPct = (v: number) => v.toFixed(0) + " %";
const fmtTps = (v: number) => v.toFixed(1);
const fmtMsPerS = (v: number) => v.toFixed(0) + " ms/s";
const fmtRate = (v: number) => (v >= 10 ? v.toFixed(0) : v.toFixed(1));

function readStored(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function writeStored(key: string, value: string) {
  try {
    localStorage.setItem(key, value);
  } catch {
    /* storage unavailable */
  }
}

function appendHistory(prev: History | null, next: History, rangeSeconds: number): History {
  if (!prev || prev.resolution !== next.resolution) return next;
  if (!next.t.length) return prev;
  const cutoff = Date.now() - rangeSeconds * 1000;
  let start = 0;
  while (start < prev.t.length && prev.t[start] < cutoff) start++;
  const series: Record<string, number[]> = {};
  for (const k of Object.keys(next.series)) series[k] = (prev.series[k] ?? []).slice(start).concat(next.series[k]);
  const cores = (prev.cores ?? []).slice(start).concat(next.cores ?? []);
  return { resolution: next.resolution, t: prev.t.slice(start).concat(next.t), series, cores };
}

export default function App() {
  const [theme, setTheme] = useTheme();
  const [info, setInfo] = useState<Info | null>(null);
  const [live, setLive] = useState<Live | null>(null);
  const [history, setHistory] = useState<History | null>(null);
  const [spikes, setSpikes] = useState<Spike[]>([]);
  const [breakdown, setBreakdown] = useState<BreakdownData | null>(null);
  const [range, setRange] = useState(() => {
    try {
      return Number(localStorage.getItem("fp-range")) || 900;
    } catch {
      return 900;
    }
  });
  const [selection, setSelection] = useState<Selection>(null);
  const [mode, setMode] = useState<"monitor" | "details">(() => (readStored("fp-mode") === "details" ? "details" : "monitor"));
  const [scale, setScale] = useState(() => {
    const s = Number(readStored("fp-scale"));
    return s >= 0.5 && s <= 1.5 ? s : 1;
  });
  const pickMode = (m: "monitor" | "details") => {
    setMode(m);
    writeStored("fp-mode", m);
  };
  const pickScale = (s: number) => {
    const clamped = Math.round(Math.min(1.5, Math.max(0.5, s)) * 100) / 100;
    setScale(clamped);
    writeStored("fp-scale", String(clamped));
  };
  const [needToken, setNeedToken] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [now, setNow] = useState(Date.now());
  const historyRef = useRef<History | null>(null);
  historyRef.current = history;

  const handleError = useCallback((e: unknown) => {
    if (e instanceof AuthError) setNeedToken(true);
    else setError(String(e instanceof Error ? e.message : e));
  }, []);

  // info
  useEffect(() => {
    if (needToken) return;
    const load = () => api.info().then(setInfo).catch(handleError);
    load();
    const id = setInterval(load, 60_000);
    return () => clearInterval(id);
  }, [needToken, handleError]);

  // live values + clock
  useEffect(() => {
    if (needToken) return;
    const load = () =>
      api
        .live()
        .then((l) => {
          setLive(l);
          setError(null);
        })
        .catch(handleError);
    load();
    const id = setInterval(() => {
      load();
      setNow(Date.now());
    }, 1000);
    return () => clearInterval(id);
  }, [needToken, handleError]);

  // history: incremental per second for <= 1h, full reload per 30 s for longer ranges
  useEffect(() => {
    if (needToken) return;
    let cancelled = false;
    setHistory(null);
    const perSecond = range <= 3600;
    api
      .history(range)
      .then((h) => !cancelled && setHistory(h))
      .catch(handleError);
    const id = setInterval(
      () => {
        const prev = historyRef.current;
        const since = perSecond && prev?.t.length ? prev.t[prev.t.length - 1] : 0;
        api
          .history(range, since)
          .then((h) => {
            if (cancelled) return;
            setHistory((p) => (perSecond ? appendHistory(p, h, range) : h));
          })
          .catch(handleError);
      },
      perSecond ? 1000 : 30_000,
    );
    return () => {
      cancelled = true;
      clearInterval(id);
    };
  }, [range, needToken, handleError]);

  // spikes
  useEffect(() => {
    if (needToken) return;
    const load = () => api.spikes(100).then(setSpikes).catch(handleError);
    load();
    const id = setInterval(load, 5000);
    return () => clearInterval(id);
  }, [needToken, handleError]);

  // breakdown for the selected range, or the last seconds when live
  useEffect(() => {
    if (needToken) return;
    if (selection?.kind === "spike") {
      setBreakdown(selection.spike.breakdown);
      return;
    }
    if (selection?.kind === "range") {
      const res = (history?.resolution ?? 1) * 1000;
      api
        .breakdown(selection.range.from - res / 2, selection.range.to + res / 2)
        .then(setBreakdown)
        .catch(handleError);
      return;
    }
    const load = () => api.breakdown(Date.now() - LIVE_WINDOW_MS, Date.now()).then(setBreakdown).catch(handleError);
    load();
    const id = setInterval(load, 2000);
    return () => clearInterval(id);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [selection, needToken, handleError]);

  const pickRange = (seconds: number) => {
    setRange(seconds);
    setSelection(null);
    try {
      localStorage.setItem("fp-range", String(seconds));
    } catch {
      /* ignore */
    }
  };

  // ---- analysis numbers for the current selection ----
  const analysis = useMemo(() => {
    const sections: Record<string, number> = {};
    let mspt = 0;
    let chunkWait = 0;
    let gc = 0;
    let mainCpu = 0;
    let title = "Live: Durchschnitt der letzten 15 Sekunden";
    if (selection?.kind === "spike") {
      Object.assign(sections, selection.spike.sections);
      mspt = selection.spike.ms;
      chunkWait = selection.spike.chunkWait;
      title = rangeTitle(selection.spike.t, selection.spike.t, selection.spike.ms);
    } else if (history && history.t.length) {
      const from = selection ? selection.range.from : Date.now() - LIVE_WINDOW_MS;
      const to = selection ? selection.range.to : Date.now() + 1000;
      const res = history.resolution * 1000;
      let n = 0;
      for (let i = 0; i < history.t.length; i++) {
        const t = history.t[i];
        if (t < from - res / 2 || t > to + res / 2) continue;
        n++;
        for (const k of SECTION_KEYS) sections[k] = (sections[k] ?? 0) + (history.series["s_" + k]?.[i] ?? 0);
        mspt += history.series.mspt?.[i] ?? 0;
        chunkWait += history.series.chunkWait?.[i] ?? 0;
        gc += history.series.gcTime?.[i] ?? 0;
        mainCpu += history.series.mainThreadCpu?.[i] ?? 0;
      }
      if (n > 0) {
        for (const k of SECTION_KEYS) sections[k] /= n;
        mspt /= n;
        chunkWait /= n;
        gc /= n;
        mainCpu /= n;
      }
      if (selection) title = rangeTitle(selection.range.from, selection.range.to);
    }
    const budget = 1000 / (info?.tickRate ?? 20);
    const diagnosis = diagnose(sections, mspt, chunkWait, budget, breakdown ?? undefined, gc, selection?.kind === "spike" ? undefined : mainCpu);
    return { sections, mspt, chunkWait, title, diagnosis };
  }, [selection, history, info, breakdown]);

  if (needToken) return <TokenPrompt onSubmit={(t) => (setToken(t), setNeedToken(false))} />;

  const v = live?.values;
  const tickRate = info?.tickRate ?? 20;
  const budget = 1000 / tickRate;
  const stale = live?.t ? now - live.t > 5000 : false;
  const chartSelection: Range | null =
    selection?.kind === "range"
      ? selection.range
      : selection?.kind === "spike"
        ? { from: selection.spike.t - 500, to: selection.spike.t + 500 }
        : null;
  const onSelect = (r: Range) => setSelection({ kind: "range", range: r });
  const common = { history, theme, selection: chartSelection, onSelect };

  const tps = v?.tps;
  const tpsStatus: Status = tps == null ? undefined : tps >= tickRate - 0.5 ? "good" : tps >= tickRate * 0.75 ? "warning" : "critical";
  const msptStatus: Status = v == null ? undefined : v.mspt < budget * 0.7 ? "good" : v.mspt < budget ? "warning" : "critical";
  const heapShare = v ? v.heapUsed / Math.max(1, v.heapMax) : 0;
  const ramStatus: Status = v == null ? undefined : heapShare < 0.75 ? "good" : heapShare < 0.9 ? "warning" : "critical";
  const cpuStatus: Status = v == null ? undefined : v.cpuProcess < 70 ? "good" : v.cpuProcess < 90 ? "warning" : "critical";
  const mainStatus: Status = v == null ? undefined : v.mainThreadCpu < 70 ? "good" : v.mainThreadCpu < 90 ? "warning" : "critical";
  const paused = (v?.paused ?? 0) > 0;
  const monitor = mode === "monitor";

  const tickChart = (fill: boolean) => (
    <TimeChart
      {...common}
      fill={fill}
      title="Tick-Zeit nach Bereich"
      hint="Gestapelt = gesamte MSPT. Klick auf einen Zeitpunkt oder Bereich ziehen, um ihn aufzuschlüsseln."
      series={SECTION_SERIES}
      stacked
      height={280}
      clipOutliers
      format={fmtMs}
      thresholds={[{ value: budget, label: `${budget} ms Budget (${tickRate} TPS)` }]}
    />
  );
  const analysisPanel = (compact: boolean) => (
    <Analysis
      info={info}
      title={analysis.title}
      sections={analysis.sections}
      mspt={analysis.mspt}
      chunkWait={analysis.chunkWait}
      breakdown={breakdown}
      diagnosis={analysis.diagnosis}
      isLive={!selection}
      onReset={() => setSelection(null)}
      compact={compact}
    />
  );
  const chunkHint = `Geladen vs. wirklich simuliert, gestrichelt: Maximum durch Spieler (Sicht ${info?.viewDistance ?? "?"} / Simulation ${info?.simulationDistance ?? "?"} Chunks)`;
  const pickSpike = (s: Spike) => {
    setSelection({ kind: "spike", spike: s });
    if (!monitor) window.scrollTo({ top: 0, behavior: "smooth" });
  };

  const chart = (fill: boolean, id: string) => {
    switch (id) {
      case "tps": return <TimeChart {...common} fill={fill} title="TPS" series={TPS_SERIES} format={fmtTps} yMin={0} yMax={tickRate + 1} headline={dec1(tps)} />;
      case "mspt": return <TimeChart {...common} fill={fill} title="MSPT" hint="Millisekunden pro Tick" series={MSPT_SERIES} clipOutliers format={fmtMs} thresholds={[{ value: budget, label: `${budget} ms` }]} headline={ms(v?.mspt)} />;
      case "cpu": return <TimeChart {...common} fill={fill} title="CPU gesamt" series={CPU_SERIES} format={fmtPct} yMin={0} yMax={100} headline={pct(v?.cpuProcess)} />;
      case "main": return <TimeChart {...common} fill={fill} title="Main-Thread" hint="CPU-Zeit des Server-Threads vs. Anteil der Zeit im Tick (% eines Kerns)" series={MAIN_SERIES} format={fmtPct} yMin={0} yMax={100} headline={pct(v?.mainThreadCpu)} />;
      case "ram": return <TimeChart {...common} fill={fill} title="Arbeitsspeicher" series={RAM_SERIES} format={mb} yMin={0} headline={mb(v?.heapUsed)} />;
      case "gc": return <TimeChart {...common} fill={fill} title="Garbage Collection" hint="Pausenzeit pro Sekunde" series={GC_SERIES} format={fmtMsPerS} yMin={0} headline={`${int(v?.gcTime)} ms/s`} />;
      case "chunks": return <TimeChart {...common} fill={fill} title="Chunks" hint={chunkHint} series={CHUNK_SERIES} format={fmtInt} yMin={0} headline={`${int(v?.chunks)} / ${int(v?.chunksTicking)}`} />;
      case "chunkRate": return <TimeChart {...common} fill={fill} title="Chunk-Laden" hint="Chunks pro Sekunde" series={CHUNK_RATE_SERIES} format={fmtRate} yMin={0} headline={`${dec1(v?.chunkLoads)}/s`} />;
      case "entities": return <TimeChart {...common} fill={fill} title="Entities" hint="Nach Kategorie, gestapelt" series={ENTITY_SERIES} stacked format={fmtInt} yMin={0} headline={int(v?.entities)} />;
      case "blockEntities": return <TimeChart {...common} fill={fill} title="Block Entities" series={BE_SERIES} format={fmtInt} yMin={0} headline={int(v?.blockEntities)} />;
      case "players": return <TimeChart {...common} fill={fill} title="Spieler" series={PLAYER_SERIES} format={fmtInt} yMin={0} headline={int(v?.players)} />;
    }
    return null;
  };

  // Monitor mode: panels grouped by topic, most important first within each group.
  // band = horizontal strip; groups in the same band sit side by side.
  const groups: GroupDef[] = [
    {
      id: "tick",
      label: "Tick-Performance",
      band: 0,
      panels: [
        { id: "tick", span: 2, render: () => tickChart(true) },
        { id: "analysis", span: 2, render: () => analysisPanel(true) },
        { id: "mspt", span: 1, render: () => chart(true, "mspt") },
        { id: "tps", span: 1, render: () => chart(true, "tps") },
        { id: "spikes", span: 1, render: () => <Spikes fill info={info} spikes={spikes} selected={selection?.kind === "spike" ? selection.spike.t : null} onPick={pickSpike} /> },
      ],
    },
    {
      id: "cpu",
      label: "CPU",
      band: 1,
      panels: [
        { id: "main", span: 1, render: () => chart(true, "main") },
        { id: "cores", span: 2, render: () => <CpuCores fill history={history} live={live} theme={theme} selection={chartSelection} onSelect={onSelect} /> },
        { id: "cpu", span: 1, render: () => chart(true, "cpu") },
      ],
    },
    {
      id: "memory",
      label: "Speicher",
      band: 1,
      panels: [
        { id: "ram", span: 1, render: () => chart(true, "ram") },
        { id: "gc", span: 1, render: () => chart(true, "gc") },
      ],
    },
    {
      id: "world",
      label: "Welt",
      band: 2,
      panels: [
        { id: "chunks", span: 1, render: () => chart(true, "chunks") },
        { id: "entities", span: 1, render: () => chart(true, "entities") },
        { id: "dims", span: 2, render: () => <Dimensions fill live={live} /> },
        { id: "chunkRate", span: 1, render: () => chart(true, "chunkRate") },
        { id: "blockEntities", span: 1, render: () => chart(true, "blockEntities") },
        { id: "entityCounts", span: 1, render: () => <EntityCounts fill live={live} /> },
        { id: "players", span: 1, render: () => chart(true, "players") },
        ...((live?.players?.length ?? 0) > 0 ? [{ id: "playerList", span: 1, render: () => <Players fill live={live} /> }] : []),
      ],
    },
  ];

  const kpis = (
    <section className={`kpis ${monitor ? "compact" : ""}`}>
      <Kpi label="TPS" value={dec1(tps)} status={tpsStatus} sub={`Ziel ${tickRate}`} meter={tps != null ? tps / tickRate : undefined} />
      <Kpi label="MSPT" value={ms(v?.mspt)} status={msptStatus} sub={<>max {ms(v?.msptMax)} · Budget {budget} ms</>} meter={v ? v.mspt / budget : undefined} />
      <Kpi label="Main-Thread" value={pct(v?.mainThreadCpu)} status={mainStatus} sub={<>eines Kerns · im Tick {pct(v?.tickLoad)}</>} meter={v ? v.mainThreadCpu / 100 : undefined} title="CPU-Zeit des Server-Threads. Nahe 100 % = der Main-Thread ist das Limit, mehr Kerne helfen dann nicht." />
      <Kpi label="CPU gesamt" value={pct(v?.cpuProcess)} status={cpuStatus} sub={<>System {pct(v?.cpuSystem)} · vollster Kern {pct(v?.cpuCoreMax)}</>} meter={v ? v.cpuProcess / 100 : undefined} />
      <Kpi label="RAM" value={mb(v?.heapUsed)} status={ramStatus} sub={`von ${mb(v?.heapMax)} · GC ${int(v?.gcTime)} ms/s`} meter={v ? heapShare : undefined} />
      <Kpi label="Spieler" value={int(v?.players)} sub={info ? `max ${info.maxPlayers}` : undefined} />
      <Kpi label="Chunks geladen" value={int(v?.chunks)} sub={<>Spieler-Sicht max {int(v?.chunksView)} · {dec1(v?.chunkGens)} neu/s</>} title={`Im Speicher geladene Chunks. Sichtweite ${info?.viewDistance ?? "?"}`} />
      <Kpi label="Chunks simuliert" value={int(v?.chunksTicking)} sub={<>Spieler-Sim. max {int(v?.chunksSim)} · Forceload {int(v?.chunksForced)}</>} title={`Chunks, die wirklich ticken (Entities, Redstone, Wachstum). Simulationsdistanz ${info?.simulationDistance ?? "?"}`} />
      <Kpi label="Entities" value={int(v?.entities)} sub={<>{int(v?.e_monster)} Monster · {int(v?.e_item)} Items</>} />
      <Kpi label="Block Entities" value={int(v?.blockEntities)} sub="tickend" />
    </section>
  );

  const banners = (
    <>
      {paused && !stale && (
        <div className="banner info" role="status">
          <strong>⏸ Server pausiert</strong>
          <span>Keine Spieler online, die Welt tickt nicht (pause-when-empty-seconds={info?.pauseWhenEmptySeconds ?? 60}). Werte sind deshalb nahe 0.</span>
        </div>
      )}
      {(stale || error) && (
        <div className="banner" role="alert">
          <strong>■ {stale ? `Keine neuen Daten seit ${duration(now - (live?.t ?? now))}` : "Verbindung fehlgeschlagen"}</strong>
          <span>{stale ? "Der Server-Tick hängt oder der Server ist offline." : error}</span>
        </div>
      )}
    </>
  );

  return (
    <div className={`shell ${monitor ? "monitor" : ""}`}>
      <header className="topbar">
        <div className="brand">
          <span className={`pulse ${stale ? "pulse-stale" : ""}`} aria-hidden />
          <div>
            <h1>{info?.name || "Minecraft Server"}</h1>
            <p className="muted small">
              {info ? `Minecraft ${info.minecraftVersion} · Uptime ${duration(now - info.startedAt)} · ${info.cores} Kerne` : "Verbinde …"}
              {selection && (
                <>
                  {" · "}
                  <button className="link" onClick={() => setSelection(null)}>
                    Auswahl aufheben
                  </button>
                </>
              )}
            </p>
          </div>
        </div>
        <div className="controls">
          <div className="segmented" role="tablist" aria-label="Zeitraum">
            {RANGES.filter((r) => !info || r.seconds <= Math.max(3600, info.historyHours * 3600)).map((r) => (
              <button key={r.seconds} role="tab" aria-selected={range === r.seconds} className={range === r.seconds ? "active" : ""} onClick={() => pickRange(r.seconds)}>
                {r.label}
              </button>
            ))}
          </div>
          <div className="segmented" role="tablist" aria-label="Ansicht">
            <button role="tab" aria-selected={monitor} className={monitor ? "active" : ""} onClick={() => pickMode("monitor")} title="Alles auf einen Bildschirm, ohne Scrollen">
              Monitor
            </button>
            <button role="tab" aria-selected={!monitor} className={!monitor ? "active" : ""} onClick={() => pickMode("details")} title="Alle Ansichten untereinander, mit Erklärungen">
              Details
            </button>
          </div>
          <div className="scale" title="Größe der Widgets. Kleiner = mehr passt auf den Bildschirm.">
            <button className="btn icon" onClick={() => pickScale(scale - 0.1)} disabled={scale <= 0.5} aria-label="Kleiner">
              −
            </button>
            <input
              type="range"
              min={50}
              max={150}
              step={5}
              value={Math.round(scale * 100)}
              onChange={(e) => pickScale(Number(e.target.value) / 100)}
              aria-label="Größe der Widgets"
            />
            <button className="btn icon" onClick={() => pickScale(scale + 0.1)} disabled={scale >= 1.5} aria-label="Größer">
              +
            </button>
            <button className="scale-value" onClick={() => pickScale(1)} title="Auf 100 % zurücksetzen">
              {Math.round(scale * 100)} %
            </button>
          </div>
          <button className="btn icon" title="Hell/Dunkel" onClick={() => setTheme(theme === "dark" ? "light" : "dark")}>
            {theme === "dark" ? "☀" : "☾"}
          </button>
        </div>
      </header>

      <ScaledContent scale={scale} fillHeight={monitor}>
      {banners}
      {kpis}

      {monitor ? (
        <MonitorGrid groups={groups} />
      ) : (
        <>
          {analysisPanel(false)}
          {tickChart(false)}
          <CpuCores history={history} live={live} theme={theme} selection={chartSelection} onSelect={onSelect} />
          <div className="grid-charts">
            {["tps", "mspt", "main", "cpu", "ram", "gc", "chunks", "chunkRate", "entities", "blockEntities", "players"].map((id) => (
              <div key={id}>{chart(false, id)}</div>
            ))}
          </div>
          <Spikes info={info} spikes={spikes} selected={selection?.kind === "spike" ? selection.spike.t : null} onPick={pickSpike} />
          <World live={live} />
          <footer className="footer muted small">
            Fabric Profiler {info?.modVersion} · Auflösung {history?.resolution === 60 ? "1 Minute" : "1 Sekunde"} ·{" "}
            Für Details auf Methoden-Ebene: <code>/spark profiler --only-ticks-over {Math.round(budget)}</code>
          </footer>
        </>
      )}
      </ScaledContent>
    </div>
  );
}

/**
 * Everything below the top bar. Only this part is scaled; the bar stays put so its controls
 * never move under the cursor. In monitor mode it fills exactly the space left on screen.
 */
function ScaledContent({ scale, fillHeight, children }: { scale: number; fillHeight: boolean; children: ReactNode }) {
  const outer = useRef<HTMLDivElement>(null);
  const [h, setH] = useState(0);
  useEffect(() => {
    const el = outer.current;
    if (!el || !fillHeight) return;
    const update = () => setH(el.clientHeight);
    const ro = new ResizeObserver(update);
    ro.observe(el);
    update();
    return () => ro.disconnect();
  }, [fillHeight]);
  return (
    <div ref={outer} className="content-outer">
      <div className={`app ${fillHeight ? "monitor" : ""}`} style={{ zoom: scale, height: fillHeight && h ? h / scale : undefined }}>
        <ScaleContext.Provider value={scale}>{children}</ScaleContext.Provider>
      </div>
    </div>
  );
}

function TokenPrompt({ onSubmit }: { onSubmit: (t: string) => void }) {
  const [value, setValue] = useState("");
  return (
    <div className="token">
      <form
        className="card token-card"
        onSubmit={(e) => {
          e.preventDefault();
          onSubmit(value.trim());
        }}
      >
        <h2>Zugriffs-Token</h2>
        <p className="muted">Dieses Dashboard ist geschützt. Das Token steht in config/fabric-profiler.properties (access-token).</p>
        <input autoFocus type="password" value={value} onChange={(e) => setValue(e.target.value)} placeholder="Token" aria-label="Token" />
        <button className="btn primary" type="submit">
          Öffnen
        </button>
      </form>
    </div>
  );
}
