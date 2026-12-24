package dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup;

import dev.froyln.liteoptimizer.memory.ServerWorldCleanup;

import net.minecraft.command.ICommandManager;
import net.minecraft.server.MinecraftServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @Shadow public abstract ICommandManager getCommandManager();

    @Inject(method = "stopServer", at = @At("RETURN"))
    private void liteoptimizer$releaseCommandListener(CallbackInfo ci) {
        // A replacement server or a mod may already own the global listener.
        ServerWorldCleanup.releaseCommandListener(this.getCommandManager());
    }
}
