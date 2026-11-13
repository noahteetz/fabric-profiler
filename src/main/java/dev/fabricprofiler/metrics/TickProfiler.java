package dev.fabricprofiler.metrics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

/**
 * Hot-path timing collector. The mixins report raw (possibly nested) timings here; at the
 * end of every tick they are turned into exclusive {@link Section} times and folded into
 * the current one-second window.
 *
 * <p>Everything here is only touched by the server thread; calls from any other thread are
 * ignored, so client-side or off-thread code (other mods) can never corrupt the numbers.
 */
public final class TickProfiler {
    // Raw, possibly nested measurements (ns per tick)
    public static final int R_ENTITIES = 0;      // EntityTickList.forEach
    public static final int R_MOB_AI = 1;        // Mob.serverAiStep (inside entities)
    public static final int R_PATHFINDING = 2;   // PathFinder.findPath (inside mob AI)
    public static final int R_BLOCK_ENTITIES = 3;
    public static final int R_TICK_CHUNKS = 4;   // ServerChunkCache.tickChunks (spawning + random ticks)
    public static final int R_RANDOM_TICKS = 5;  // forEachBlockTickingChunk (inside tickChunks)
    public static final int R_CHUNK_SOURCE = 6;  // ServerChunkCache.tick (contains tickChunks)
    public static final int R_ENTITY_MANAGER = 7;
    public static final int R_SCHEDULED = 8;
    public static final int R_BLOCK_EVENTS = 9;
    public static final int R_NETWORK = 10;
    public static final int R_DATAPACKS = 11;
    public static final int R_AUTOSAVE = 12;
    public static final int R_CHUNK_WAIT = 13;
    private static final int RAW_COUNT = 14;

    private static volatile Thread serverThread;
    private static WindowListener listener;

    private static final long[] raw = new long[RAW_COUNT];
    private static final Map<EntityType<?>, long[]> entityTick = new IdentityHashMap<>();  // {ns, aiNs, calls}
    private static final Map<String, long[]> blockEntityTick = new HashMap<>();             // {ns, calls}
    private static final Map<ResourceKey<Level>, long[]> levelTick = new HashMap<>();         // {ns}

    // One-second window
    private static long windowStartNanos;
    private static int windowTicks;
    private static long windowTotalNs;
    private static long windowMaxNs;
    private static final long[] windowSections = new long[Section.COUNT];
    private static long windowChunkWaitNs;
    private static final Map<EntityType<?>, long[]> windowEntity = new IdentityHashMap<>();
    private static final Map<String, long[]> windowBlockEntity = new HashMap<>();
    private static final Map<ResourceKey<Level>, long[]> windowLevel = new HashMap<>();

    private static long spikeThresholdNs = 50_000_000L;

    private TickProfiler() {}

    /** Receives each finished one-second window on the server thread. */
    public interface WindowListener {
        void onWindow(MinecraftServer server, Window window);

        void onSpike(Spike spike);
    }

    /** Aggregated data of one window (usually ~1 second / 20 ticks). */
    public record Window(long elapsedNanos, int ticks, double msptAvg, double msptMax,
                         double[] sectionMs, double chunkWaitMs, Breakdown breakdown,
                         Map<ResourceKey<Level>, Double> levelMs) {}

    public static void start(Thread thread, WindowListener l, double spikeThresholdMs) {
        listener = l;
        spikeThresholdNs = (long) (spikeThresholdMs * 1_000_000L);
        resetTick();
        resetWindow(System.nanoTime());
        serverThread = thread;
    }

    public static void stop() {
        serverThread = null;
        listener = null;
    }

    public static boolean onServerThread() {
        return Thread.currentThread() == serverThread;
    }

    // ------------------------------------------------------------------ hot path

    public static void add(int raw, long nanos) {
        if (Thread.currentThread() == serverThread) TickProfiler.raw[raw] += nanos;
    }

    public static void addEntity(EntityType<?> type, long nanos) {
        if (Thread.currentThread() != serverThread) return;
        long[] a = entityTick.get(type);
        if (a == null) entityTick.put(type, a = new long[3]);
        a[0] += nanos;
        a[2]++;
    }

    public static void addMobAi(EntityType<?> type, long nanos) {
        if (Thread.currentThread() != serverThread) return;
        raw[R_MOB_AI] += nanos;
        long[] a = entityTick.get(type);
        if (a == null) entityTick.put(type, a = new long[3]);
        a[1] += nanos;
    }

    public static void addBlockEntity(String type, long nanos) {
        if (Thread.currentThread() != serverThread) return;
        long[] a = blockEntityTick.get(type);
        if (a == null) blockEntityTick.put(type, a = new long[2]);
        a[0] += nanos;
        a[1]++;
    }

    public static void addLevel(ResourceKey<Level> level, long nanos) {
        if (Thread.currentThread() != serverThread) return;
        long[] a = levelTick.get(level);
        if (a == null) levelTick.put(level, a = new long[1]);
        a[0] += nanos;
    }

    // ------------------------------------------------------------------ tick end

