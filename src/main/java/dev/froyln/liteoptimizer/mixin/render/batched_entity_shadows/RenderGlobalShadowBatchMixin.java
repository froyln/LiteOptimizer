package dev.froyln.liteoptimizer.mixin.render.batched_entity_shadows;

import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.entity.RenderManager;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;

/**
 * Brackets the entity rendering phase in {@code RenderGlobal.renderEntities} so all entity shadow
 * quads flush in a single draw before outline/tile-entity lighting state changes.
 */
@Mixin(RenderGlobal.class)
public abstract class RenderGlobalShadowBatchMixin {
    @Shadow @Final private RenderManager renderManager;

    @Inject(method = "renderEntities", at = @At("HEAD"))
    private void liteoptimizer$beginEntityShadowBatch(CallbackInfo ci) {
        EntityShadowBatcher.beginFrame();
    }

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderHelper;enableStandardItemLighting()V",
            ordinal = 0
        )
    )
    private void liteoptimizer$flushEntityShadowBatch(CallbackInfo ci) {
        EntityShadowBatcher.flush(this.renderManager.renderEngine);
    }

    @Inject(method = "renderEntities", at = @At("RETURN"))
    private void liteoptimizer$flushEntityShadowBatchFallback(CallbackInfo ci) {
        EntityShadowBatcher.flush(this.renderManager.renderEngine);
    }
}
