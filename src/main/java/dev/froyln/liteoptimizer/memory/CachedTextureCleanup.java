package dev.froyln.liteoptimizer.memory;

import dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup.TextureMapAccessor;

import java.util.Map;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;

public final class CachedTextureCleanup {
    private CachedTextureCleanup() {}

    public static void release(TextureManager manager, ResourceLocation location, Class<? extends AbstractTexture> type) {
        Map<ResourceLocation, ITextureObject> textures = ((TextureMapAccessor) manager).liteoptimizer$getTextures();
        ITextureObject texture = textures.get(location);
        if (texture != TextureUtil.MISSING_TEXTURE && !type.isInstance(texture)) {
            manager.deleteTexture(location);
            return;
        }
        textures.remove(location);
        if (texture == TextureUtil.MISSING_TEXTURE) return;
        for (ITextureObject other : textures.values()) {
            if (other == texture) return;
        }
        ((AbstractTexture) texture).deleteGlTexture();
    }
}
