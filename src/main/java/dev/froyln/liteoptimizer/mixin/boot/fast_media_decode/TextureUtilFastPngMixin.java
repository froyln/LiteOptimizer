package dev.froyln.liteoptimizer.mixin.boot.fast_media_decode;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import dev.froyln.liteoptimizer.boot.FastPngDecoder;
import net.minecraft.client.renderer.texture.TextureUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Replaces slow {@code ImageIO.read} for standard 8-bit non-interlaced PNG textures. */
@Mixin(TextureUtil.class)
public abstract class TextureUtilFastPngMixin {
    @Inject(method = "readBufferedImage", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$fastReadPng(InputStream imageStream, CallbackInfoReturnable<BufferedImage> cir) throws IOException {
        cir.setReturnValue(FastPngDecoder.readBufferedImage(imageStream));
    }
}
