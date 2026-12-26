package dev.froyln.liteoptimizer.boot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.google.common.base.Predicate;

import org.apache.logging.log4j.Logger;

import net.minecraft.block.Block;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BuiltInModel;
import net.minecraft.client.renderer.block.model.IBakedModel;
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

/**
 * Non-mixin helper executing parallel block, multipart selector, and item model baking via
 * {@link ParallelModelBaker} so no anonymous inner classes exist inside {@code ModelBakeryBakeMixin}
 * (LiteLoader's shaded Mixin 0.7.5 omits {@code org.spongepowered.asm.lib.commons.Remapper}).
 */
public final class ModelBakeryParallelBakeHelper {
    private ModelBakeryParallelBakeHelper() {
    }

    public static void bakeBlockModels(
            final IModelBakeryBakeAccess access,
            Map<ModelResourceLocation, VariantList> variants,
            Map<ModelBlockDefinition, Collection<ModelResourceLocation>> multipartVariantMap,
            RegistrySimple<ModelResourceLocation, IBakedModel> bakedRegistry) {
        final List<Map.Entry<ModelResourceLocation, VariantList>> variantEntries =
                new ArrayList<Map.Entry<ModelResourceLocation, VariantList>>(variants.entrySet());
        int variantCount = variantEntries.size();
        final IBakedModel[] bakedVariants = new IBakedModel[variantCount];
        ParallelModelBaker.runIndexed(variantCount, new ParallelModelBaker.IndexedTask() {
            @Override
            public void run(int i) {
                Map.Entry<ModelResourceLocation, VariantList> entry = variantEntries.get(i);
                bakedVariants[i] = access.liteoptimizer$createRandomModel(entry.getValue(), entry.getKey().toString());
            }
        });
        for (int i = 0; i < variantCount; i++) {
            IBakedModel model = bakedVariants[i];
            if (model != null) {
                bakedRegistry.putObject(variantEntries.get(i).getKey(), model);
            }
        }

        List<Map.Entry<ModelBlockDefinition, Collection<ModelResourceLocation>>> mpEntries =
                new ArrayList<Map.Entry<ModelBlockDefinition, Collection<ModelResourceLocation>>>(multipartVariantMap.entrySet());
        int mpCount = mpEntries.size();
        if (mpCount <= 0) {
            return;
        }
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
                bakedSelectors[i] = access.liteoptimizer$createRandomModel(selectorVariants.get(i), selectorNames.get(i));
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
                    bakedRegistry.putObject(loc, multipartModel);
                }
            }
        }
    }

    public static void bakeItemModels(
            final IModelBakeryBakeAccess access,
            final Logger logger,
            Map<String, ResourceLocation> itemLocations,
            final Map<ResourceLocation, ModelBlock> models,
            RegistrySimple<ModelResourceLocation, IBakedModel> bakedRegistry) {
        final List<Map.Entry<String, ResourceLocation>> itemEntries =
                new ArrayList<Map.Entry<String, ResourceLocation>>(itemLocations.entrySet());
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
                        logger.warn("Missing elements for: {}", loc);
                    } else if (access.liteoptimizer$isCustomRenderer(modelBlock)) {
                        mrls[i] = mrl;
                        bakedItems[i] = new BuiltInModel(modelBlock.getAllTransforms(), modelBlock.createOverrides());
                    } else {
                        IBakedModel baked = access.liteoptimizer$bakeModel(modelBlock, ModelRotation.X0_Y0, false);
                        if (baked != null) {
                            mrls[i] = mrl;
                            bakedItems[i] = baked;
                        }
                    }
                } else {
                    logger.warn("Missing model for: {}", loc);
                }
            }
        });

        for (int i = 0; i < itemCount; i++) {
            IBakedModel model = bakedItems[i];
            if (model != null) {
                bakedRegistry.putObject(mrls[i], model);
            }
        }
    }
}
