package dev.froyln.liteoptimizer.mixin.render.occlusion_culling;

import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.render.occlusion.OcclusionCuller;

@Mixin(RenderManager.class)
public abstract class RenderManagerOcclusionMixin {
    @Inject(method = "shouldRender", at = @At("RETURN"), cancellable = true)
    private void liteoptimizer$cullOccludedEntity(Entity entityIn, ICamera camera, double camX, double camY, double camZ, CallbackInfoReturnable<Boolean> cir) {
        if (cir.getReturnValueZ() && OcclusionCuller.isEntityOccluded(entityIn)) {
            cir.setReturnValue(false);
        }
    }
}
