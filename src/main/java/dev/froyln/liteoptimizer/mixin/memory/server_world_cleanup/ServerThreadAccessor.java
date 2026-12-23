package dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup;

import net.minecraft.server.MinecraftServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecraftServer.class)
public interface ServerThreadAccessor {
    @Accessor("serverThread")
    Thread liteoptimizer$getServerThread();
}
