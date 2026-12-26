package dev.froyln.liteoptimizer.mixin.render.batched_entity_shadows;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;

/**
 * Queues entity shadow quads into {@link EntityShadowBatcher} when active. Priority 900 runs
 * before {@code bad_optimizations.RenderShadowMixin}, falling through when batching is inactive
 * (such as under Koris shader packs or shadow depth passes).
 */
@Mixin(value = Render.class, priority = 900)
public abstract class RenderShadowBatchMixin {
    @Shadow @Final protected RenderManager renderManager;
    @Shadow protected float shadowSize;

    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$batchRenderShadow(
            Entity entityIn,
            double x,
            double y,
            double z,
            float shadowAlpha,
            float partialTicks,
            CallbackInfo ci) {
        if (EntityShadowBatcher.isActive()) {
            EntityShadowBatcher.collectShadow(
                    this.renderManager.world,
                    entityIn,
                    this.shadowSize,
                    x,
                    y,
                    z,
                    shadowAlpha,
                    partialTicks);
            ci.cancel();
        }
    }
}
