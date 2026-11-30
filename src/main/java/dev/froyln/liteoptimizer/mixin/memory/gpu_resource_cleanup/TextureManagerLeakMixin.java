package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import java.util.Map;

import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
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
            && previous instanceof AbstractTexture) {
            ((AbstractTexture) previous).deleteGlTexture();
        }
        return previous;
    }
}
