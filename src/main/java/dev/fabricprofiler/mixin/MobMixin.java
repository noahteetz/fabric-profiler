package dev.fabricprofiler.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.fabricprofiler.metrics.TickProfiler;
import net.minecraft.world.entity.Mob;

/** Mob AI: goal selectors, sensing, navigation and brains (villagers, piglins, ...). */
@Mixin(Mob.class)
abstract class MobMixin {
    @WrapMethod(method = "serverAiStep")
    private void fabricprofiler$timeAi(Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call();
        } finally {
            TickProfiler.addMobAi(((Mob) (Object) this).getType(), System.nanoTime() - start);
        }
    }
}
