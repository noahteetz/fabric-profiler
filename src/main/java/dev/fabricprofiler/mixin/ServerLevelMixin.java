package dev.fabricprofiler.mixin;

import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.fabricprofiler.metrics.TickProfiler;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import net.minecraft.world.ticks.LevelTicks;

/** Splits ServerLevel.tick into its parts. */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    /** Scheduled block and fluid ticks (redstone components, water, lava, ...). Both calls. */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/ticks/LevelTicks;tick(JILjava/util/function/BiConsumer;)V"))
    private void fabricprofiler$timeScheduledTicks(LevelTicks<?> ticks, long gameTime, int max, BiConsumer<?, ?> runner,
                                                   Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(ticks, gameTime, max, runner);
        } finally {
            TickProfiler.add(TickProfiler.R_SCHEDULED, System.nanoTime() - start);
        }
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;runBlockEvents()V"))
    private void fabricprofiler$timeBlockEvents(ServerLevel level, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(level);
        } finally {
            TickProfiler.add(TickProfiler.R_BLOCK_EVENTS, System.nanoTime() - start);
        }
    }

    /** Chunk system: ticket updates, loading/unloading, saving, plus spawning and random ticks (split out separately). */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerChunkCache;tick(Ljava/util/function/BooleanSupplier;Z)V"))
    private void fabricprofiler$timeChunkSource(ServerChunkCache chunks, BooleanSupplier hasTimeLeft, boolean tickChunks,
                                                Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(chunks, hasTimeLeft, tickChunks);
        } finally {
            TickProfiler.add(TickProfiler.R_CHUNK_SOURCE, System.nanoTime() - start);
        }
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/entity/EntityTickList;forEach(Ljava/util/function/Consumer;)V"))
    private void fabricprofiler$timeEntities(EntityTickList list, Consumer<Entity> action, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(list, action);
        } finally {
            TickProfiler.add(TickProfiler.R_ENTITIES, System.nanoTime() - start);
        }
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;tickBlockEntities()V"))
    private void fabricprofiler$timeBlockEntities(ServerLevel level, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(level);
        } finally {
            TickProfiler.add(TickProfiler.R_BLOCK_ENTITIES, System.nanoTime() - start);
        }
    }

    /** Entity section loading/unloading/saving. Counted as chunk management. */
    @WrapOperation(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/entity/PersistentEntitySectionManager;tick()V"))
    private void fabricprofiler$timeEntityManager(PersistentEntitySectionManager<?> manager, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(manager);
        } finally {
            TickProfiler.add(TickProfiler.R_ENTITY_MANAGER, System.nanoTime() - start);
        }
    }

    /** Per entity type (passengers are counted with their vehicle). */
    @WrapMethod(method = "tickNonPassenger")
    private void fabricprofiler$timeEntity(Entity entity, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(entity);
        } finally {
            TickProfiler.addEntity(entity.getType(), System.nanoTime() - start);
        }
    }
}
