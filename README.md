# Fabric Profiler

Fabric server mod (Minecraft 26.3) that measures the server live and serves its own web dashboard.
Every metric fits on one page with history graphs, and when a lag spike happens you see right away
**which subsystem** caused it.

## What it measures

| Area | Metrics |
|---|---|
| Tick | TPS, MSPT (avg/max), tick time split into 12 subsystems: entities, mob AI, pathfinding, block entities, random ticks, spawning, chunk management, redstone, network, datapacks, autosave, other |
| Per type | Tick time per entity type (incl. AI share) and per block entity type (e.g. hoppers) |
| Lag spikes | Every tick over the threshold (default 50 ms) with a full breakdown |
| CPU | Process/system, **each core individually** (heatmap), **main thread CPU**, tick load, threads by CPU |
| RAM | Heap used/committed/max, GC pause time per second |
| Chunks | **Loaded** (in memory) vs. **actually simulated** (ticking: simulation distance + force loads), each against the maximum the players need (view / simulation distance, union of all players), force-loaded, loaded/generated per second, main-thread wait for chunk loading |
| Entities | Total, by category (monsters, animals, villagers, items …), loaded counts by type, block entities |
| World | Per-dimension table, players (optional) |

History: the last hour per second, plus the configured number of hours per minute (default 48 h).
It survives restarts.

## Installation

1. `gradlew build` (needs JDK 25 and Node.js 20+ for the dashboard)
2. Put `build/libs/fabric-profiler-1.0.0.jar` into the server's `mods/` folder (Fabric API is required)
3. Start the server, then open `http://<server-ip>:8765/`

## Configuration: `config/fabric-profiler.properties`

```properties
port=8765                # dashboard port
bind-address=0.0.0.0     # 127.0.0.1 = local only (e.g. behind nginx/Caddy)
access-token=            # empty = public, otherwise a password prompt in the dashboard
server-name=             # header name, empty = MOTD
history-hours=48
persist-history=true
spike-threshold-ms=50
show-player-names=false
rate-limit-per-second=20
trust-proxy-headers=false
```

Changes take effect after a restart. Open the port in your firewall/router, or point a reverse proxy at it:

```
# Caddy
metrics.example.com {
    reverse_proxy 127.0.0.1:8765
}
```

The dashboard is read-only: it cannot change anything on the server.

## Views

- **Monitor** (default): everything on one screen with no scrolling, made for a second monitor.
  Panels are grouped by topic: **Tick-Performance** at the top, **CPU** and **Speicher** side by side below,
  **Welt** (chunks, entities, dimensions) at the bottom. Spare space goes to the more important groups first;
  within a group, the less important panels are dropped first. A note says how many didn't fit.
- **Details**: every view stacked, with explanations.
- **Size** (− / slider / +, top right): scales only the widgets; the top bar stays fixed. Smaller means more
  panels fit on the screen. Click the % value to reset to 100 %. The setting is saved in the browser.

## Reading the dashboard

- **"Wo geht die Tick-Zeit hin?"** shows the diagnosis for the last 15 s. **Click** a moment in any graph
  or **drag** across a range to break that moment down. Click a lag spike to see that exact tick.
- **Main thread near 100 %** of one core = CPU-bound. More cores won't help, only less load or a faster core.
- **High tick load but low main-thread CPU** = the main thread is waiting (disk, chunk loading, GC).
- **Chunks loaded well above "max. durch Spieler"** = chunk loaders, force-loads or portals keep chunks loaded.
- For method-level detail, use spark: `/spark profiler --only-ticks-over 50`.

Note: by default vanilla pauses the world after 60 s without players (`pause-when-empty-seconds`).
The dashboard shows a notice when that happens.

## Development

```bash
./gradlew runServer          # test server in run/, dashboard on :8765
cd web && npm run dev        # dashboard with hot reload on :5173 (proxies /api to :8765)
./gradlew build -PskipWeb    # Java only, without rebuilding the frontend
```

Structure: `src/main/java/.../mixin` (time measurement), `metrics/` (collection, history),
`web/WebServer.java` (HTTP + API), `web/` (React + uPlot dashboard).

API: `/api/info`, `/api/live`, `/api/history?range=<s>&since=<ms>`, `/api/breakdown?from=&to=`, `/api/spikes`
