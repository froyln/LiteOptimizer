package dev.froyln.liteoptimizer.mixin.boot.fast_media_decode;

import java.net.URL;

import dev.froyln.liteoptimizer.boot.SoundPredecoder;
import net.minecraft.client.audio.SoundManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Reuses cached sound {@link URL}s and bounded in-memory {@code .ogg} byte arrays across plays,
 * clearing both caches on sound system reload/unload so resource-pack swaps stay immediate.
 */
@Mixin(SoundManager.class)
public abstract class SoundManagerPredecodeMixin {
    @Inject(method = "getURLForSoundResource", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$cachedSoundUrl(ResourceLocation p_148612_0_, CallbackInfoReturnable<URL> cir) {
        cir.setReturnValue(SoundPredecoder.getCachedSoundUrl(p_148612_0_));
    }

    @Inject(method = "reloadSoundSystem", at = @At("HEAD"))
    private void liteoptimizer$clearOnReload(CallbackInfo ci) {
        SoundPredecoder.clearCache();
    }

    @Inject(method = "unloadSoundSystem", at = @At("HEAD"))
    private void liteoptimizer$clearOnUnload(CallbackInfo ci) {
        SoundPredecoder.clearCache();
    }
}
