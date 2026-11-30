package dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload;

import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.resources.IResourceManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.BootReloadDeferrer;

/** Tracks direct {@link SoundHandler#onResourceManagerReload} calls from LiteLoader's inhibitor. */
@Mixin(SoundHandler.class)
public abstract class SoundHandlerDeferMixin {
    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$markSoundReloaded(IResourceManager resourceManager, CallbackInfo ci) {
        BootReloadDeferrer.markReloaded((SoundHandler) (Object) this);
    }
}
