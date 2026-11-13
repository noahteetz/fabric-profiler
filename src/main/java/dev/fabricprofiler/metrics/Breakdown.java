package dev.fabricprofiler.metrics;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tick time per entity type and per block entity type for one time slot
 * (one second, one minute or a single lag spike tick).
 * All times are average milliseconds per tick, counts are average ticking instances.
 */
public final class Breakdown {
    public record EntityStat(String id, double count, double ms, double aiMs) {}
    public record BlockEntityStat(String id, double count, double ms) {}

    public final long time;
    public final List<EntityStat> entities;
    public final List<BlockEntityStat> blockEntities;

    public Breakdown(long time, List<EntityStat> entities, List<BlockEntityStat> blockEntities) {
        this.time = time;
        this.entities = entities;
        this.blockEntities = blockEntities;
    }

    /** Averages several slots (each slot weighted equally) and keeps the top {@code limit} of each list. */
    public static Breakdown average(long time, List<Breakdown> slots, int limit) {
        Map<String, double[]> ent = new HashMap<>();
        Map<String, double[]> be = new HashMap<>();
        for (Breakdown b : slots) {
            for (EntityStat e : b.entities) {
                double[] a = ent.computeIfAbsent(e.id, k -> new double[3]);
                a[0] += e.count; a[1] += e.ms; a[2] += e.aiMs;
            }
            for (BlockEntityStat e : b.blockEntities) {
                double[] a = be.computeIfAbsent(e.id, k -> new double[2]);
                a[0] += e.count; a[1] += e.ms;
            }
        }
        int n = Math.max(1, slots.size());
        List<EntityStat> entities = new ArrayList<>(ent.size());
        ent.forEach((id, a) -> entities.add(new EntityStat(id, a[0] / n, a[1] / n, a[2] / n)));
        List<BlockEntityStat> blockEntities = new ArrayList<>(be.size());
        be.forEach((id, a) -> blockEntities.add(new BlockEntityStat(id, a[0] / n, a[1] / n)));
        return new Breakdown(time, top(entities, Comparator.comparingDouble(EntityStat::ms), limit),
                top(blockEntities, Comparator.comparingDouble(BlockEntityStat::ms), limit));
    }

    static <T> List<T> top(List<T> list, Comparator<T> by, int limit) {
        list.sort(by.reversed());
        return list.size() > limit ? new ArrayList<>(list.subList(0, limit)) : list;
    }
}
