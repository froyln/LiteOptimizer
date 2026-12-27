package dev.froyln.liteoptimizer.mixin.render.model_display_lists;

import dev.froyln.liteoptimizer.render.BlockModelLists;
import dev.froyln.liteoptimizer.render.ModelDrawCalls;
import dev.froyln.liteoptimizer.render.ItemModelLists;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Catalog row render/model_display_lists, item part (B1 profile 2026-09-18: 338 item frames =
 * 11 ms/frame of entity rendering, nearly all of it RenderItem.renderModel re-tessellating
 * the same item models every frame plus BlockModelRenderer drawing the frame quad by quad).
 *
 * For stable baked geometry, {@link ItemModelLists} compiles and replays the same vertex
 * bytes as the vanilla draw. The surrounding matrices, lighting and texture stay outside.
 */
@Mixin(RenderItem.class)
public abstract class RenderItemMixin implements ModelDrawCalls.Item {
    private static final String DRAW = "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;ILnet/minecraft/item/ItemStack;)V";

    @Shadow @Final private ItemColors itemColors;

    @Invoker("renderModel")
    public abstract void liteoptimizer$invokeRenderModel(IBakedModel model, int color, ItemStack stack);

    // Both vanilla overloads delegate to the same private tessellation method. Wrapping those
    // calls keeps compilation cleanup on the exception path without replacing the vanilla body.
    @Redirect(method = {
            "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;Lnet/minecraft/item/ItemStack;)V",
            "renderModel(Lnet/minecraft/client/renderer/block/model/IBakedModel;I)V"
    }, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/RenderItem;" + DRAW), require = 2)
    private void liteoptimizer$renderList(RenderItem renderer, IBakedModel model, int color, ItemStack stack) {
        ItemModelLists.render(model, color, stack, this.itemColors,
                ModelDrawCalls.item(this, model, color, stack));
    }

    @Redirect(method = DRAW, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/BufferBuilder;begin(ILnet/minecraft/client/renderer/vertex/VertexFormat;)V"), require = 1)
    private void liteoptimizer$beginListBuffer(BufferBuilder buffer, int mode, VertexFormat format) {
        BlockModelLists.beginBuffer(buffer, mode, format);
    }

    @Redirect(method = DRAW, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Tessellator;draw()V"), require = 1)
    private void liteoptimizer$uploadListBuffer(Tessellator tessellator) {
        BlockModelLists.uploadBuffer(tessellator);
    }

    // Only item-frame items (FIXED) are served from lists. The held item and GUI icons are lit
    // through a scaled modelview where NVIDIA's display-list path rounds fixed-function lighting
    // differently by 1/255 on some pixels (measured at B1); the item-frame pixels were identical,
    // and those are where the time goes. Dropped items never come through renderItemModel
    // (RenderEntityItem calls renderItem directly), so nothing else is gated in.
    @Redirect(method = "renderItemModel(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/IBakedModel;Lnet/minecraft/client/renderer/block/model/ItemCameraTransforms$TransformType;Z)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/RenderItem;renderItem(Lnet/minecraft/item/ItemStack;Lnet/minecraft/client/renderer/block/model/IBakedModel;)V"), require = 1)
    private void liteoptimizer$renderInTransform(RenderItem renderer, ItemStack stack, IBakedModel model,
            ItemStack originalStack, IBakedModel originalModel, ItemCameraTransforms.TransformType transform, boolean leftHanded) {
        boolean previous = ItemModelLists.setFixedTransform(transform == ItemCameraTransforms.TransformType.FIXED);
        try {
            renderer.renderItem(stack, model);
        } finally {
            ItemModelLists.setFixedTransform(previous);
        }
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$dropLists(IResourceManager resourceManager, CallbackInfo ci) {
        ItemModelLists.clear();
        BlockModelLists.clear();
    }
}
