package dev.fabricprofiler.metrics;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import dev.fabricprofiler.FabricProfiler;
import net.minecraft.server.MinecraftServer;

/**
 * Keeps the history: per-second samples for the last hour, per-minute samples for the
 * configured number of hours, plus tick-time breakdowns and lag spikes. Written by the
 * server thread, read by the web threads; all access is synchronized on this object.
 */
public final class MetricsStore implements TickProfiler.WindowListener {
    public static final int SECOND_CAPACITY = 3600;
    private static final int SECOND_BREAKDOWN_CAPACITY = 900;
    private static final int SPIKE_CAPACITY = 300;
    private static final int MINUTE_BREAKDOWN_LIMIT = 25;

    private final int minuteCapacity;
    private final boolean showPlayerNames;
    private final SystemStats system;
    private final WorldSampler world = new WorldSampler();
    private SystemStats.Snapshot latestSystem;

    private final ArrayDeque<Sample> seconds = new ArrayDeque<>();
    private final ArrayDeque<Breakdown> secondBreakdowns = new ArrayDeque<>();
    private final ArrayDeque<Sample> minutes = new ArrayDeque<>();
    private final ArrayDeque<Breakdown> minuteBreakdowns = new ArrayDeque<>();
    private final ArrayDeque<Spike> spikes = new ArrayDeque<>();

    private final List<Sample> pendingMinute = new ArrayList<>();
    private final List<Breakdown> pendingMinuteBreakdowns = new ArrayList<>();
    private long pendingMinuteStart = -1;

    private Sample latest;
    private WorldSampler.Result latestWorld;
    private Breakdown latestBreakdown;

    public final AtomicInteger chunkLoads = new AtomicInteger();
    public final AtomicInteger chunkGens = new AtomicInteger();

    public MetricsStore(int historyHours, boolean showPlayerNames, SystemStats system) {
        this.minuteCapacity = Math.max(60, historyHours * 60);
        this.showPlayerNames = showPlayerNames;
        this.system = system;
    }

    public SystemStats system() {
        return system;
    }

    // ------------------------------------------------------------------ writing (server thread)

    @Override
    public void onWindow(MinecraftServer server, TickProfiler.Window w) {
        double[] v = new double[Field.COUNT];
        double seconds = Math.max(0.001, w.elapsedNanos() / 1e9);
        double tickRate = server.tickRateManager().tickrate();
        double tps = Math.min(tickRate, w.ticks() / seconds);
        v[Field.TPS.ordinal()] = tps;
        v[Field.TPS_MIN.ordinal()] = tps;
        v[Field.MSPT.ordinal()] = w.msptAvg();
        v[Field.MSPT_MAX.ordinal()] = w.msptMax();
        for (Section s : Section.VALUES) v[s.field.ordinal()] = w.sectionMs()[s.ordinal()];
        v[Field.CHUNK_WAIT.ordinal()] = w.chunkWaitMs();
        v[Field.CHUNK_LOADS.ordinal()] = chunkLoads.getAndSet(0) / seconds;
        v[Field.CHUNK_GENS.ordinal()] = chunkGens.getAndSet(0) / seconds;

        v[Field.TICK_LOAD.ordinal()] = Math.min(100, w.msptAvg() * w.ticks() / (seconds * 1000) * 100);
        v[Field.PAUSED.ordinal()] = server.isPaused() ? 1 : 0;

        WorldSampler.Result worldResult = world.sample(server, v, w.levelMs(), showPlayerNames);
        SystemStats.Snapshot sys = system.latest();
        system.fill(v);

        add(new Sample(System.currentTimeMillis(), v, sys.cores()), w.breakdown(), worldResult, sys);
    }

    @Override
    public synchronized void onSpike(Spike spike) {
        push(spikes, spike, SPIKE_CAPACITY);
    }

    private synchronized void add(Sample s, Breakdown b, WorldSampler.Result worldResult, SystemStats.Snapshot sys) {
        latest = s;
        latestSystem = sys;
        latestWorld = worldResult;
        latestBreakdown = b;
        push(seconds, s, SECOND_CAPACITY);
        push(secondBreakdowns, b, SECOND_BREAKDOWN_CAPACITY);

        long minute = s.time / 60_000L * 60_000L;
        if (pendingMinuteStart >= 0 && minute != pendingMinuteStart) flushMinute();
        pendingMinuteStart = minute;
        pendingMinute.add(s);
        pendingMinuteBreakdowns.add(b);
    }

    private void flushMinute() {
        if (pendingMinute.isEmpty()) return;
        push(minutes, aggregate(pendingMinuteStart, pendingMinute), minuteCapacity);
        push(minuteBreakdowns, Breakdown.average(pendingMinuteStart, pendingMinuteBreakdowns, MINUTE_BREAKDOWN_LIMIT), minuteCapacity);
        pendingMinute.clear();
        pendingMinuteBreakdowns.clear();
    }

