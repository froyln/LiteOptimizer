package dev.froyln.liteoptimizer.mixin.render.instanced_entity_models;

import java.nio.FloatBuffer;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.instanced.GlStateShadowTracker;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tracks hurt-flash/color-overlay state: shades overlays per-instance inside the AZDO shader when
 * {@code extended_azdo_instancing} is active, or falls back to vanilla {@code GL_COMBINE} otherwise.
 */
@Mixin(RenderLivingBase.class)
public abstract class RenderLivingBaseOverlayMixin {
    @Shadow
    protected FloatBuffer brightnessBuffer;

    @Inject(method = "setBrightness", at = @At("RETURN"))
    private void liteoptimizer$trackSetBrightness(CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) {
            return;
        }
        if (Config.isActive(Option.EXTENDED_AZDO_INSTANCING)
                && this.brightnessBuffer != null && this.brightnessBuffer.capacity() >= 4) {
            GlStateShadowTracker.setOverlayColor(
                this.brightnessBuffer.get(0),
                this.brightnessBuffer.get(1),
                this.brightnessBuffer.get(2),
                this.brightnessBuffer.get(3)
            );
        } else {
            GlStateShadowTracker.setHurtOverlayActive(true);
        }
    }

    @Inject(method = "unsetBrightness", at = @At("HEAD"))
    private void liteoptimizer$trackUnsetBrightness(CallbackInfo ci) {
        GlStateShadowTracker.clearOverlayColor();
    }
}
