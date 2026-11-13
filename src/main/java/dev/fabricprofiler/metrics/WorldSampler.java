package dev.fabricprofiler.metrics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.fabricprofiler.mixin.LevelAccessor;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

/** Reads world state (chunks, entities, players). Must run on the server thread. */
public final class WorldSampler {
    public record Dimension(String id, int chunks, int chunksTicking, int chunksView, int chunksSim, int chunksForced,
                            int entities, int blockEntities, int players, double msPerTick) {}

    public record PlayerInfo(String name, String dimension, int chunkX, int chunkZ) {}

    public record TypeCount(String id, int count) {}

    public record Result(List<Dimension> dimensions, List<PlayerInfo> players, List<TypeCount> entityCounts) {}

    public Result sample(MinecraftServer server, double[] v, Map<ResourceKey<Level>, Double> levelMs, boolean withNames) {
        int serverView = server.getPlayerList().getViewDistance();
        int serverSim = server.getPlayerList().getSimulationDistance();

        List<Dimension> dims = new ArrayList<>();
        List<PlayerInfo> players = new ArrayList<>();
        Map<EntityType<?>, int[]> typeCounts = new HashMap<>();
        int totalPlayers = 0, totalChunks = 0, totalTicking = 0, totalView = 0, totalSim = 0, totalForced = 0, totalBe = 0;
        int monster = 0, animal = 0, water = 0, ambient = 0, villager = 0, item = 0, other = 0;

        for (ServerLevel level : server.getAllLevels()) {
            String dimId = level.dimension().identifier().toString();
            List<ServerPlayer> levelPlayers = level.players();

            // Chunks the players can see (view distance) and simulate (simulation distance),
            // as the union of the squares around each player.
            LongOpenHashSet view = new LongOpenHashSet();
            LongOpenHashSet sim = new LongOpenHashSet();
            for (ServerPlayer p : levelPlayers) {
                ChunkPos pos = p.chunkPosition();
                int vd = Math.max(2, Math.min(serverView, p.requestedViewDistance()));
                addSquare(view, pos.x(), pos.z(), vd);
                addSquare(sim, pos.x(), pos.z(), Math.min(vd, serverSim));
                if (withNames) players.add(new PlayerInfo(p.getName().getString(), dimId, pos.x(), pos.z()));
            }

            int entities = 0;
            for (Entity e : level.getAllEntities()) {
                if (e == null) continue;
                entities++;
                EntityType<?> type = e.getType();
                typeCounts.computeIfAbsent(type, k -> new int[1])[0]++;
                if (e instanceof AbstractVillager) { villager++; continue; }
                if (e instanceof ItemEntity) { item++; continue; }
                switch (type.getCategory().name()) {
                    case "MONSTER" -> monster++;
                    case "CREATURE", "AXOLOTLS" -> animal++;
                    case "WATER_CREATURE", "WATER_AMBIENT", "UNDERGROUND_WATER_CREATURE" -> water++;
                    case "AMBIENT" -> ambient++;
                    default -> other++;
                }
            }

            int chunks = level.getChunkSource().getLoadedChunksCount();
            int[] ticking = {0};
            level.getChunkSource().chunkMap.getDistanceManager().forEachEntityTickingChunk(pos -> ticking[0]++);
            int forced = level.getForceLoadedChunks().size();
            int be = ((LevelAccessor) level).fabricprofiler$blockEntityTickers().size();
            dims.add(new Dimension(dimId, chunks, ticking[0], view.size(), sim.size(), forced, entities, be,
                    levelPlayers.size(), levelMs.getOrDefault(level.dimension(), 0.0)));

            totalPlayers += levelPlayers.size();
            totalChunks += chunks;
            totalTicking += ticking[0];
            totalView += view.size();
            totalSim += sim.size();
            totalForced += forced;
            totalBe += be;
        }

        v[Field.PLAYERS.ordinal()] = totalPlayers;
        v[Field.CHUNKS.ordinal()] = totalChunks;
        v[Field.CHUNKS_TICKING.ordinal()] = totalTicking;
        v[Field.CHUNKS_VIEW.ordinal()] = totalView;
        v[Field.CHUNKS_SIM.ordinal()] = totalSim;
        v[Field.CHUNKS_FORCED.ordinal()] = totalForced;
        v[Field.ENTITIES.ordinal()] = monster + animal + water + ambient + villager + item + other;
        v[Field.ENT_MONSTER.ordinal()] = monster;
        v[Field.ENT_ANIMAL.ordinal()] = animal;
        v[Field.ENT_WATER.ordinal()] = water;
        v[Field.ENT_AMBIENT.ordinal()] = ambient;
        v[Field.ENT_VILLAGER.ordinal()] = villager;
        v[Field.ENT_ITEM.ordinal()] = item;
        v[Field.ENT_OTHER.ordinal()] = other;
        v[Field.BLOCK_ENTITIES.ordinal()] = totalBe;

        List<TypeCount> counts = new ArrayList<>(typeCounts.size());
        typeCounts.forEach((type, c) -> counts.add(new TypeCount(EntityType.getKey(type).toString(), c[0])));
        counts.sort((a, b) -> Integer.compare(b.count(), a.count()));
        return new Result(dims, players, counts.size() > 30 ? new ArrayList<>(counts.subList(0, 30)) : counts);
    }

    private static void addSquare(LongOpenHashSet set, int cx, int cz, int r) {
        for (int x = cx - r; x <= cx + r; x++) {
            for (int z = cz - r; z <= cz + r; z++) {
                set.add(ChunkPos.pack(x, z));
            }
        }
    }
}