    private static Sample aggregate(long time, List<Sample> list) {
        double[] out = new double[Field.COUNT];
        for (Field f : Field.VALUES) {
            int i = f.ordinal();
            double acc = switch (f.agg) {
                case AVG -> 0;
                case MIN -> Double.MAX_VALUE;
                case MAX -> -Double.MAX_VALUE;
            };
            for (Sample s : list) {
                double x = s.values[i];
                acc = switch (f.agg) {
                    case AVG -> acc + x;
                    case MIN -> Math.min(acc, x);
                    case MAX -> Math.max(acc, x);
                };
            }
            out[i] = f.agg == Field.Agg.AVG ? acc / list.size() : acc;
        }
        int coreCount = 0;
        for (Sample s : list) coreCount = Math.max(coreCount, s.cores.length);
        double[] cores = new double[coreCount];
        for (int c = 0; c < coreCount; c++) {
            double sum = 0;
            int n = 0;
            for (Sample s : list) {
                if (c < s.cores.length) { sum += s.cores[c]; n++; }
            }
            cores[c] = n > 0 ? sum / n : 0;
        }
        return new Sample(time, out, cores);
    }

    private static JsonArray roundedArray(double[] values) {
        JsonArray a = new JsonArray(values.length);
        for (double d : values) a.add(Math.round(d * 10) / 10.0);
        return a;
    }

    private static <T> void push(ArrayDeque<T> deque, T value, int capacity) {
        deque.addLast(value);
        while (deque.size() > capacity) deque.removeFirst();
    }

    // ------------------------------------------------------------------ reading (web threads)

    /** The latest sample plus everything that is only shown live (dimensions, players, counts). */
    public synchronized JsonObject liveJson() {
        JsonObject o = new JsonObject();
        if (latest == null) return o;
        o.addProperty("t", latest.time);
        JsonObject values = new JsonObject();
        for (Field f : Field.VALUES) values.addProperty(f.key, round(latest.values[f.ordinal()]));
        o.add("values", values);
        o.add("cores", roundedArray(latest.cores));

        JsonArray threads = new JsonArray();
        if (latestSystem != null) {
            for (SystemStats.ThreadCpu t : latestSystem.threads()) {
                JsonObject j = new JsonObject();
                j.addProperty("name", t.name());
                j.addProperty("cpu", Math.round(t.cpu() * 10) / 10.0);
                threads.add(j);
            }
        }
        o.add("threads", threads);

        JsonArray dims = new JsonArray();
        for (WorldSampler.Dimension d : latestWorld.dimensions()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", d.id());
            j.addProperty("chunks", d.chunks());
            j.addProperty("chunksTicking", d.chunksTicking());
            j.addProperty("chunksView", d.chunksView());
            j.addProperty("chunksSim", d.chunksSim());
            j.addProperty("chunksForced", d.chunksForced());
            j.addProperty("entities", d.entities());
            j.addProperty("blockEntities", d.blockEntities());
            j.addProperty("players", d.players());
            j.addProperty("ms", round(d.msPerTick()));
            dims.add(j);
        }
        o.add("dimensions", dims);

        JsonArray players = new JsonArray();
        for (WorldSampler.PlayerInfo p : latestWorld.players()) {
            JsonObject j = new JsonObject();
            j.addProperty("name", p.name());
            j.addProperty("dimension", p.dimension());
            j.addProperty("chunkX", p.chunkX());
            j.addProperty("chunkZ", p.chunkZ());
            players.add(j);
        }
        o.add("players", players);

        JsonArray counts = new JsonArray();
        for (WorldSampler.TypeCount c : latestWorld.entityCounts()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", c.id());
            j.addProperty("count", c.count());
            counts.add(j);
        }
        o.add("entityCounts", counts);
        return o;
    }

    /**
     * Columnar history for the last {@code rangeSeconds}. Up to one hour comes in one-second
     * resolution (and can be fetched incrementally with {@code since}), longer ranges per minute.
     */
    public synchronized JsonObject historyJson(long rangeSeconds, long since) {
        long now = System.currentTimeMillis();
        long from = now - rangeSeconds * 1000L;
        boolean perSecond = rangeSeconds <= SECOND_CAPACITY;
        List<Sample> list = new ArrayList<>();
        if (perSecond) {
            for (Sample s : seconds) if (s.time >= from && s.time > since) list.add(s);
        } else {
            for (Sample s : minutes) if (s.time >= from && s.time > since) list.add(s);
            if (!pendingMinute.isEmpty() && pendingMinuteStart > since) list.add(aggregate(pendingMinuteStart, pendingMinute));
        }

        JsonObject o = new JsonObject();
        o.addProperty("resolution", perSecond ? 1 : 60);
        JsonArray t = new JsonArray(list.size());
        for (Sample s : list) t.add(s.time);
        o.add("t", t);
        JsonObject series = new JsonObject();
        for (Field f : Field.VALUES) {
            JsonArray a = new JsonArray(list.size());
            for (Sample s : list) a.add(round(s.values[f.ordinal()]));
            series.add(f.key, a);
        }
        o.add("series", series);
        JsonArray cores = new JsonArray(list.size());
        for (Sample s : list) cores.add(roundedArray(s.cores));
        o.add("cores", cores);
        return o;
    }

