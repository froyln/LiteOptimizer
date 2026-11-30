package dev.froyln.liteoptimizer.mixin.dev.bootbench;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.dev.BootBench;

/** Dev-only boot timer on {@link Minecraft#init} (active only with {@code -Dliteoptimizer.bootbench}). */
@Mixin(value = Minecraft.class, priority = 1200)
public abstract class MinecraftBootBenchMixin {
    @Inject(method = "init", at = @At("HEAD"))
    private void liteoptimizer$bootBenchStart(CallbackInfo ci) {
        BootBench.onInitStart();
    }

    @Inject(method = "init", at = @At("RETURN"))
    private void liteoptimizer$bootBenchEnd(CallbackInfo ci) {
        BootBench.onInitEnd();
    }
}
