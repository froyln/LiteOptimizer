package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import dev.froyln.liteoptimizer.memory.CachedTextureCleanup;

import net.minecraft.client.gui.MapItemRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MapItemRenderer.class)
public abstract class MapItemRendererMixin {
    @Redirect(method = "clearLoadedMaps", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureManager;deleteTexture(Lnet/minecraft/util/ResourceLocation;)V"))
    private void liteoptimizer$releaseMapTexture(TextureManager manager, ResourceLocation location) {
        // Vanilla deleteTexture frees the GL id but keeps the 128x128 pixel array registered.
        CachedTextureCleanup.release(manager, location, DynamicTexture.class);
    }
}
