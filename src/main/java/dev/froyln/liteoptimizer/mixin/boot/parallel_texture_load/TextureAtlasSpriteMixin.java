package dev.froyln.liteoptimizer.mixin.boot.parallel_texture_load;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.TexturePreloader;

/** Supplies the already-decoded {@link BufferedImage} to vanilla {@code loadSpriteFrames}. */
@Mixin(TextureAtlasSprite.class)
public abstract class TextureAtlasSpriteMixin {
    @Redirect(
        method = "loadSpriteFrames",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/TextureUtil;readBufferedImage(Ljava/io/InputStream;)Ljava/awt/image/BufferedImage;"
        )
    )
    private BufferedImage liteoptimizer$usePreloadedImage(InputStream stream) throws IOException {
        BufferedImage preloaded = TexturePreloader.PENDING_IMAGE.get();
        if (preloaded != null) {
            return preloaded;
        }
        return TextureUtil.readBufferedImage(stream);
    }
}
