package dev.froyln.liteoptimizer.mixin.boot.parallel_model_bake;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.google.common.base.Predicate;

import net.minecraft.block.Block;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BuiltInModel;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.block.model.MultipartBakedModel;
import net.minecraft.client.renderer.block.model.VariantList;
import net.minecraft.client.renderer.block.model.multipart.Multipart;
import net.minecraft.client.renderer.block.model.multipart.Selector;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.RegistrySimple;

import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.boot.ParallelModelBaker;

/**
 * Parallelizes {@code ModelBakery.bakeBlockModels} and {@code ModelBakery.bakeItemModels} on
 * {@code BootScheduler}'s bounded low-priority worker pool while keeping all registry insertions
 * and multipart predicate evaluation strictly deterministic on the main thread.
 */
@Mixin(ModelBakery.class)
public abstract class ModelBakeryBakeMixin {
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

    @Inject(method = "bakeBlockModels", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$parallelBakeBlockModels(CallbackInfo ci) {
        // Phase 1: block variant models
        final List<Map.Entry<ModelResourceLocation, VariantList>> variantEntries =
                new ArrayList<Map.Entry<ModelResourceLocation, VariantList>>(this.variants.entrySet());
        int variantCount = variantEntries.size();
        final IBakedModel[] bakedVariants = new IBakedModel[variantCount];
        ParallelModelBaker.runIndexed(variantCount, new ParallelModelBaker.IndexedTask() {
            @Override
            public void run(int i) {
                Map.Entry<ModelResourceLocation, VariantList> entry = variantEntries.get(i);
                bakedVariants[i] = createRandomModelForVariantList(entry.getValue(), entry.getKey().toString());
            }
        });
        for (int i = 0; i < variantCount; i++) {
            IBakedModel model = bakedVariants[i];
            if (model != null) {
                this.bakedRegistry.putObject(variantEntries.get(i).getKey(), model);
            }
        }

        // Phase 2: multipart block models (snapshot predicates on main thread, bake selector models in parallel)
        List<Map.Entry<ModelBlockDefinition, Collection<ModelResourceLocation>>> mpEntries =
                new ArrayList<Map.Entry<ModelBlockDefinition, Collection<ModelResourceLocation>>>(this.multipartVariantMap.entrySet());
        int mpCount = mpEntries.size();
        if (mpCount > 0) {
            final List<VariantList> selectorVariants = new ArrayList<VariantList>();
            final List<String> selectorNames = new ArrayList<String>();
            final int[] mpStart = new int[mpCount];
            final int[] mpLen = new int[mpCount];
            final List<List<Predicate<IBlockState>>> mpPredicates = new ArrayList<List<Predicate<IBlockState>>>(mpCount);

            for (int i = 0; i < mpCount; i++) {
                ModelBlockDefinition def = mpEntries.get(i).getKey();
                Multipart multipart = def.getMultipartData();
                BlockStateContainer stateContainer = multipart.getStateContainer();
                ResourceLocation blockName = Block.REGISTRY.getNameForObject(stateContainer.getBlock());
                String selectorLabel = "selector of " + blockName.toString();
                List<Selector> selectors = multipart.getSelectors();
                List<Predicate<IBlockState>> predicates = new ArrayList<Predicate<IBlockState>>(selectors.size());
                mpStart[i] = selectorVariants.size();
                for (int s = 0; s < selectors.size(); s++) {
                    Selector selector = selectors.get(s);
                    selectorVariants.add(selector.getVariantList());
                    selectorNames.add(selectorLabel);
                    predicates.add(selector.getPredicate(stateContainer));
                }
                mpLen[i] = selectors.size();
                mpPredicates.add(predicates);
            }

            int totalSelectors = selectorVariants.size();
            final IBakedModel[] bakedSelectors = new IBakedModel[totalSelectors];
            ParallelModelBaker.runIndexed(totalSelectors, new ParallelModelBaker.IndexedTask() {
                @Override
                public void run(int i) {
                    bakedSelectors[i] = createRandomModelForVariantList(selectorVariants.get(i), selectorNames.get(i));
                }
            });

            for (int i = 0; i < mpCount; i++) {
                MultipartBakedModel.Builder builder = new MultipartBakedModel.Builder();
                int start = mpStart[i];
                int len = mpLen[i];
                List<Predicate<IBlockState>> predicates = mpPredicates.get(i);
                for (int s = 0; s < len; s++) {
                    IBakedModel model = bakedSelectors[start + s];
                    if (model != null) {
                        builder.putModel(predicates.get(s), model);
                    }
                }
                IBakedModel multipartModel = builder.makeMultipartModel();
                Map.Entry<ModelBlockDefinition, Collection<ModelResourceLocation>> entry = mpEntries.get(i);
                ModelBlockDefinition def = entry.getKey();
                for (ModelResourceLocation loc : entry.getValue()) {
                    if (!def.hasVariant(loc.getVariant())) {
                        this.bakedRegistry.putObject(loc, multipartModel);
                    }
                }
            }
        }
        ci.cancel();
    }

    @Inject(method = "bakeItemModels", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$parallelBakeItemModels(CallbackInfo ci) {
        final List<Map.Entry<String, ResourceLocation>> itemEntries =
                new ArrayList<Map.Entry<String, ResourceLocation>>(this.itemLocations.entrySet());
        int itemCount = itemEntries.size();
        final ModelResourceLocation[] mrls = new ModelResourceLocation[itemCount];
        final IBakedModel[] bakedItems = new IBakedModel[itemCount];

        ParallelModelBaker.runIndexed(itemCount, new ParallelModelBaker.IndexedTask() {
            @Override
            public void run(int i) {
                Map.Entry<String, ResourceLocation> entry = itemEntries.get(i);
                ResourceLocation loc = entry.getValue();
                ModelResourceLocation mrl = new ModelResourceLocation(entry.getKey(), "inventory");
                ModelBlock modelBlock = models.get(loc);
                if (modelBlock != null && modelBlock.isResolved()) {
                    if (modelBlock.getElements().isEmpty()) {
                        LOGGER.warn("Missing elements for: {}", loc);
                    } else if (isCustomRenderer(modelBlock)) {
                        mrls[i] = mrl;
                        bakedItems[i] = new BuiltInModel(modelBlock.getAllTransforms(), modelBlock.createOverrides());
                    } else {
                        IBakedModel baked = bakeModel(modelBlock, ModelRotation.X0_Y0, false);
                        if (baked != null) {
                            mrls[i] = mrl;
                            bakedItems[i] = baked;
                        }
                    }
                } else {
                    LOGGER.warn("Missing model for: {}", loc);
                }
            }
        });

        for (int i = 0; i < itemCount; i++) {
            IBakedModel model = bakedItems[i];
            if (model != null) {
                this.bakedRegistry.putObject(mrls[i], model);
            }
        }
        ci.cancel();
    }
}
