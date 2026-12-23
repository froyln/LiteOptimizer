package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import dev.froyln.liteoptimizer.memory.CachedTextureCleanup;

import net.minecraft.client.renderer.BannerTextures;
import net.minecraft.client.renderer.texture.LayeredColorMaskTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(BannerTextures.Cache.class)
public abstract class BannerTextureMixin {
    @Redirect(method = "freeCacheSlot", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureManager;deleteTexture(Lnet/minecraft/util/ResourceLocation;)V"))
    private void liteoptimizer$releasePattern(TextureManager manager, ResourceLocation location) {
        // Vanilla deleteTexture frees the GL id but keeps the expired pattern layers registered.
        CachedTextureCleanup.release(manager, location, LayeredColorMaskTexture.class);
    }
}
