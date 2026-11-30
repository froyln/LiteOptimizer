package dev.froyln.liteoptimizer.mixin.boot.smooth_boot_threads;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.BootScheduler;

/**
 * Lowers the client thread's priority during {@link Minecraft#init} and restores it once startup
 * (including LiteLoader's priority-1000 {@code onStartupComplete} hook) finishes.
 */
@Mixin(value = Minecraft.class, priority = 1100)
public abstract class MinecraftInitPriorityMixin {
    @Inject(method = "init", at = @At("HEAD"))
    private void liteoptimizer$enterBootPriority(CallbackInfo ci) {
        BootScheduler.enterBootPriority();
    }

    @Inject(method = "init", at = @At("RETURN"))
    private void liteoptimizer$exitBootPriority(CallbackInfo ci) {
        BootScheduler.exitBootPriority();
    }
}
