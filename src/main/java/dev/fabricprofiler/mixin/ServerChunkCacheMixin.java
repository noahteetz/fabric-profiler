package dev.fabricprofiler.mixin;

import java.util.function.Consumer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.fabricprofiler.metrics.TickProfiler;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;

@Mixin(ServerChunkCache.class)
abstract class ServerChunkCacheMixin {
    @Unique
    private static int fabricprofiler$waitDepth;
    @Unique
    private static long fabricprofiler$waitStart;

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

    // Main thread blocked until a chunk is loaded/generated synchronously.
    @Inject(method = "getChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V"))
    private void fabricprofiler$waitStart(CallbackInfoReturnable<ChunkAccess> cir) {
        if (!TickProfiler.onServerThread()) return;
        if (fabricprofiler$waitDepth++ == 0) fabricprofiler$waitStart = System.nanoTime();
    }

    @Inject(method = "getChunk", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/server/level/ServerChunkCache$MainThreadExecutor;managedBlock(Ljava/util/function/BooleanSupplier;)V"))
    private void fabricprofiler$waitEnd(CallbackInfoReturnable<ChunkAccess> cir) {
        if (!TickProfiler.onServerThread() || fabricprofiler$waitDepth == 0) return;
        if (--fabricprofiler$waitDepth == 0) {
            TickProfiler.add(TickProfiler.R_CHUNK_WAIT, System.nanoTime() - fabricprofiler$waitStart);
        }
    }
}
