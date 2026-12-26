package dev.froyln.liteoptimizer.mixin.boot.parallel_model_bake;

import java.util.Collection;
import java.util.Map;

import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.VariantList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.RegistrySimple;

import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.IModelBakeryBakeAccess;
import dev.froyln.liteoptimizer.boot.ModelBakeryParallelBakeHelper;

/**
 * Parallelizes {@code ModelBakery.bakeBlockModels} and {@code ModelBakery.bakeItemModels} by
 * delegating to {@link ModelBakeryParallelBakeHelper} with zero inner classes in the mixin.
 */
@Mixin(ModelBakery.class)
public abstract class ModelBakeryBakeMixin implements IModelBakeryBakeAccess {
    @Shadow @Final private static Logger LOGGER;
    @Shadow @Final private Map<ModelResourceLocation, VariantList> variants;
    @Shadow @Final private Map<ModelBlockDefinition, Collection<ModelResourceLocation>> multipartVariantMap;
    @Shadow @Final private Map<ResourceLocation, ModelBlock> models;
    @Shadow @Final private Map<String, ResourceLocation> itemLocations;
    @Shadow @Final private RegistrySimple<ModelResourceLocation, IBakedModel> bakedRegistry;

    @Shadow private IBakedModel createRandomModelForVariantList(VariantList variantsIn, String modelLocation) {
        throw new AssertionError();
    }

    @Shadow private IBakedModel bakeModel(ModelBlock modelBlockIn, ModelRotation modelRotationIn, boolean uvLocked) {
        throw new AssertionError();
    }

    @Shadow private boolean isCustomRenderer(ModelBlock model) {
        throw new AssertionError();
    }

    @Override
    public IBakedModel liteoptimizer$createRandomModel(VariantList variants, String modelLocation) {
        return this.createRandomModelForVariantList(variants, modelLocation);
    }

    @Override
    public IBakedModel liteoptimizer$bakeModel(ModelBlock modelBlock, ModelRotation rotation, boolean uvLocked) {
        return this.bakeModel(modelBlock, rotation, uvLocked);
    }

    @Override
    public boolean liteoptimizer$isCustomRenderer(ModelBlock model) {
        return this.isCustomRenderer(model);
    }

    @Inject(method = "bakeBlockModels", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$parallelBakeBlockModels(CallbackInfo ci) {
        ModelBakeryParallelBakeHelper.bakeBlockModels(this, this.variants, this.multipartVariantMap, this.bakedRegistry);
        ci.cancel();
    }

    @Inject(method = "bakeItemModels", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$parallelBakeItemModels(CallbackInfo ci) {
        ModelBakeryParallelBakeHelper.bakeItemModels(this, LOGGER, this.itemLocations, this.models, this.bakedRegistry);
        ci.cancel();
    }
}
