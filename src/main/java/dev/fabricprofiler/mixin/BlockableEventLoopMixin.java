package dev.fabricprofiler.mixin;

import java.util.function.BooleanSupplier;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.fabricprofiler.metrics.ChunkWait;
import net.minecraft.util.thread.BlockableEventLoop;

/**
 * Main thread blocked until a chunk is loaded/generated synchronously. Measured where the chunk
 * cache's executor blocks rather than inside {@code ServerChunkCache.getChunk}: Lithium overwrites
 * that method, and nothing may inject into an overwritten method.
 */
@Mixin(BlockableEventLoop.class)
abstract class BlockableEventLoopMixin {
    @Inject(method = "managedBlock", at = @At("HEAD"))
    private void fabricprofiler$waitStart(BooleanSupplier condition, CallbackInfo ci) {
        ChunkWait.start(this);
    }

    @Inject(method = "managedBlock", at = @At("RETURN"))
    private void fabricprofiler$waitEnd(BooleanSupplier condition, CallbackInfo ci) {
        ChunkWait.end(this);
    }
}
