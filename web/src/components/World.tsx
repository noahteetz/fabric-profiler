import type { Live } from "../api";
import { int, ms, shortId } from "../format";

interface PanelProps {
  live: Live | null;
  fill?: boolean;
}

/** Per dimension: loaded vs. actually simulated chunks, and what the players need at most. */
export function Dimensions({ live, fill }: PanelProps) {
  const dims = live?.dimensions ?? [];
  return (
    <section className={`card ${fill ? "fill" : ""}`}>
      <header className="card-head">
        <div>
          <h3>Dimensionen</h3>
          <p className="card-hint" hidden={fill}>
            Geladen = im Speicher. Simuliert = tickt wirklich (Simulationsdistanz + Forceload). „Max.“ = was die Spieler höchstens bräuchten.
          </p>
        </div>
      </header>
      <div className="scroll-x scroll">
        <table className="table">
          <thead>
            <tr>
              <th>Dimension</th>
              <th className="num">ms/Tick</th>
              <th className="num">Geladen</th>
              <th className="num">Simuliert</th>
              <th className="num" title="Maximal durch Sichtweite der Spieler">Max. Sicht</th>
              <th className="num" title="Maximal durch Simulationsdistanz der Spieler">Max. Sim.</th>
              <th className="num">Forceload</th>
              <th className="num">Entities</th>
              <th className="num">Block Ent.</th>
              <th className="num">Spieler</th>
            </tr>
          </thead>
          <tbody>
            {dims.map((d) => {
              const extraLoaded = d.chunks - d.chunksView;
              const extraSim = d.chunksTicking - d.chunksSim;
              return (
                <tr key={d.id}>
                  <td>{shortId(d.id)}</td>
                  <td className="num">{ms(d.ms)}</td>
                  <td className="num strong">
                    {int(d.chunks)}
                    {extraLoaded > 50 && d.chunksView > 0 && (
                      <span className="tag" title="Mehr geladen als die Spieler sehen: Chunk-Loader, Forceload, Portale oder Ticket-Ränder">
                        +{int(extraLoaded)}
                      </span>
                    )}
                  </td>
                  <td className="num strong">
                    {int(d.chunksTicking)}
                    {extraSim > 20 && (
                      <span className="tag" title="Mehr simuliert als durch Spieler nötig: Forceload, Chunk-Loader, Portale">
                        +{int(extraSim)}
                      </span>
                    )}
                  </td>
                  <td className="num">{int(d.chunksView)}</td>
                  <td className="num">{int(d.chunksSim)}</td>
                  <td className="num">{int(d.chunksForced)}</td>
                  <td className="num">{int(d.entities)}</td>
                  <td className="num">{int(d.blockEntities)}</td>
                  <td className="num">{int(d.players)}</td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </section>
  );
}

export function EntityCounts({ live, fill }: PanelProps) {
  const counts = live?.entityCounts ?? [];
  return (
    <section className={`card ${fill ? "fill" : ""}`}>
      <header className="card-head">
        <div>
          <h3>Geladene Entities nach Typ</h3>
          <p className="card-hint" hidden={fill}>Alle Dimensionen, aktuell.</p>
        </div>
      </header>
      {counts.length === 0 ? (
        <p className="muted small">Keine Entities geladen.</p>
      ) : (
        <div className="scroll">
          <table className="table">
            <tbody>
              {counts.slice(0, 20).map((c) => (
                <tr key={c.id}>
                  <td title={c.id}>{shortId(c.id)}</td>
                  <td className="num strong">{int(c.count)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

export function Players({ live, fill }: PanelProps) {
  const players = live?.players ?? [];
  if (!players.length) return null;
  return (
    <section className={`card ${fill ? "fill" : ""}`}>
      <header className="card-head">
        <div>
          <h3>Spieler</h3>
        </div>
      </header>
      <div className="scroll">
        <table className="table">
          <thead>
            <tr>
              <th>Name</th>
              <th>Dimension</th>
              <th className="num">Chunk</th>
            </tr>
          </thead>
          <tbody>
            {players.map((p) => (
              <tr key={p.name}>
                <td>{p.name}</td>
                <td>{shortId(p.dimension)}</td>
                <td className="num">
                  {p.chunkX}, {p.chunkZ}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </section>
  );
}

/** Details mode: all three side by side. */
export default function World({ live }: { live: Live | null }) {
  return (
    <div className="grid-world">
      <Dimensions live={live} />
      <EntityCounts live={live} />
      <Players live={live} />
    </div>
  );
}