    /** Called once per tick by the tickServer wrapper with the full tick duration. */
    public static void endTick(MinecraftServer server, long totalNs) {
        if (Thread.currentThread() != serverThread) return;
        try {
            long[] ex = exclusiveSections(totalNs);

            if (totalNs >= spikeThresholdNs && listener != null) {
                listener.onSpike(buildSpike(totalNs, ex));
            }

            windowTicks++;
            windowTotalNs += totalNs;
            windowMaxNs = Math.max(windowMaxNs, totalNs);
            for (int i = 0; i < Section.COUNT; i++) windowSections[i] += ex[i];
            windowChunkWaitNs += raw[R_CHUNK_WAIT];
            mergeInto(entityTick, windowEntity, 3);
            mergeInto(blockEntityTick, windowBlockEntity, 2);
            mergeInto(levelTick, windowLevel, 1);
            resetTick();

            long now = System.nanoTime();
            if (now - windowStartNanos >= 1_000_000_000L && listener != null) {
                Window w = buildWindow(now - windowStartNanos);
                resetWindow(now);
                listener.onWindow(server, w);
            }
        } catch (Throwable t) {
            // Never take the server down because of metrics.
            resetTick();
        }
    }

    private static long[] exclusiveSections(long totalNs) {
        long[] ex = new long[Section.COUNT];
        ex[Section.ENTITIES.ordinal()] = raw[R_ENTITIES] - raw[R_MOB_AI];
        ex[Section.MOB_AI.ordinal()] = raw[R_MOB_AI] - raw[R_PATHFINDING];
        ex[Section.PATHFINDING.ordinal()] = raw[R_PATHFINDING];
        ex[Section.BLOCK_ENTITIES.ordinal()] = raw[R_BLOCK_ENTITIES];
        ex[Section.RANDOM_TICKS.ordinal()] = raw[R_RANDOM_TICKS];
        ex[Section.SPAWNING.ordinal()] = raw[R_TICK_CHUNKS] - raw[R_RANDOM_TICKS];
        ex[Section.CHUNKS.ordinal()] = raw[R_CHUNK_SOURCE] - raw[R_TICK_CHUNKS] + raw[R_ENTITY_MANAGER];
        ex[Section.REDSTONE.ordinal()] = raw[R_SCHEDULED] + raw[R_BLOCK_EVENTS];
        ex[Section.NETWORK.ordinal()] = raw[R_NETWORK];
        ex[Section.DATAPACKS.ordinal()] = raw[R_DATAPACKS];
        ex[Section.AUTOSAVE.ordinal()] = raw[R_AUTOSAVE];
        long sum = 0;
        for (int i = 0; i < Section.COUNT; i++) {
            if (ex[i] < 0) ex[i] = 0;
            sum += ex[i];
        }
        ex[Section.OTHER.ordinal()] = Math.max(0, totalNs - sum);
        return ex;
    }

    private static Spike buildSpike(long totalNs, long[] ex) {
        double[] sections = new double[Section.COUNT];
        for (int i = 0; i < Section.COUNT; i++) sections[i] = ex[i] / 1e6;
        Breakdown b = breakdown(entityTick, blockEntityTick, 1, 8);
        return new Spike(System.currentTimeMillis(), totalNs / 1e6, sections, raw[R_CHUNK_WAIT] / 1e6, b);
    }

    private static Window buildWindow(long elapsedNs) {
        int ticks = Math.max(1, windowTicks);
        double[] sectionMs = new double[Section.COUNT];
        for (int i = 0; i < Section.COUNT; i++) sectionMs[i] = windowSections[i] / 1e6 / ticks;
        Map<ResourceKey<Level>, Double> levelMs = new HashMap<>();
        windowLevel.forEach((k, v) -> levelMs.put(k, v[0] / 1e6 / ticks));
        return new Window(elapsedNs, windowTicks, windowTotalNs / 1e6 / ticks, windowMaxNs / 1e6,
                sectionMs, windowChunkWaitNs / 1e6 / ticks,
                breakdown(windowEntity, windowBlockEntity, ticks, 40), levelMs);
    }

    private static Breakdown breakdown(Map<EntityType<?>, long[]> ent, Map<String, long[]> be, int ticks, int limit) {
        List<Breakdown.EntityStat> entities = new ArrayList<>(ent.size());
        ent.forEach((type, a) -> entities.add(new Breakdown.EntityStat(EntityType.getKey(type).toString(),
                (double) a[2] / ticks, a[0] / 1e6 / ticks, a[1] / 1e6 / ticks)));
        List<Breakdown.BlockEntityStat> blockEntities = new ArrayList<>(be.size());
        be.forEach((type, a) -> blockEntities.add(new Breakdown.BlockEntityStat(type,
                (double) a[1] / ticks, a[0] / 1e6 / ticks)));
        return new Breakdown(System.currentTimeMillis(),
                Breakdown.top(entities, java.util.Comparator.comparingDouble(Breakdown.EntityStat::ms), limit),
                Breakdown.top(blockEntities, java.util.Comparator.comparingDouble(Breakdown.BlockEntityStat::ms), limit));
    }

    private static <K> void mergeInto(Map<K, long[]> from, Map<K, long[]> into, int len) {
        for (Map.Entry<K, long[]> e : from.entrySet()) {
            long[] src = e.getValue();
            long[] dst = into.get(e.getKey());
            if (dst == null) into.put(e.getKey(), dst = new long[len]);
            for (int i = 0; i < len; i++) dst[i] += src[i];
        }
    }

    private static void resetTick() {
        java.util.Arrays.fill(raw, 0);
        entityTick.clear();
        blockEntityTick.clear();
        levelTick.clear();
    }

    private static void resetWindow(long now) {
        windowStartNanos = now;
        windowTicks = 0;
        windowTotalNs = 0;
        windowMaxNs = 0;
        java.util.Arrays.fill(windowSections, 0);
        windowChunkWaitNs = 0;
        windowEntity.clear();
        windowBlockEntity.clear();
        windowLevel.clear();
    }
}
