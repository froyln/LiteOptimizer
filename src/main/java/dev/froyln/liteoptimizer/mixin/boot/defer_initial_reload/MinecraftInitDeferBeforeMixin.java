package dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.BootReloadDeferrer;

/**
 * Starts initial-reload deferral at {@code Minecraft.init()} HEAD and ends deferral right before
 * LiteLoader's priority-1000 {@code onStartupComplete()} hook runs the real reload with all mod
 * resource packs registered.
 */
@Mixin(value = Minecraft.class, priority = 900)
public abstract class MinecraftInitDeferBeforeMixin {
    @Inject(method = "init", at = @At("HEAD"))
    private void liteoptimizer$beginDefer(CallbackInfo ci) {
        BootReloadDeferrer.beginInit();
    }

    @Inject(method = "init", at = @At("RETURN"))
    private void liteoptimizer$beforeStartupComplete(CallbackInfo ci) {
        BootReloadDeferrer.beforeStartupComplete();
    }
}
