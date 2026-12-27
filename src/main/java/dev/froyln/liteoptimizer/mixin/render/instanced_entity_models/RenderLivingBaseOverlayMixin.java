package dev.froyln.liteoptimizer.mixin.render.instanced_entity_models;

import dev.froyln.liteoptimizer.render.instanced.GlStateShadowTracker;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Marks hurt-flash/color-overlay renders active so they fall back cleanly to vanilla's exact
 * {@code GL_COMBINE} overlay setup while healthy entities stay on the AZDO instanced path.
 */
@Mixin(RenderLivingBase.class)
public abstract class RenderLivingBaseOverlayMixin {
    @Inject(method = "setBrightness", at = @At("RETURN"))
    private void liteoptimizer$trackSetBrightness(CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ()) {
            GlStateShadowTracker.setHurtOverlayActive(true);
        }
    }

    @Inject(method = "unsetBrightness", at = @At("HEAD"))
    private void liteoptimizer$trackUnsetBrightness(CallbackInfo ci) {
        GlStateShadowTracker.setHurtOverlayActive(false);
    }
}
