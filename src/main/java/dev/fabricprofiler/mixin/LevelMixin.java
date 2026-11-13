package dev.fabricprofiler.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.fabricprofiler.metrics.TickProfiler;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;

/** Tick time per block entity type (hoppers, furnaces, ...). */
@Mixin(Level.class)
abstract class LevelMixin {
    @WrapOperation(method = "tickBlockEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"))
    private void fabricprofiler$timeBlockEntity(TickingBlockEntity ticker, Operation<Void> original) {
        if (!TickProfiler.onServerThread()) {
            original.call(ticker);
            return;
        }
        long start = System.nanoTime();
        try {
            original.call(ticker);
        } finally {
            TickProfiler.addBlockEntity(ticker.getType(), System.nanoTime() - start);
        }
    }
}
