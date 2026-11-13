package dev.fabricprofiler.metrics;

/** Time the server thread spends blocked in the chunk cache's executor, waiting for a chunk. */
public final class ChunkWait {
    private static final String CHUNK_EXECUTOR = "net.minecraft.server.level.ServerChunkCache$MainThreadExecutor";
    private static int depth;
    private static long start;

    private ChunkWait() {}

    private static boolean counts(Object loop) {
        return loop.getClass().getName().equals(CHUNK_EXECUTOR) && TickProfiler.onServerThread();
    }

    public static void start(Object loop) {
        if (!counts(loop)) return;
        if (depth++ == 0) start = System.nanoTime();
    }

    public static void end(Object loop) {
        if (!counts(loop) || depth == 0) return;
        if (--depth == 0) TickProfiler.add(TickProfiler.R_CHUNK_WAIT, System.nanoTime() - start);
    }
}
