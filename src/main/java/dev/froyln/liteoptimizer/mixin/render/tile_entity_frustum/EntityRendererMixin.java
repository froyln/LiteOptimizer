package dev.froyln.liteoptimizer.mixin.render.tile_entity_frustum;

import dev.froyln.liteoptimizer.render.TileEntityFrustum;
import net.minecraft.client.renderer.EntityRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Guarantees {@link TileEntityFrustum} never leaks a stale frustum across exceptions or into
 * subsequent render passes (e.g., shadow depth passes, hand, or GUI item rendering).
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererMixin {
    @Inject(method = "renderWorld", at = @At("HEAD"))
    private void liteoptimizer$clearFrustumBeforeWorld(float partialTicks, long finishTimeNano, CallbackInfo ci) {
        TileEntityFrustum.exit();
    }

    @Inject(method = "renderWorld", at = @At("RETURN"))
    private void liteoptimizer$clearFrustumAfterWorld(float partialTicks, long finishTimeNano, CallbackInfo ci) {
        TileEntityFrustum.exit();
    }

    @Inject(method = "renderWorldPass", at = @At("HEAD"))
    private void liteoptimizer$clearFrustumBeforePass(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        TileEntityFrustum.exit();
    }

    @Inject(method = "renderWorldPass", at = @At("RETURN"))
    private void liteoptimizer$clearFrustumAfterPass(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        TileEntityFrustum.exit();
    }

    @Inject(
        method = "renderWorldPass",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;renderEntities(Lnet/minecraft/entity/Entity;Lnet/minecraft/client/renderer/culling/ICamera;F)V",
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$clearFrustumAfterEntities(int pass, float partialTicks, long finishTimeNano, CallbackInfo ci) {
        TileEntityFrustum.exit();
    }
}
