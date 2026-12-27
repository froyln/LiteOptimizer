package dev.froyln.liteoptimizer.render;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.item.ItemStack;

/** Callbacks for the display list compilation scopes. */
public final class ModelDrawCalls {
    private ModelDrawCalls() {}

    public interface Item {
        void liteoptimizer$invokeRenderModel(IBakedModel model, int color, ItemStack stack);
    }

    public static Runnable item(Item renderer, IBakedModel model, int color, ItemStack stack) {
        return () -> renderer.liteoptimizer$invokeRenderModel(model, color, stack);
    }

    public static Runnable block(BlockModelRenderer renderer, IBlockState state, IBakedModel model,
            float brightness, float red, float green, float blue) {
        return () -> renderer.renderModelBrightnessColor(state, model, brightness, red, green, blue);
    }
}
