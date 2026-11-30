package dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.BootReloadDeferrer;

/**
 * Safety flush after LiteLoader's priority-1000 {@code onStartupComplete()}: reloads any deferred
 * listener that was not already invoked by LiteLoader.
 */
@Mixin(value = Minecraft.class, priority = 1100)
public abstract class MinecraftInitDeferAfterMixin {
    @Shadow
    private IReloadableResourceManager resourceManager;

    @Inject(method = "init", at = @At("RETURN"))
    private void liteoptimizer$endDefer(CallbackInfo ci) {
        BootReloadDeferrer.endInit(this.resourceManager);
    }
}
