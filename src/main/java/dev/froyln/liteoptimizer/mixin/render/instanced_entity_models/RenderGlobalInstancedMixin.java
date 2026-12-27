package dev.froyln.liteoptimizer.mixin.render.instanced_entity_models;

import dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer;
import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Brackets {@code RenderGlobal.renderEntities}'s entity phase so opaque instanced models flush
 * before multipass/translucent overlays, outlines, and Sodium's tile-entity pass.
 */
@Mixin(RenderGlobal.class)
public abstract class RenderGlobalInstancedMixin {
    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;enableLightmap()V",
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$beginInstancedEntities(CallbackInfo ci) {
        InstancedEntityRenderer.beginEntities();
    }

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderManager;renderMultipass(Lnet/minecraft/entity/Entity;F)V"
        )
    )
    private void liteoptimizer$flushBeforeMultipass(CallbackInfo ci) {
        InstancedEntityRenderer.flushIfPending();
    }

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;isRenderEntityOutlines()Z"
        )
    )
    private void liteoptimizer$endInstancedEntities(CallbackInfo ci) {
        InstancedEntityRenderer.endEntities();
    }
}
