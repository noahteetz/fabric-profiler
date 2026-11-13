import type { BreakdownData, Info } from "../api";
import { clock, ms, dec1, int, shortId } from "../format";
import { SECTION_GROUP, SECTION_KEYS, type Diagnosis } from "../sections";

interface Props {
  info: Info | null;
  title: string;
  sections: Record<string, number>;
  mspt: number;
  chunkWait: number;
  breakdown: BreakdownData | null;
  diagnosis: Diagnosis;
  isLive: boolean;
  onReset: () => void;
  compact?: boolean;
}

/** Where the tick time goes for the selected moment/range: diagnosis, section bars, top types. */
export default function Analysis(p: Props) {
  const labels = Object.fromEntries((p.info?.sections ?? []).map((s) => [s.key, s.label]));
  const d = p.diagnosis;
  const total = Math.max(0.0001, SECTION_KEYS.reduce((a, k) => a + (p.sections[k] ?? 0), 0));
  const rows = SECTION_KEYS.map((k) => ({ key: k, v: p.sections[k] ?? 0 }))
    .sort((a, b) => b.v - a.v)
    .slice(0, p.compact ? 9 : SECTION_KEYS.length);
  const max = Math.max(0.0001, rows[0]?.v ?? 0);
  const blockEntityTable = (
    <>
      <h4 style={p.compact ? { marginTop: 8 } : undefined}>Block Entities nach Tick-Zeit</h4>
      <TypeTable
        empty="Keine tickenden Block Entities"
        rows={(p.breakdown?.blockEntities ?? []).slice(0, p.compact ? 4 : 12).map((e) => ({ id: e.id, count: e.count, ms: e.ms }))}
      />
    </>
  );

  return (
    <section className={`card analysis ${p.compact ? "fill compact" : ""}`}>
      <header className="card-head">
        <div>
          <h3>Wo geht die Tick-Zeit hin?</h3>
          <p className="card-hint">{p.title}</p>
        </div>
        {!p.isLive && (
          <button className="btn" onClick={p.onReset}>
            Zurück zu live
          </button>
        )}
      </header>

      <div className={`verdict verdict-${d.level}`} role="status">
        <span className="verdict-icon" aria-hidden>
          {d.level === "good" ? "●" : d.level === "warning" ? "▲" : "■"}
        </span>
        <span className="verdict-main">
          <strong>{labels[d.topSection] ?? d.topSection}</strong> {Math.round(d.topShare * 100)} %
        </span>
        {d.topType && (
          <span className="verdict-type" title={d.topType.id}>
            <span className="muted">Top:</span> <strong>{shortId(d.topType.id)}</strong> {ms(d.topType.ms)}
            {d.topType.aiMs != null && d.topType.aiMs > 0.01 && <span className="muted"> (AI {ms(d.topType.aiMs)})</span>}
            <span className="muted"> · {int(d.topType.count)}×</span>
          </span>
        )}
        {d.flags.map((f) => (
          <span key={f} className="tag">{f}</span>
        ))}
      </div>

      <div className="analysis-grid">
        <div>
          <h4>
            Bereiche <span className="muted">· {ms(p.mspt)} pro Tick</span>
          </h4>
          <ul className="bars">
            {rows.map((r) => (
              <li key={r.key} className={r.v < 0.005 ? "faint" : ""}>
                <span className="bar-label">
                  <i className="swatch" style={{ background: `var(${SECTION_GROUP[r.key]?.color ?? "--c-other"})` }} />
                  {labels[r.key] ?? r.key}
                </span>
                <span className="bar-track">
                  <span className="bar-fill" style={{ width: `${(r.v / max) * 100}%`, background: `var(${SECTION_GROUP[r.key]?.color ?? "--c-other"})` }} />
                </span>
                <span className="bar-value">
                  {ms(r.v)} <span className="muted">{Math.round((r.v / total) * 100)} %</span>
                </span>
              </li>
            ))}
            {p.chunkWait > 0.01 && (
              <li className="note">
                <span className="bar-label">davon Warten auf Chunk-Laden</span>
                <span className="bar-track" />
                <span className="bar-value">{ms(p.chunkWait)}</span>
              </li>
            )}
          </ul>
        </div>

        <div>
          <h4>Entities nach Tick-Zeit</h4>
          <TypeTable
            empty="Keine tickenden Entities"
            rows={(p.breakdown?.entities ?? []).slice(0, p.compact ? 6 : 12).map((e) => ({
              id: e.id,
              count: e.count,
              ms: e.ms,
              extra: e.aiMs,
            }))}
            extraLabel="davon AI"
          />
          {p.compact && blockEntityTable}
        </div>

        {!p.compact && <div>{blockEntityTable}</div>}
      </div>
    </section>
  );
}

interface Row {
  id: string;
  count: number;
  ms: number;
  extra?: number;
}

function TypeTable({ rows, extraLabel, empty }: { rows: Row[]; extraLabel?: string; empty: string }) {
  if (!rows.length) return <p className="muted small">{empty}</p>;
  return (
    <table className="table">
      <thead>
        <tr>
          <th>Typ</th>
          <th className="num">Anzahl</th>
          <th className="num">ms/Tick</th>
          {extraLabel && <th className="num">{extraLabel}</th>}
          <th className="num" title="Mikrosekunden pro Instanz und Tick">µs/Stück</th>
        </tr>
      </thead>
      <tbody>
        {rows.map((r) => (
          <tr key={r.id}>
            <td title={r.id}>{shortId(r.id)}</td>
            <td className="num">{int(r.count)}</td>
            <td className="num">{r.ms.toFixed(3)}</td>
            {extraLabel && <td className="num">{(r.extra ?? 0).toFixed(3)}</td>}
            <td className="num">{dec1(r.count > 0 ? (r.ms * 1000) / r.count : 0)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

export function rangeTitle(from: number, to: number, spikeMs?: number): string {
  if (spikeMs != null) return `Lag-Spike um ${clock(from, true)}: ein einzelner Tick mit ${ms(spikeMs)}`;
  const len = (to - from) / 1000;
  if (len <= 2) return `Zeitpunkt ${clock((from + to) / 2, true)}`;
  return `Zeitraum ${clock(from, true)} – ${clock(to)} (${Math.round(len)} s)`;
}
