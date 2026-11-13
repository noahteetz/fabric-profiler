export interface SectionInfo {
  key: string;
  label: string;
}

export interface Info {
  name: string;
  minecraftVersion: string;
  modVersion: string;
  startedAt: number;
  tickRate: number;
  viewDistance: number;
  simulationDistance: number;
  maxPlayers: number;
  historyHours: number;
  spikeThresholdMs: number;
  showPlayerNames: boolean;
  cores: number;
  pauseWhenEmptySeconds: number;
  systemMemoryMb: number;
  sections: SectionInfo[];
}

export type Values = Record<string, number>;

export interface Dimension {
  id: string;
  chunks: number;
  chunksTicking: number;
  chunksView: number;
  chunksSim: number;
  chunksForced: number;
  entities: number;
  blockEntities: number;
  players: number;
  ms: number;
}

export interface Live {
  t?: number;
  values?: Values;
  dimensions?: Dimension[];
  players?: { name: string; dimension: string; chunkX: number; chunkZ: number }[];
  entityCounts?: { id: string; count: number }[];
  cores?: number[];
  threads?: { name: string; cpu: number }[];
}

export interface History {
  resolution: number;
  t: number[];
  series: Record<string, number[]>;
  cores?: number[][];
}

export interface EntityStat {
  id: string;
  count: number;
  ms: number;
  aiMs: number;
}

export interface BlockEntityStat {
  id: string;
  count: number;
  ms: number;
}

export interface BreakdownData {
  entities: EntityStat[];
  blockEntities: BlockEntityStat[];
  from?: number;
  to?: number;
  slots?: number;
}

export interface Spike {
  t: number;
  ms: number;
  chunkWait: number;
  sections: Record<string, number>;
  breakdown: BreakdownData;
}

export class AuthError extends Error {}

const TOKEN_KEY = "fp-token";

export function getToken(): string {
  try {
    return localStorage.getItem(TOKEN_KEY) ?? "";
  } catch {
    return "";
  }
}

export function setToken(token: string) {
  try {
    localStorage.setItem(TOKEN_KEY, token);
  } catch {
    /* storage unavailable */
  }
}

async function get<T>(path: string): Promise<T> {
  const token = getToken();
  const res = await fetch("api/" + path, {
    headers: token ? { "X-Token": token } : {},
    cache: "no-store",
  });
  if (res.status === 401) throw new AuthError("token required");
  if (!res.ok) throw new Error(`${res.status} ${res.statusText}`);
  return res.json() as Promise<T>;
}

export const api = {
  info: () => get<Info>("info"),
  live: () => get<Live>("live"),
  history: (range: number, since = 0) => get<History>(`history?range=${range}&since=${since}`),
  breakdown: (from: number, to: number) => get<BreakdownData>(`breakdown?from=${Math.round(from)}&to=${Math.round(to)}`),
  spikes: (limit = 100) => get<Spike[]>(`spikes?limit=${limit}`),
};
