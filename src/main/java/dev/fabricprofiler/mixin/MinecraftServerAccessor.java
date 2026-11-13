package dev.fabricprofiler.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.server.MinecraftServer;

@Mixin(MinecraftServer.class)
public interface MinecraftServerAccessor {
    @Invoker("pauseWhenEmptySeconds")
    int fabricprofiler$pauseWhenEmptySeconds();
}
