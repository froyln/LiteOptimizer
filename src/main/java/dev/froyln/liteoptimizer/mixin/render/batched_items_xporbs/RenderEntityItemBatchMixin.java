package dev.froyln.liteoptimizer.mixin.render.batched_items_xporbs;

import dev.froyln.liteoptimizer.render.instanced.InstancedItemRenderer;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderEntityItem;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.item.EntityItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Opens an instanced dropped-item scope around eligible {@link RenderEntityItem#doRender} calls.
 */
@Mixin(RenderEntityItem.class)
public abstract class RenderEntityItemBatchMixin extends Render<EntityItem> {
    protected RenderEntityItemBatchMixin(RenderManager renderManager) {
        super(renderManager);
    }

    @Inject(
        method = "doRender(Lnet/minecraft/entity/item/EntityItem;DDDFF)V",
        at = @At("HEAD")
    )
    private void liteoptimizer$enterDroppedItem(EntityItem entity, double x, double y, double z, float yaw, float partialTicks, CallbackInfo ci) {
        if (!this.renderOutlines && !entity.getItem().isEmpty() && !entity.getItem().hasEffect()) {
            InstancedItemRenderer.enterEntityItem();
        }
    }

    @Inject(
        method = "doRender(Lnet/minecraft/entity/item/EntityItem;DDDFF)V",
        at = @At("RETURN")
    )
    private void liteoptimizer$exitDroppedItem(CallbackInfo ci) {
        InstancedItemRenderer.exitEntityItem();
    }
}
