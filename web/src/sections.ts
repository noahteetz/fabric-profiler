import type { BreakdownData, Values } from "./api";

/**
 * The 12 tick sections from the server, folded into 8 colored groups for the stacked chart
 * (8 is the most categorical colors that stay distinguishable). The detail list shows all 12.
 */
export interface Group {
  key: string;
  label: string;
  color: string; // CSS variable
  sections: string[];
}

export const GROUPS: Group[] = [
  { key: "entities", label: "Entities", color: "--c1", sections: ["entities"] },
  { key: "mobAi", label: "Mob AI + Pathfinding", color: "--c2", sections: ["mobAi", "pathfinding"] },
  { key: "blockEntities", label: "Block Entities", color: "--c3", sections: ["blockEntities"] },
  { key: "chunks", label: "Chunk-Verwaltung", color: "--c4", sections: ["chunks"] },
  { key: "spawning", label: "Spawning + Random Ticks", color: "--c5", sections: ["spawning", "randomTicks"] },
  { key: "redstone", label: "Redstone & Block-Updates", color: "--c6", sections: ["redstone"] },
  { key: "network", label: "Netzwerk & Spieler", color: "--c7", sections: ["network"] },
  { key: "other", label: "Sonstiges", color: "--c-other", sections: ["datapacks", "autosave", "other"] },
];

export const SECTION_KEYS = [
  "entities", "mobAi", "pathfinding", "blockEntities", "randomTicks", "spawning",
  "chunks", "redstone", "network", "datapacks", "autosave", "other",
];

export const SECTION_GROUP: Record<string, Group> = Object.fromEntries(
  GROUPS.flatMap((g) => g.sections.map((s) => [s, g])),
);

export function sectionValue(v: Values | undefined, key: string): number {
  return v?.["s_" + key] ?? 0;
}

export interface Diagnosis {
  level: "good" | "warning" | "critical";
  topSection: string;
  topShare: number;
  /** The single type that costs the most time. */
  topType?: { id: string; ms: number; aiMs?: number; count: number };
  /** Short measured facts worth flagging (no guesses). */
  flags: string[];
}

/** Facts only: which section takes the most time and which type is the biggest cost. */
export function diagnose(
  sections: Record<string, number>,
  mspt: number,
  chunkWait: number,
  budget: number,
  breakdown?: BreakdownData,
  gcTime?: number,
  mainCpu?: number,
): Diagnosis {
  const total = Math.max(0.0001, SECTION_KEYS.reduce((a, k) => a + (sections[k] ?? 0), 0));
  let topSection = "other";
  for (const k of SECTION_KEYS) if ((sections[k] ?? 0) > (sections[topSection] ?? 0)) topSection = k;
  const topShare = (sections[topSection] ?? 0) / total;
  const level: Diagnosis["level"] = mspt >= budget ? "critical" : mspt >= budget * 0.7 ? "warning" : "good";

  let topType: Diagnosis["topType"];
  const ent = breakdown?.entities ?? [];
  const be = breakdown?.blockEntities ?? [];
  if (topSection === "blockEntities" && be.length) {
    topType = { id: be[0].id, ms: be[0].ms, count: be[0].count };
  } else if (ent.length || be.length) {
    const e = ent[0];
    const b = be[0];
    topType = b && (!e || b.ms > e.ms)
      ? { id: b.id, ms: b.ms, count: b.count }
      : { id: e.id, ms: e.ms, aiMs: e.aiMs, count: e.count };
  }

  const flags: string[] = [];
  if (chunkWait > Math.max(1, mspt * 0.2)) flags.push(`Chunk-Wait ${chunkWait.toFixed(1)} ms`);
  if (gcTime != null && gcTime > 100) flags.push(`GC ${Math.round(gcTime)} ms/s`);
  if (mainCpu != null && mainCpu > 90) flags.push(`Main-Thread ${Math.round(mainCpu)} %`);
  return { level, topSection, topShare, topType, flags };
}
