package dev.froyln.liteoptimizer.boot;

import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.VariantList;

/**
 * Bridge interface exposing {@code ModelBakery}'s private baking helpers to
 * {@link ModelBakeryParallelBakeHelper} without anonymous inner classes inside a mixin.
 */
public interface IModelBakeryBakeAccess {
    IBakedModel liteoptimizer$createRandomModel(VariantList variants, String modelLocation);

    IBakedModel liteoptimizer$bakeModel(ModelBlock modelBlock, ModelRotation rotation, boolean uvLocked);

    boolean liteoptimizer$isCustomRenderer(ModelBlock model);
}
