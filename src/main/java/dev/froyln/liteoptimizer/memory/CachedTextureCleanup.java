package dev.froyln.liteoptimizer.memory;

import dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup.TextureMapAccessor;

import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.ITickable;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;

public final class CachedTextureCleanup {
    private CachedTextureCleanup() {}

    public static void releaseIfSame(TextureManager manager, ResourceLocation location, AbstractTexture expected) {
        if (manager == null || location == null || expected == null) return;
        Map<ResourceLocation, ITextureObject> textures = ((TextureMapAccessor) manager).liteoptimizer$getTextures();
        if (textures.get(location) != expected) return;
        release(manager, location, expected.getClass());
    }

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
        unregisterTicks(manager, texture);
        ((AbstractTexture) texture).deleteGlTexture();
    }

    public static void unregisterTicks(TextureManager manager, Object texture) {
        if (manager == null || !(texture instanceof ITickable)) return;
        List<ITickable> ticks = ((TextureMapAccessor) manager).liteoptimizer$getTickables();
        for (int i = ticks.size() - 1; i >= 0; i--) {
            if (ticks.get(i) == texture) ticks.remove(i);
        }
    }
}
