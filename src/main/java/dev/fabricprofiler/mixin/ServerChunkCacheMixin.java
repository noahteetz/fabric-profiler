package dev.fabricprofiler.mixin;

import java.util.function.Consumer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.fabricprofiler.metrics.TickProfiler;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.chunk.LevelChunk;

@Mixin(ServerChunkCache.class)
abstract class ServerChunkCacheMixin {
    /** Natural spawning, custom spawners (phantoms, patrols, ...) and random ticks. */
    @WrapMethod(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;)V")
    private void fabricprofiler$timeTickChunks(ProfilerFiller profiler, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(profiler);
        } finally {
            TickProfiler.add(TickProfiler.R_TICK_CHUNKS, System.nanoTime() - start);
        }
    }

    /** Random ticks: crop growth, leaf decay, ice/snow, lightning (inside tickChunks). */
    @WrapOperation(method = "tickChunks(Lnet/minecraft/util/profiling/ProfilerFiller;)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ChunkMap;forEachBlockTickingChunk(Ljava/util/function/Consumer;)V"))
    private void fabricprofiler$timeRandomTicks(ChunkMap map, Consumer<LevelChunk> action, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(map, action);
        } finally {
            TickProfiler.add(TickProfiler.R_RANDOM_TICKS, System.nanoTime() - start);
        }
    }
}
