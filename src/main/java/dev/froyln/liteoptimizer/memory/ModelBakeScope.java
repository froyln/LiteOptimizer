package dev.froyln.liteoptimizer.memory;

import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.util.registry.IRegistry;

public final class ModelBakeScope {
    private ModelBakeScope() {}

    public static IRegistry<ModelResourceLocation, IBakedModel> bake(ModelBakery bakery) {
        return BakedQuadDedup.duringBake(bakery::setupModelRegistry);
    }
}
