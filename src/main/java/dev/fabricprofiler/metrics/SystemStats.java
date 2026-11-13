package dev.fabricprofiler.metrics;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.MemoryUsage;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import dev.fabricprofiler.FabricProfiler;
import oshi.SystemInfo;
import oshi.hardware.CentralProcessor;

/**
 * JVM and OS numbers: memory, CPU (total, per core, main thread, per thread), GC, threads.
 * Measured once per second on its own daemon thread so OS calls never slow down the server tick;
 * the server thread only copies the latest snapshot.
 */
public final class SystemStats {
    public record ThreadCpu(String name, double cpu) {}

    /** One measurement. Percent values are 0-100 (per core for threads, of the whole machine for cpu). */
    public record Snapshot(double[] values, double[] cores, List<ThreadCpu> threads) {}

    private final MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
    private final ThreadMXBean threadBean = ManagementFactory.getThreadMXBean();
    private final List<GarbageCollectorMXBean> gcs = ManagementFactory.getGarbageCollectorMXBeans();
    private final com.sun.management.OperatingSystemMXBean os;
    private CentralProcessor processor;
    private long[][] lastCoreTicks;
    private int coreSkip;

    private final long serverThreadId;
    private long lastGcCount = -1;
    private long lastGcTime;
    private long lastNanos;
    private final Map<Long, Long> lastThreadCpu = new HashMap<>();
    private final Map<Long, String> threadNames = new HashMap<>();

    private volatile Snapshot latest = new Snapshot(new double[Field.COUNT], new double[0], List.of());
    private ScheduledExecutorService executor;

    public SystemStats(Thread serverThread) {
        java.lang.management.OperatingSystemMXBean bean = ManagementFactory.getOperatingSystemMXBean();
        os = bean instanceof com.sun.management.OperatingSystemMXBean sun ? sun : null;
        serverThreadId = serverThread.threadId();
        try {
            if (threadBean.isThreadCpuTimeSupported() && !threadBean.isThreadCpuTimeEnabled()) {
                threadBean.setThreadCpuTimeEnabled(true);
            }
        } catch (Exception e) {
            FabricProfiler.LOGGER.warn("Thread CPU time is not available: {}", e.toString());
        }
    }

