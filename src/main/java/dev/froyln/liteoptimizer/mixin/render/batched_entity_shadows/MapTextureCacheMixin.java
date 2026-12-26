package dev.froyln.liteoptimizer.mixin.render.batched_entity_shadows;

import net.minecraft.client.gui.MapItemRenderer;
import net.minecraft.world.storage.MapData;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.MapTextureCache;

/**
 * Skips redundant 128x128 map texture conversions and GPU uploads when map bytes did not change.
 */
@Mixin(MapItemRenderer.class)
public abstract class MapTextureCacheMixin {
    @Inject(
        method = "updateMapTexture(Lnet/minecraft/world/storage/MapData;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$skipUnchangedMapUpload(MapData mapdataIn, CallbackInfo ci) {
        if (MapTextureCache.shouldSkipUpload(mapdataIn)) {
            ci.cancel();
        }
    }

    @Inject(method = "clearLoadedMaps()V", at = @At("HEAD"))
    private void liteoptimizer$clearMapTextureCache(CallbackInfo ci) {
        MapTextureCache.clear();
    }
}
