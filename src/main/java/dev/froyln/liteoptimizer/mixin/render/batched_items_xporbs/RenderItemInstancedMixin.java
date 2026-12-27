package dev.froyln.liteoptimizer.mixin.render.batched_items_xporbs;

import dev.froyln.liteoptimizer.render.instanced.InstancedItemRenderer;
import dev.froyln.liteoptimizer.render.instanced.GuiItemBatch;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs after {@code RenderItemAnimMixin} (priority 900) and before {@code RenderItemVboMixin}
 * (priority 1000) to enqueue eligible dropped items into the AZDO instanced batch.
 */
@Mixin(value = RenderItem.class, priority = 950)
public abstract class RenderItemInstancedMixin {
    @Shadow @Final private ItemColors itemColors;

    @Inject(method = "renderItemModelIntoGUI", at = @At("HEAD"))
    private void liteoptimizer$prepareIcon(ItemStack stack, int x, int y, IBakedModel model, CallbackInfo ci) {
        GuiItemBatch.prepare(this, stack, model);
    }

    @Inject(method = "renderItemModelIntoGUI", at = @At("RETURN"))
    private void liteoptimizer$finishIcon(ItemStack stack, int x, int y, IBakedModel model, CallbackInfo ci) {
        GuiItemBatch.resetIcon();
    }

    @Inject(
        method = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;ILnet/minecraft/item/ItemStack;)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$enqueueDroppedItem(IBakedModel model, int color, ItemStack stack, CallbackInfo ci) {
        if (color == -1 && (GuiItemBatch.enqueue(model, stack, this.itemColors)
                || InstancedItemRenderer.tryEnqueue(model, stack, this.itemColors))) {
            ci.cancel();
        }
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$clearInstancedItemMeshes(IResourceManager resourceManager, CallbackInfo ci) {
        InstancedItemRenderer.clear();
    }
}
