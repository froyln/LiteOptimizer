package dev.froyln.liteoptimizer.mixin.render.batched_items_xporbs;

import dev.froyln.liteoptimizer.render.instanced.XpOrbBatcher;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.RenderXPOrb;
import net.minecraft.entity.item.EntityXPOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Queues non-outlined, unnamed XP orbs into {@link XpOrbBatcher} for single-draw rendering.
 */
@Mixin(RenderXPOrb.class)
public abstract class RenderXPOrbBatchMixin extends Render<EntityXPOrb> {
    protected RenderXPOrbBatchMixin(RenderManager renderManager) {
        super(renderManager);
    }

    @Inject(
        method = "doRender(Lnet/minecraft/entity/item/EntityXPOrb;DDDFF)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$batchXpOrb(
        EntityXPOrb entity,
        double x,
        double y,
        double z,
        float entityYaw,
        float partialTicks,
        CallbackInfo ci
    ) {
        if (!this.renderOutlines && XpOrbBatcher.enqueue(entity, x, y, z, partialTicks, this.renderManager)) {
            ci.cancel();
        }
    }
}
