package dev.froyln.liteoptimizer.mixin.render.item_model_vbos;

import dev.froyln.liteoptimizer.render.ItemModelVbos;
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

/** Serves static item models from cached GPU VBOs outside display-list compilation. */
@Mixin(RenderItem.class)
public abstract class RenderItemVboMixin {
    @Shadow @Final private ItemColors itemColors;

    @Inject(method = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;ILnet/minecraft/item/ItemStack;)V",
            at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$renderItemVbo(IBakedModel model, int color, ItemStack stack, CallbackInfo ci) {
        if (ItemModelVbos.render(model, color, stack, this.itemColors)) {
            ci.cancel();
        }
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$clearItemVbos(IResourceManager resourceManager, CallbackInfo ci) {
        ItemModelVbos.clear();
    }
}
