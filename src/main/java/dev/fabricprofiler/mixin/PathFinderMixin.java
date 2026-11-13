package dev.fabricprofiler.mixin;

import java.util.Set;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import dev.fabricprofiler.metrics.TickProfiler;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.level.pathfinder.PathFinder;

/** A* path searches (the expensive part of mob navigation). */
@Mixin(PathFinder.class)
abstract class PathFinderMixin {
    @WrapMethod(method = "findPath(Lnet/minecraft/world/level/PathNavigationRegion;Lnet/minecraft/world/entity/Mob;Ljava/util/Set;FIF)Lnet/minecraft/world/level/pathfinder/Path;")
    private Path fabricprofiler$timePath(PathNavigationRegion region, Mob mob, Set<BlockPos> targets, float maxRange,
                                         int reachRange, float maxVisitedNodesMultiplier, Operation<Path> original) {
        long start = System.nanoTime();
        try {
            return original.call(region, mob, targets, maxRange, reachRange, maxVisitedNodesMultiplier);
        } finally {
            TickProfiler.add(TickProfiler.R_PATHFINDING, System.nanoTime() - start);
        }
    }
}