    /** Average per-type tick time between {@code from} and {@code to} (epoch ms). */
    public synchronized JsonObject breakdownJson(long from, long to) {
        List<Breakdown> picked = new ArrayList<>();
        // Per-second data when the range lies within it (or starts before the server did),
        // per-minute data for anything older.
        Breakdown oldestSecond = secondBreakdowns.peekFirst();
        boolean secondsCover = oldestSecond != null && from >= oldestSecond.time - 1000;
        if (oldestSecond != null && !secondsCover) {
            boolean olderMinutes = false;
            for (Breakdown b : minuteBreakdowns) {
                if (b.time >= from - 60_000 && b.time < oldestSecond.time - 60_000) { olderMinutes = true; break; }
            }
            secondsCover = !olderMinutes;
        }
        if (secondsCover) {
            for (Breakdown b : secondBreakdowns) if (b.time >= from && b.time <= to) picked.add(b);
        }
        if (picked.isEmpty()) {
            for (Breakdown b : minuteBreakdowns) if (b.time >= from - 60_000 && b.time <= to) picked.add(b);
        }
        if (picked.isEmpty() && latestBreakdown != null && to >= System.currentTimeMillis() - 5000) {
            picked.add(latestBreakdown);
        }
        Breakdown avg = Breakdown.average(to, picked, 40);
        JsonObject o = breakdownToJson(avg);
        o.addProperty("from", from);
        o.addProperty("to", to);
        o.addProperty("slots", picked.size());
        return o;
    }

    public synchronized JsonArray spikesJson(int limit) {
        JsonArray arr = new JsonArray();
        List<Spike> list = new ArrayList<>(spikes);
        for (int i = list.size() - 1; i >= 0 && arr.size() < limit; i--) arr.add(spikeToJson(list.get(i)));
        return arr;
    }

    // ------------------------------------------------------------------ JSON helpers

    private static JsonObject breakdownToJson(Breakdown b) {
        JsonObject o = new JsonObject();
        JsonArray ent = new JsonArray();
        for (Breakdown.EntityStat e : b.entities) {
            JsonObject j = new JsonObject();
            j.addProperty("id", e.id());
            j.addProperty("count", round(e.count()));
            j.addProperty("ms", round(e.ms()));
            j.addProperty("aiMs", round(e.aiMs()));
            ent.add(j);
        }
        JsonArray be = new JsonArray();
        for (Breakdown.BlockEntityStat e : b.blockEntities) {
            JsonObject j = new JsonObject();
            j.addProperty("id", e.id());
            j.addProperty("count", round(e.count()));
            j.addProperty("ms", round(e.ms()));
            be.add(j);
        }
        o.add("entities", ent);
        o.add("blockEntities", be);
        return o;
    }

    private static Breakdown breakdownFromJson(long time, JsonObject o) {
        List<Breakdown.EntityStat> ent = new ArrayList<>();
        for (JsonElement el : o.getAsJsonArray("entities")) {
            JsonObject j = el.getAsJsonObject();
            ent.add(new Breakdown.EntityStat(j.get("id").getAsString(), j.get("count").getAsDouble(),
                    j.get("ms").getAsDouble(), j.get("aiMs").getAsDouble()));
        }
        List<Breakdown.BlockEntityStat> be = new ArrayList<>();
        for (JsonElement el : o.getAsJsonArray("blockEntities")) {
            JsonObject j = el.getAsJsonObject();
            be.add(new Breakdown.BlockEntityStat(j.get("id").getAsString(), j.get("count").getAsDouble(), j.get("ms").getAsDouble()));
        }
        return new Breakdown(time, ent, be);
    }

    private static JsonObject spikeToJson(Spike s) {
        JsonObject o = new JsonObject();
        o.addProperty("t", s.time());
        o.addProperty("ms", round(s.ms()));
        o.addProperty("chunkWait", round(s.chunkWait()));
        JsonObject sections = new JsonObject();
        for (Section sec : Section.VALUES) sections.addProperty(sec.key, round(s.sections()[sec.ordinal()]));
        o.add("sections", sections);
        o.add("breakdown", breakdownToJson(s.breakdown()));
        return o;
    }

