package dev.froyln.liteoptimizer.mixin.boot.parallel_mipmaps;

import net.minecraft.client.renderer.texture.TextureUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Replaces the alpha branch of {@link TextureUtil#blendColors} so parallel mipmap workers do not race on static {@code MIPMAP_BUFFER}. */
@Mixin(TextureUtil.class)
public abstract class TextureUtilMixin {
    @Shadow
    private static float getColorGamma(int colorIn) {
        throw new AssertionError();
    }

    @Inject(method = "blendColors", at = @At("HEAD"), cancellable = true)
    private static void liteoptimizer$blendColorsThreadSafe(
        int one, int two, int three, int four, boolean alpha, CallbackInfoReturnable<Integer> cir
    ) {
        if (!alpha) {
            return;
        }
        float a = 0.0F;
        float r = 0.0F;
        float g = 0.0F;
        float b = 0.0F;
        if (one >> 24 != 0) {
            a += getColorGamma(one >> 24);
            r += getColorGamma(one >> 16);
            g += getColorGamma(one >> 8);
            b += getColorGamma(one >> 0);
        }
        if (two >> 24 != 0) {
            a += getColorGamma(two >> 24);
            r += getColorGamma(two >> 16);
            g += getColorGamma(two >> 8);
            b += getColorGamma(two >> 0);
        }
        if (three >> 24 != 0) {
            a += getColorGamma(three >> 24);
            r += getColorGamma(three >> 16);
            g += getColorGamma(three >> 8);
            b += getColorGamma(three >> 0);
        }
        if (four >> 24 != 0) {
            a += getColorGamma(four >> 24);
            r += getColorGamma(four >> 16);
            g += getColorGamma(four >> 8);
            b += getColorGamma(four >> 0);
        }
        a /= 4.0F;
        r /= 4.0F;
        g /= 4.0F;
        b /= 4.0F;
        int ia = (int) (Math.pow((double) a, 0.45454545454545453D) * 255.0D);
        int ir = (int) (Math.pow((double) r, 0.45454545454545453D) * 255.0D);
        int ig = (int) (Math.pow((double) g, 0.45454545454545453D) * 255.0D);
        int ib = (int) (Math.pow((double) b, 0.45454545454545453D) * 255.0D);
        if (ia < 96) {
            ia = 0;
        }
        cir.setReturnValue(Integer.valueOf((ia << 24) | (ir << 16) | (ig << 8) | ib));
    }
}