    public void start() {
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "fabric-profiler-system");
            t.setDaemon(true);
            return t;
        });
        executor.execute(() -> {
            try {
                processor = new SystemInfo().getHardware().getProcessor();
                lastCoreTicks = processor.getProcessorCpuLoadTicks();
            } catch (Throwable t) {
                FabricProfiler.LOGGER.warn("Per-core CPU usage is not available on this system: {}", t.toString());
                processor = null;
            }
        });
        executor.scheduleAtFixedRate(this::measure, 1, 1, TimeUnit.SECONDS);
    }

    public void stop() {
        if (executor != null) executor.shutdownNow();
    }

    public int cores() {
        return Runtime.getRuntime().availableProcessors();
    }

    public long totalSystemMemory() {
        return os != null ? os.getTotalMemorySize() : -1;
    }

    public Snapshot latest() {
        return latest;
    }

    /** Copies the latest system values into {@code v}. */
    public void fill(double[] v) {
        double[] s = latest.values;
        for (Field f : new Field[]{Field.HEAP_USED, Field.HEAP_USED_MAX, Field.HEAP_COMMITTED, Field.HEAP_MAX,
                Field.CPU_PROCESS, Field.CPU_SYSTEM, Field.CPU_CORE_MAX, Field.MAIN_THREAD_CPU,
                Field.GC_COUNT, Field.GC_TIME, Field.THREADS}) {
            v[f.ordinal()] = s[f.ordinal()];
        }
    }

    private void measure() {
        try {
            double[] v = new double[Field.COUNT];
            MemoryUsage heap = memory.getHeapMemoryUsage();
            double used = heap.getUsed() / 1048576.0;
            v[Field.HEAP_USED.ordinal()] = used;
            v[Field.HEAP_USED_MAX.ordinal()] = used;
            v[Field.HEAP_COMMITTED.ordinal()] = heap.getCommitted() / 1048576.0;
            v[Field.HEAP_MAX.ordinal()] = (heap.getMax() > 0 ? heap.getMax() : heap.getCommitted()) / 1048576.0;

            if (os != null) {
                v[Field.CPU_PROCESS.ordinal()] = clampPercent(os.getProcessCpuLoad());
                v[Field.CPU_SYSTEM.ordinal()] = clampPercent(os.getCpuLoad());
            }

            double[] cores = latest.cores;
            if (processor != null && --coreSkip <= 0) {
                try {
                    // One OS query per measurement; load = busy ticks / all ticks since the last query.
                    long started = System.nanoTime();
                    long[][] ticks = processor.getProcessorCpuLoadTicks();
                    long took = System.nanoTime() - started;
                    cores = new double[ticks.length];
                    for (int i = 0; i < ticks.length && i < lastCoreTicks.length; i++) {
                        long total = 0, idle = 0;
                        for (int k = 0; k < ticks[i].length; k++) total += ticks[i][k] - lastCoreTicks[i][k];
                        idle += ticks[i][CentralProcessor.TickType.IDLE.getIndex()] - lastCoreTicks[i][CentralProcessor.TickType.IDLE.getIndex()];
                        idle += ticks[i][CentralProcessor.TickType.IOWAIT.getIndex()] - lastCoreTicks[i][CentralProcessor.TickType.IOWAIT.getIndex()];
                        cores[i] = total > 0 ? clampPercent(1.0 - (double) idle / total) : 0;
                    }
                    lastCoreTicks = ticks;
                    // Slow on some systems (e.g. Windows with broken perf counters): query less often.
                    coreSkip = took > 30_000_000L ? 5 : took > 10_000_000L ? 2 : 1;
                } catch (Throwable t) {
                    processor = null;
                }
            }
            double maxCore = 0;
            for (double c : cores) maxCore = Math.max(maxCore, c);
            v[Field.CPU_CORE_MAX.ordinal()] = maxCore;

            long now = System.nanoTime();
            double seconds = lastNanos == 0 ? 1 : Math.max(0.001, (now - lastNanos) / 1e9);

            long count = 0, time = 0;
            for (GarbageCollectorMXBean gc : gcs) {
                count += Math.max(0, gc.getCollectionCount());
                time += Math.max(0, gc.getCollectionTime());
            }
            if (lastGcCount >= 0) {
                v[Field.GC_COUNT.ordinal()] = (count - lastGcCount) / seconds;
                v[Field.GC_TIME.ordinal()] = (time - lastGcTime) / seconds;
            }
            lastGcCount = count;
            lastGcTime = time;

            List<ThreadCpu> threads = measureThreads(seconds, v);
            v[Field.THREADS.ordinal()] = threadBean.getThreadCount();
            lastNanos = now;

            latest = new Snapshot(v, cores, threads);
        } catch (Throwable t) {
            FabricProfiler.LOGGER.debug("System measurement failed", t);
        }
    }

    /** CPU usage per thread since the last call, in percent of one core. Sets MAIN_THREAD_CPU. */
    private List<ThreadCpu> measureThreads(double seconds, double[] v) {
        if (!threadBean.isThreadCpuTimeSupported()) return List.of();
        long[] ids = threadBean.getAllThreadIds();
        List<Long> unknown = new ArrayList<>();
        for (long id : ids) if (!threadNames.containsKey(id)) unknown.add(id);
        if (!unknown.isEmpty()) {
            ThreadInfo[] infos = threadBean.getThreadInfo(unknown.stream().mapToLong(Long::longValue).toArray(), 0);
            for (ThreadInfo info : infos) if (info != null) threadNames.put(info.getThreadId(), info.getThreadName());
        }

        boolean first = lastThreadCpu.isEmpty();
        Map<Long, Long> current = new HashMap<>();
        List<ThreadCpu> result = new ArrayList<>();
        for (long id : ids) {
            long cpu = threadBean.getThreadCpuTime(id);
            if (cpu < 0) continue;
            current.put(id, cpu);
            Long prev = lastThreadCpu.get(id);
            if (prev == null || first) continue;
            double pct = Math.min(100, (cpu - prev) / 1e9 / seconds * 100);
            if (id == serverThreadId) v[Field.MAIN_THREAD_CPU.ordinal()] = pct;
            result.add(new ThreadCpu(threadNames.getOrDefault(id, "#" + id), pct));
        }
        lastThreadCpu.clear();
        lastThreadCpu.putAll(current);
        threadNames.keySet().retainAll(current.keySet());

        // Group pools like "Worker-Main-12" so the list stays readable.
        Map<String, double[]> grouped = new HashMap<>();
        for (ThreadCpu t : result) {
            String key = t.name().replaceAll("[-#\\s]*\\d+$", "");
            double[] a = grouped.computeIfAbsent(key, k -> new double[2]);
            a[0] += t.cpu();
            a[1]++;
        }
        List<ThreadCpu> out = new ArrayList<>();
        grouped.forEach((name, a) -> out.add(new ThreadCpu(a[1] > 1 ? name + " (×" + (int) a[1] + ")" : name, a[0])));
        out.sort((a, b) -> Double.compare(b.cpu(), a.cpu()));
        return out.size() > 12 ? new ArrayList<>(out.subList(0, 12)) : out;
    }

    private static double clampPercent(double load) {
        return load < 0 ? 0 : Math.min(100, load * 100);
    }
}
