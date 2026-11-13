package dev.fabricprofiler.mixin;

import java.util.function.BooleanSupplier;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;

import dev.fabricprofiler.metrics.TickProfiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerFunctionManager;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.players.PlayerList;

@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    /** The whole tick: this is the MSPT. */
    @WrapMethod(method = "tickServer")
    private void fabricprofiler$timeTick(BooleanSupplier hasTimeLeft, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(hasTimeLeft);
        } finally {
            TickProfiler.endTick((MinecraftServer) (Object) this, System.nanoTime() - start);
        }
    }

    @WrapMethod(method = "tickConnection")
    private void fabricprofiler$timeConnection(Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call();
        } finally {
            TickProfiler.add(TickProfiler.R_NETWORK, System.nanoTime() - start);
        }
    }

    @WrapMethod(method = "autoSave")
    private void fabricprofiler$timeAutoSave(Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call();
        } finally {
            TickProfiler.add(TickProfiler.R_AUTOSAVE, System.nanoTime() - start);
        }
    }

    /** Time per dimension. */
    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;tick(Ljava/util/function/BooleanSupplier;)V"))
    private void fabricprofiler$timeLevel(ServerLevel level, BooleanSupplier hasTimeLeft, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(level, hasTimeLeft);
        } finally {
            TickProfiler.addLevel(level.dimension(), System.nanoTime() - start);
        }
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/ServerFunctionManager;tick()V"))
    private void fabricprofiler$timeFunctions(ServerFunctionManager functions, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(functions);
        } finally {
            TickProfiler.add(TickProfiler.R_DATAPACKS, System.nanoTime() - start);
        }
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/players/PlayerList;tick()V"))
    private void fabricprofiler$timePlayerList(PlayerList players, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(players);
        } finally {
            TickProfiler.add(TickProfiler.R_NETWORK, System.nanoTime() - start);
        }
    }

    @WrapOperation(method = "tickChildren", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/PlayerChunkSender;sendNextChunks(Lnet/minecraft/server/level/ServerPlayer;)V"))
    private void fabricprofiler$timeChunkSending(PlayerChunkSender sender, ServerPlayer player, Operation<Void> original) {
        long start = System.nanoTime();
        try {
            original.call(sender, player);
        } finally {
            TickProfiler.add(TickProfiler.R_NETWORK, System.nanoTime() - start);
        }
    }
}
