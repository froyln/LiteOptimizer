package dev.froyln.liteoptimizer.mixin.render.model_display_lists;

import dev.froyln.liteoptimizer.render.BlockModelLists;
import dev.froyln.liteoptimizer.render.ModelDrawCalls;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Cache the brightness/color draw from the item-frame overload, not the world-state path.
 */
@Mixin(BlockModelRenderer.class)
public abstract class BlockModelRendererMixin {
    private static final String DRAW_QUADS = "renderModelBrightnessColorQuads(FFFFLjava/util/List;)V";

    @Redirect(method = "renderModelBrightnessColor(Lnet/minecraft/client/renderer/block/model/IBakedModel;FFFF)V",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/BlockModelRenderer;renderModelBrightnessColor(Lnet/minecraft/block/state/IBlockState;Lnet/minecraft/client/renderer/block/model/IBakedModel;FFFF)V"), require = 1)
    private void liteoptimizer$renderList(BlockModelRenderer renderer, IBlockState state, IBakedModel model,
            float brightness, float red, float green, float blue) {
        BlockModelLists.render(state, model, brightness, red, green, blue,
                ModelDrawCalls.block(renderer, state, model, brightness, red, green, blue));
    }

    @Redirect(method = DRAW_QUADS, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/BufferBuilder;begin(ILnet/minecraft/client/renderer/vertex/VertexFormat;)V"), require = 1)
    private void liteoptimizer$beginListBuffer(BufferBuilder buffer, int mode, VertexFormat format) {
        BlockModelLists.beginBuffer(buffer, mode, format);
    }

    @Redirect(method = DRAW_QUADS, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/Tessellator;draw()V"), require = 1)
    private void liteoptimizer$uploadListBuffer(Tessellator tessellator) {
        BlockModelLists.uploadBuffer(tessellator);
    }
}
