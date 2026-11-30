package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import net.minecraft.client.Minecraft;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.memory.GpuResourceCleaner;

/** Drains any GC'd orphaned GL handles safely on the OpenGL render thread once per frame. */
@Mixin(Minecraft.class)
public abstract class MinecraftGpuDrainMixin {
    @Inject(method = "runGameLoop", at = @At("HEAD"))
    private void liteoptimizer$drainOrphanedGlResources(CallbackInfo ci) {
        GpuResourceCleaner.drainOnRenderThread();
    }
}
