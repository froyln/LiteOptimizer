package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import java.util.Arrays;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.IResourceManager;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * BadOptimizations-style lightmap upload deduplication: skips {@code glTexSubImage2D} in
 * {@link DynamicTexture#updateDynamicTexture} when {@code lightmapColors} is bit-identical to the
 * previous upload, without cancelling {@code updateLightmap} so mod hooks (e.g. KisdeTweaks
 * {@code FAKE_NIGHT_VISION}) still execute every update.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererLightmapMixin {
    @Shadow @Final
    private int[] lightmapColors;

    private int[] liteoptimizer$lastLightmap;

    @Redirect(
        method = "updateLightmap",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/DynamicTexture;updateDynamicTexture()V"
        )
    )
    private void liteoptimizer$uploadLightmapIfChanged(DynamicTexture lightmapTexture) {
        int[] current = this.lightmapColors;
        int[] prev = this.liteoptimizer$lastLightmap;
        if (prev != null && Arrays.equals(prev, current)) {
            return;
        }
        lightmapTexture.updateDynamicTexture();
        if (prev == null || prev.length != current.length) {
            prev = new int[current.length];
            this.liteoptimizer$lastLightmap = prev;
        }
        System.arraycopy(current, 0, prev, 0, current.length);
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$invalidateLightmapCache(IResourceManager resourceManager, CallbackInfo ci) {
        this.liteoptimizer$lastLightmap = null;
    }
}
