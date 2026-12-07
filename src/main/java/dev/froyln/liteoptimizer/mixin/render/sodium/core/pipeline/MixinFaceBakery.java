package dev.froyln.liteoptimizer.mixin.render.sodium.core.pipeline;

import me.jellysquid.mods.sodium.client.model.quad.ModelQuadView;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.FaceBakery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Records the directional shade baked into the vertex color for Sodium's lighting pipeline. */
@Mixin(FaceBakery.class)
public abstract class MixinFaceBakery {
    @Inject(method = "makeBakedQuad", at = @At("RETURN"))
    private void liteoptimizer$captureBakedShade(CallbackInfoReturnable<BakedQuad> cir) {
        ModelQuadView quad = (ModelQuadView) cir.getReturnValue();
        int color = quad.getColor(0);
        if (color == 0xFF7F7F7F || color == 0xFF999999 || color == 0xFFCCCCCC) {
            quad.setBakedShade(color);
        }
    }
}
