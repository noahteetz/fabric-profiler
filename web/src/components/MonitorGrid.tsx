import { useEffect, useRef, useState, type ReactNode } from "react";

export interface PanelDef {
  id: string;
  /** Columns the panel wants (wide panels: 2). */
  span: number;
  render: () => ReactNode;
}

export interface GroupDef {
  id: string;
  label: string;
  /** Groups with the same band sit side by side in one horizontal strip. */
  band: number;
  /** Most important first. */
  panels: PanelDef[];
}

const GAP = 10;
const MIN_W = 280; // smallest useful panel width (CSS px, before scaling)
const MIN_H = 160; // smallest useful panel height
const LABEL_H = 22; // group label above each band

interface PlacedGroup {
  group: GroupDef;
  cols: number;
  panels: { def: PanelDef; span: number }[];
}

interface Band {
  rows: number;
  groups: PlacedGroup[];
}

/** Total cells a group would like to have. */
const need = (g: GroupDef) => g.panels.reduce((a, p) => a + p.span, 0);

/**
 * Splits {@code cols} columns between the groups of one band, proportional to what they need.
 * Groups that cannot get a single column are dropped (lowest priority first).
 */
function splitColumns(groups: GroupDef[], cols: number): { group: GroupDef; cols: number }[] {
  const list = groups.slice(0, cols);
  const total = list.reduce((a, g) => a + need(g), 0) || 1;
  const out = list.map((g) => ({ group: g, cols: Math.max(1, Math.floor((cols * need(g)) / total)) }));
  let sum = out.reduce((a, o) => a + o.cols, 0);
  // Fix rounding: give leftovers to the groups that need the most per column, take back from the widest.
  while (sum < cols) {
    const o = out.reduce((best, x) => (need(x.group) / x.cols > need(best.group) / best.cols ? x : best), out[0]);
    o.cols++;
    sum++;
  }
  while (sum > cols) {
    const o = out.reduce((best, x) => (x.cols > best.cols ? x : best), out[0]);
    o.cols--;
    sum--;
  }
  return out.filter((o) => o.cols > 0);
}

/** Picks the panels of a group that fit into cols x rows and widens wide panels into spare cells. */
function fillGroup(group: GroupDef, cols: number, rows: number) {
  const capacity = cols * rows;
  const panels: { def: PanelDef; span: number }[] = [];
  let used = 0;
  for (const def of group.panels) {
    const span = Math.min(def.span, cols);
    if (used + span > capacity) continue;
    panels.push({ def, span });
    used += span;
  }
  let spare = capacity - used;
  for (const p of panels) {
    if (spare <= 0) break;
    if (p.def.span > 1 && p.span < cols) {
      p.span++;
      spare--;
    }
  }
  // Still empty cells (e.g. only 1-wide panels left): stretch the first panels.
  for (const p of panels) {
    if (spare <= 0) break;
    if (p.span < cols) {
      p.span++;
      spare--;
    }
  }
  return panels;
}

function layout(groups: GroupDef[], cols: number, rows: number): Band[] {
  // Bands in order; if there are fewer rows than bands, the last row takes all remaining groups.
  const bandIds = [...new Set(groups.map((g) => g.band))].sort((a, b) => a - b);
  const bandCount = Math.min(rows, bandIds.length);
  const bandGroups: GroupDef[][] = [];
  bandIds.forEach((id, i) => {
    const target = Math.min(i, bandCount - 1);
    (bandGroups[target] ??= []).push(...groups.filter((g) => g.band === id));
  });

  // One row each, then spare rows in order of importance to the first band that is missing cells.
  const bandRows = bandGroups.map(() => 1);
  for (let spare = rows - bandCount; spare > 0; spare--) {
    const best = bandGroups.findIndex((gs, i) => gs.reduce((a, g) => a + need(g), 0) > bandRows[i] * cols);
    if (best < 0) break; // everything already fits
    bandRows[best]++;
  }

  return bandGroups.map((gs, i) => ({
    rows: bandRows[i],
    groups: splitColumns(gs, cols).map(({ group, cols: c }) => ({
      group,
      cols: c,
      panels: fillGroup(group, c, bandRows[i]),
    })),
  }));
}

/**
 * Fills the screen with grouped panels: one labeled box per topic (tick, CPU, memory, world),
 * arranged in horizontal bands. Smaller scale -> more rows and columns -> more panels per group.
 * Nothing ever scrolls.
 */
export default function MonitorGrid({ groups }: { groups: GroupDef[] }) {
  const ref = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState({ w: 1200, h: 700 });

  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    const update = () => setSize({ w: el.clientWidth, h: el.clientHeight });
    const ro = new ResizeObserver(update);
    ro.observe(el);
    update();
    return () => ro.disconnect();
  }, []);

  const cols = Math.max(1, Math.min(8, Math.floor((size.w + GAP) / (MIN_W + GAP))));
  const rows = Math.max(1, Math.min(6, Math.floor((size.h + GAP) / (MIN_H + LABEL_H + GAP))));
  const bands = layout(groups, cols, rows);

  const shown = bands.reduce((a, b) => a + b.groups.reduce((x, g) => x + g.panels.length, 0), 0);
  const hidden = groups.reduce((a, g) => a + g.panels.length, 0) - shown;

  return (
    <div className="monitor-body">
      <div ref={ref} className="monitor-bands">
        {bands.map((band, i) => (
          <div
            key={i}
            className="band"
            style={{ flex: band.rows, gridTemplateColumns: band.groups.map((g) => `${g.cols}fr`).join(" ") }}
          >
            {band.groups.map(({ group, cols: c, panels }) => (
              <section key={group.id} className={`group group-${group.id}`} aria-label={group.label}>
                <h2 className="group-label">{group.label}</h2>
                <div
                  className="group-grid"
                  style={{
                    gridTemplateColumns: `repeat(${c}, minmax(0, 1fr))`,
                    gridTemplateRows: `repeat(${band.rows}, minmax(0, 1fr))`,
                  }}
                >
                  {panels.map(({ def, span }) => (
                    <div key={def.id} className="panel" style={{ gridColumn: `span ${span}` }}>
                      {def.render()}
                    </div>
                  ))}
                </div>
              </section>
            ))}
          </div>
        ))}
      </div>
      {hidden > 0 && (
        <div className="monitor-hint muted small">
          {hidden} weitere {hidden === 1 ? "Ansicht passt" : "Ansichten passen"} nicht drauf: Größe verkleinern oder „Details“ öffnen.
        </div>
      )}
    </div>
  );
}
