package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.ITickable;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Deletes the replaced GL texture when {@link TextureManager#loadTexture} overwrites an existing
 * {@link ResourceLocation} entry with a different texture object.
 */
@Mixin(TextureManager.class)
public abstract class TextureManagerLeakMixin {
    @Redirect(
        method = "deleteTexture",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureManager;getTexture"
                + "(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraft/client/renderer/texture/ITextureObject;"
        )
    )
    private ITextureObject liteoptimizer$deleteTrackedTexture(TextureManager manager, ResourceLocation location) {
        ITextureObject texture = manager.getTexture(location);
        if (texture == TextureUtil.MISSING_TEXTURE) {
            return null;
        }
        if (texture instanceof AbstractTexture) {
            // Clear the object's GL id and cancel its tracker handle, even though the map entry stays.
            ((AbstractTexture) texture).deleteGlTexture();
            return null; // Skip vanilla's raw GL deletion.
        }
        return texture;
    }

    @Redirect(
        method = "loadTexture",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"
        )
    )
    private Object liteoptimizer$freeOverwrittenTexture(Map<Object, Object> map, Object key, Object value) {
        Object previous = map.put(key, value);
        if (previous != null
            && previous != value
            && previous != TextureUtil.MISSING_TEXTURE
            && (previous instanceof AbstractTexture || previous instanceof ITickable)) {
            // Multiple resource locations can share one GL allocation.
            for (Object mapped : map.values()) {
                if (mapped == previous) return previous;
            }
            if (previous instanceof ITickable) {
                List<ITickable> ticks = ((TextureMapAccessor) this).liteoptimizer$getTickables();
                for (int i = ticks.size() - 1; i >= 0; i--) {
                    if (ticks.get(i) == previous) ticks.remove(i);
                }
            }
            if (previous instanceof AbstractTexture) ((AbstractTexture) previous).deleteGlTexture();
        }
        return previous;
    }

    @Redirect(method = "loadTickableTexture", at = @At(value = "INVOKE",
            target = "Ljava/util/List;add(Ljava/lang/Object;)Z"))
    private boolean liteoptimizer$registerOnce(List<Object> ticks, Object texture) {
        for (Object existing : ticks) {
            if (existing == texture) return false;
        }
        return ticks.add(texture);
    }
}
