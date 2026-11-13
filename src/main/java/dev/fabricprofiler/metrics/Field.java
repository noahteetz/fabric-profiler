package dev.fabricprofiler.metrics;

/**
 * Every numeric time series the mod records. One {@link Sample} holds one value per field.
 * The order is the storage order; the name is what the dashboard sees.
 */
public enum Field {
    // Tick health
    TPS("tps", Agg.AVG),
    TPS_MIN("tpsMin", Agg.MIN),
    MSPT("mspt", Agg.AVG),
    MSPT_MAX("msptMax", Agg.MAX),

    // Exclusive tick time per subsystem, ms per tick (see Section)
    SEC_ENTITIES("s_entities", Agg.AVG),
    SEC_MOB_AI("s_mobAi", Agg.AVG),
    SEC_PATHFINDING("s_pathfinding", Agg.AVG),
    SEC_BLOCK_ENTITIES("s_blockEntities", Agg.AVG),
    SEC_RANDOM_TICKS("s_randomTicks", Agg.AVG),
    SEC_SPAWNING("s_spawning", Agg.AVG),
    SEC_CHUNKS("s_chunks", Agg.AVG),
    SEC_REDSTONE("s_redstone", Agg.AVG),
    SEC_NETWORK("s_network", Agg.AVG),
    SEC_DATAPACKS("s_datapacks", Agg.AVG),
    SEC_AUTOSAVE("s_autosave", Agg.AVG),
    SEC_OTHER("s_other", Agg.AVG),
    /** Main thread blocked waiting for a chunk to load/generate (overlaps the sections above). */
    CHUNK_WAIT("chunkWait", Agg.AVG),

    // Players
    PLAYERS("players", Agg.AVG),

    // Chunks
    CHUNKS("chunks", Agg.AVG),
    CHUNKS_VIEW("chunksView", Agg.AVG),
    CHUNKS_SIM("chunksSim", Agg.AVG),
    /** Chunks actually simulated right now (entity ticking: simulation distance + force loaded). */
    CHUNKS_TICKING("chunksTicking", Agg.AVG),
    CHUNKS_FORCED("chunksForced", Agg.AVG),
    CHUNK_LOADS("chunkLoads", Agg.AVG),
    CHUNK_GENS("chunkGens", Agg.AVG),

    // Entities
    ENTITIES("entities", Agg.AVG),
    ENT_MONSTER("e_monster", Agg.AVG),
    ENT_ANIMAL("e_animal", Agg.AVG),
    ENT_WATER("e_water", Agg.AVG),
    ENT_AMBIENT("e_ambient", Agg.AVG),
    ENT_VILLAGER("e_villager", Agg.AVG),
    ENT_ITEM("e_item", Agg.AVG),
    ENT_OTHER("e_other", Agg.AVG),
    BLOCK_ENTITIES("blockEntities", Agg.AVG),

    // JVM / system
    HEAP_USED("heapUsed", Agg.AVG),
    HEAP_USED_MAX("heapUsedMax", Agg.MAX),
    HEAP_COMMITTED("heapCommitted", Agg.AVG),
    HEAP_MAX("heapMax", Agg.MAX),
    CPU_PROCESS("cpuProcess", Agg.AVG),
    CPU_SYSTEM("cpuSystem", Agg.AVG),
    /** Busiest single core, percent. */
    CPU_CORE_MAX("cpuCoreMax", Agg.AVG),
    /** CPU time of the server (main) thread, percent of one core. */
    MAIN_THREAD_CPU("mainThreadCpu", Agg.AVG),
    /** Share of wall time the main thread spent ticking (MSPT x TPS / 1000), percent. */
    TICK_LOAD("tickLoad", Agg.AVG),
    /** 1 when the server paused ticking because nobody is online. */
    PAUSED("paused", Agg.MAX),
    GC_COUNT("gcCount", Agg.AVG),
    GC_TIME("gcTime", Agg.AVG),
    THREADS("threads", Agg.AVG);

    public enum Agg { AVG, MIN, MAX }

    public static final Field[] VALUES = values();
    public static final int COUNT = VALUES.length;

    public final String key;
    public final Agg agg;

    Field(String key, Agg agg) {
        this.key = key;
        this.agg = agg;
    }
}
