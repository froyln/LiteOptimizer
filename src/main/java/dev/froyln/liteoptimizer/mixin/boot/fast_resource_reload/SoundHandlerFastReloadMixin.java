package dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload;

import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.audio.SoundManager;
import net.minecraft.client.resources.IResourceManager;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.SoundReloadBridge;
import dev.froyln.liteoptimizer.boot.SoundReloadOptimizer;

/**
 * Skips sound reload only when the engine is running and neither the sound definitions nor
 * the availability of their referenced sound files has changed.
 */
@Mixin(SoundHandler.class)
public abstract class SoundHandlerFastReloadMixin {
    @Shadow @Final
    private SoundManager sndManager;

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipUnchangedSoundReload(IResourceManager resourceManager, CallbackInfo ci) {
        if (SoundReloadOptimizer.shouldSkipReload(resourceManager, SoundReloadBridge.isSoundSystemLoaded(this.sndManager))) {
            ci.cancel();
        }
    }

    @Inject(method = "onResourceManagerReload", at = @At("RETURN"))
    private void liteoptimizer$commitSoundReload(IResourceManager resourceManager, CallbackInfo ci) {
        SoundReloadOptimizer.markReloadSucceeded();
    }
}
