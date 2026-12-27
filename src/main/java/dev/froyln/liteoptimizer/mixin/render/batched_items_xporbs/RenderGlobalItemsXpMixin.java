package dev.froyln.liteoptimizer.mixin.render.batched_items_xporbs;

import dev.froyln.liteoptimizer.render.instanced.InstancedItemRenderer;
import dev.froyln.liteoptimizer.render.instanced.XpOrbBatcher;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.entity.RenderManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Brackets dropped-item and XP-orb batching inside {@code RenderGlobal.renderEntities} at
 * priority 900 so items flush while {@code GlStateShadowTracker} is still active.
 */
@Mixin(value = RenderGlobal.class, priority = 900)
public abstract class RenderGlobalItemsXpMixin {
    @Shadow @Final private RenderManager renderManager;

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/EntityRenderer;enableLightmap()V",
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$beginItemsAndXp(CallbackInfo ci) {
        InstancedItemRenderer.beginFrame();
        XpOrbBatcher.beginFrame();
    }

    @Inject(
        method = "renderEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/RenderGlobal;isRenderEntityOutlines()Z"
        )
    )
    private void liteoptimizer$flushItemsAndXp(CallbackInfo ci) {
        InstancedItemRenderer.flush(this.renderManager.renderEngine);
        XpOrbBatcher.flush(this.renderManager.renderEngine);
    }
}
