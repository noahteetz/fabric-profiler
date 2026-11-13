import type { Info, Spike } from "../api";
import { clock, ms, shortId } from "../format";
import { SECTION_GROUP, SECTION_KEYS } from "../sections";

interface Props {
  info: Info | null;
  spikes: Spike[];
  selected: number | null;
  onPick: (s: Spike) => void;
  fill?: boolean;
}

export default function Spikes({ info, spikes, selected, onPick, fill }: Props) {
  const labels = Object.fromEntries((info?.sections ?? []).map((s) => [s.key, s.label]));
  return (
    <section className={`card ${fill ? "fill" : ""}`}>
      <header className="card-head">
        <div>
          <h3>Lag-Spikes</h3>
          <p className="card-hint" hidden={fill}>
            Einzelne Ticks über {info?.spikeThresholdMs ?? 50} ms, mit genauer Aufschlüsselung. Anklicken für Details.
          </p>
        </div>
        <div className="card-headline">{spikes.length}</div>
      </header>
      {spikes.length === 0 ? (
        <p className="muted small">Noch keine Spikes. Sehr gut.</p>
      ) : (
        <div className="scroll">
          <table className="table clickable">
            <thead>
              <tr>
                <th>Zeit</th>
                <th className="num">Tick</th>
                <th>Hauptursache</th>
                <th>Top-Typ</th>
              </tr>
            </thead>
            <tbody>
              {spikes.map((s) => {
                let top = "other";
                for (const k of SECTION_KEYS) if ((s.sections[k] ?? 0) > (s.sections[top] ?? 0)) top = k;
                const share = (s.sections[top] ?? 0) / Math.max(0.001, s.ms);
                const topEnt = s.breakdown.entities[0];
                const topBe = s.breakdown.blockEntities[0];
                const topType =
                  topBe && (!topEnt || topBe.ms > topEnt.ms) ? topBe : topEnt;
                return (
                  <tr
                    key={s.t + "-" + s.ms}
                    className={selected === s.t ? "selected" : ""}
                    onClick={() => onPick(s)}
                    tabIndex={0}
                    onKeyDown={(e) => e.key === "Enter" && onPick(s)}
                  >
                    <td>{clock(s.t, true)}</td>
                    <td className="num strong">{ms(s.ms)}</td>
                    <td>
                      <i className="swatch" style={{ background: `var(${SECTION_GROUP[top]?.color ?? "--c-other"})` }} />
                      {labels[top] ?? top} <span className="muted">{Math.round(share * 100)} %</span>
                      {s.chunkWait > s.ms * 0.3 && <span className="tag">Chunk-Wait</span>}
                    </td>
                    <td className="muted">{topType ? `${shortId(topType.id)} (${ms(topType.ms)})` : "–"}</td>
                  </tr>
                );
              })}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
