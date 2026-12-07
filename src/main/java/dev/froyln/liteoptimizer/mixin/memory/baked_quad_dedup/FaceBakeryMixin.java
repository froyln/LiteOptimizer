package dev.froyln.liteoptimizer.mixin.memory.baked_quad_dedup;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.memory.BakedQuadDedup;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.FaceBakery;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Shares identical quads across model variants without depending on Sodium. */
// Run after Sodium's default-priority shade capture: this cancellable injection returns early.
@Mixin(value = FaceBakery.class, priority = 900)
public abstract class FaceBakeryMixin {
    @Inject(method = "makeBakedQuad", at = @At("RETURN"), cancellable = true)
    private void liteoptimizer$internQuad(CallbackInfoReturnable<BakedQuad> cir) {
        if (Config.isActive(Option.BAKED_QUAD_DEDUP)) {
            cir.setReturnValue(BakedQuadDedup.intern(cir.getReturnValue()));
        }
    }
}
