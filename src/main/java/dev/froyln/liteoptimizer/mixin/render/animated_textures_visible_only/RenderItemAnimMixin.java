package dev.froyln.liteoptimizer.mixin.render.animated_textures_visible_only;

import dev.froyln.liteoptimizer.render.texture.AnimatedTextureTracker;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Runs before item VBO/display-list fast paths so animated item/block models drawn in hotbars,
 * GUIs, drops, and item frames keep animating when off-screen chunk filtering is active.
 */
@Mixin(value = RenderItem.class, priority = 900)
public abstract class RenderItemAnimMixin {
    @Inject(
        method = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;ILnet/minecraft/item/ItemStack;)V",
        at = @At("HEAD")
    )
    private void liteoptimizer$markItemSprites(IBakedModel model, int color, ItemStack stack, CallbackInfo ci) {
        AnimatedTextureTracker.markModelSpritesActive(model);
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$clearAnimatedModelCache(IResourceManager resourceManager, CallbackInfo ci) {
        AnimatedTextureTracker.clearModelCache();
    }
}
