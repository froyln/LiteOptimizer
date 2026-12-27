package me.jellysquid.mods.sodium.client.render.texture;

import dev.froyln.liteoptimizer.render.texture.AnimatedTextureTracker;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/**
 * Marks animated chunk sprites active for {@code render/animated_textures_visible_only}.
 */
public class SpriteUtil {
    public static void markSpriteActive(TextureAtlasSprite sprite) {
        AnimatedTextureTracker.markActive(sprite);
    }
}