    private static Spike spikeFromJson(JsonObject o) {
        double[] sections = new double[Section.COUNT];
        JsonObject sec = o.getAsJsonObject("sections");
        for (Section s : Section.VALUES) if (sec.has(s.key)) sections[s.ordinal()] = sec.get(s.key).getAsDouble();
        long t = o.get("t").getAsLong();
        return new Spike(t, o.get("ms").getAsDouble(), sections, o.get("chunkWait").getAsDouble(),
                breakdownFromJson(t, o.getAsJsonObject("breakdown")));
    }

    static double round(double x) {
        if (!Double.isFinite(x)) return 0;
        return Math.round(x * 1000.0) / 1000.0;
    }

    // ------------------------------------------------------------------ persistence

    /** Writes the per-minute history and the spikes so they survive a restart. */
    public void save(Path file) {
        JsonObject root;
        synchronized (this) {
            root = new JsonObject();
            root.addProperty("version", 1);
            JsonArray keys = new JsonArray();
            for (Field f : Field.VALUES) keys.add(f.key);
            root.add("fields", keys);
            JsonArray mins = new JsonArray();
            List<Sample> all = new ArrayList<>(minutes);
            if (!pendingMinute.isEmpty()) all.add(aggregate(pendingMinuteStart, pendingMinute));
            for (Sample s : all) {
                JsonArray row = new JsonArray();
                row.add(s.time);
                for (double d : s.values) row.add(round(d));
                row.add(roundedArray(s.cores)); // last element: per-core load
                mins.add(row);
            }
            root.add("minutes", mins);
            JsonArray bds = new JsonArray();
            for (Breakdown b : minuteBreakdowns) {
                JsonObject j = breakdownToJson(b);
                j.addProperty("t", b.time);
                bds.add(j);
            }
            root.add("minuteBreakdowns", bds);
            JsonArray sp = new JsonArray();
            for (Spike s : spikes) sp.add(spikeToJson(s));
            root.add("spikes", sp);
        }
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            try (Writer w = new OutputStreamWriter(new GZIPOutputStream(Files.newOutputStream(tmp)), StandardCharsets.UTF_8)) {
                w.write(root.toString());
            }
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            FabricProfiler.LOGGER.warn("Could not save metrics history to {}", file, e);
        }
    }

    public void load(Path file) {
        if (!Files.exists(file)) return;
        try (Reader r = new InputStreamReader(new GZIPInputStream(Files.newInputStream(file)), StandardCharsets.UTF_8)) {
            JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
            long cutoff = System.currentTimeMillis() - minuteCapacity * 60_000L;

            // Map stored field order onto the current one (fields may be added in later versions).
            Map<String, Integer> current = new HashMap<>();
            for (Field f : Field.VALUES) current.put(f.key, f.ordinal());
            JsonArray keys = root.getAsJsonArray("fields");
            int[] map = new int[keys.size()];
            for (int i = 0; i < keys.size(); i++) map[i] = current.getOrDefault(keys.get(i).getAsString(), -1);

            synchronized (this) {
                for (JsonElement el : root.getAsJsonArray("minutes")) {
                    JsonArray row = el.getAsJsonArray();
                    long t = row.get(0).getAsLong();
                    if (t < cutoff) continue;
                    double[] v = new double[Field.COUNT];
                    for (int i = 0; i < map.length && i + 1 < row.size(); i++) {
                        if (map[i] >= 0 && row.get(i + 1).isJsonPrimitive()) v[map[i]] = row.get(i + 1).getAsDouble();
                    }
                    double[] cores = new double[0];
                    JsonElement last = row.get(row.size() - 1);
                    if (row.size() > map.length + 1 && last.isJsonArray()) {
                        JsonArray c = last.getAsJsonArray();
                        cores = new double[c.size()];
                        for (int i = 0; i < c.size(); i++) cores[i] = c.get(i).getAsDouble();
                    }
                    push(minutes, new Sample(t, v, cores), minuteCapacity);
                }
                for (JsonElement el : root.getAsJsonArray("minuteBreakdowns")) {
                    JsonObject j = el.getAsJsonObject();
                    long t = j.get("t").getAsLong();
                    if (t >= cutoff) push(minuteBreakdowns, breakdownFromJson(t, j), minuteCapacity);
                }
                for (JsonElement el : root.getAsJsonArray("spikes")) {
                    Spike s = spikeFromJson(el.getAsJsonObject());
                    if (s.time() >= cutoff) push(spikes, s, SPIKE_CAPACITY);
                }
            }
            FabricProfiler.LOGGER.info("Loaded {} minutes of metrics history", minutes.size());
        } catch (Exception e) {
            FabricProfiler.LOGGER.warn("Could not read metrics history from {}, starting fresh", file, e);
        }
    }
}
