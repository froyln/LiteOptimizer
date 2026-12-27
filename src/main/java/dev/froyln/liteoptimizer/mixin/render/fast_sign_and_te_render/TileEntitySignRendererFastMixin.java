package dev.froyln.liteoptimizer.mixin.render.fast_sign_and_te_render;

import dev.froyln.liteoptimizer.render.sign.SignTextCache;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.tileentity.TileEntitySignRenderer;
import net.minecraft.tileentity.TileEntitySign;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces vanilla's per-frame {@code splitText} and {@code getStringWidth} loop in
 * {@link TileEntitySignRenderer} with cached formatted lines and widths.
 */
@Mixin(TileEntitySignRenderer.class)
public abstract class TileEntitySignRendererFastMixin {
    @Inject(
        method = "render(Lnet/minecraft/tileentity/TileEntitySign;DDDFIF)V",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/GlStateManager;depthMask(Z)V",
            ordinal = 0,
            shift = At.Shift.AFTER
        ),
        cancellable = true
    )
    private void liteoptimizer$renderCachedSignText(
        TileEntitySign te,
        double x,
        double y,
        double z,
        float partialTicks,
        int destroyStage,
        float alpha,
        CallbackInfo ci
    ) {
        if (destroyStage >= 0) {
            return;
        }
        TileEntitySignRenderer self = (TileEntitySignRenderer) (Object) this;
        SignTextCache.renderCachedText(te, self.getFontRenderer());
        GlStateManager.depthMask(true);
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        GlStateManager.popMatrix();
        ci.cancel();
    }
}
