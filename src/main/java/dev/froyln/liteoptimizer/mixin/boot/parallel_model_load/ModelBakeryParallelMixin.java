package dev.froyln.liteoptimizer.mixin.boot.parallel_model_load;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.Variant;
import net.minecraft.client.renderer.block.model.VariantList;
import net.minecraft.client.renderer.block.statemap.BlockStateMapper;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.IRegistry;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.boot.ModelBakeryPreloader;

/**
 * Preloads and parses blockstate and model JSON definitions in parallel on {@code BootScheduler}'s
 * bounded low-priority pool while letting vanilla's main-thread {@code ModelBakery} loops
 * execute in exact original order for registration, error logging, and baking.
 */
@Mixin(ModelBakery.class)
public abstract class ModelBakeryParallelMixin {
    @Shadow @Final private IResourceManager resourceManager;
    @Shadow @Final private BlockModelShapes blockModelShapes;
    @Shadow @Final private Map<ModelResourceLocation, VariantList> variants;
    @Shadow @Final private Map<ModelBlockDefinition, Collection<ModelResourceLocation>> multipartVariantMap;
    @Shadow @Final private Map<ResourceLocation, ModelBlockDefinition> blockDefinitions;

    @Shadow private ResourceLocation getBlockstateLocation(ResourceLocation location) { throw new AssertionError(); }
    @Shadow private ResourceLocation getItemLocation(String location) { throw new AssertionError(); }
    @Shadow private List<String> getVariantNames(Item stack) { throw new AssertionError(); }

    private ModelBakeryPreloader liteoptimizer$preloader;

    @Inject(method = "setupModelRegistry", at = @At("HEAD"))
    private void liteoptimizer$beginPreload(CallbackInfoReturnable<IRegistry<ModelResourceLocation, IBakedModel>> cir) {
        this.liteoptimizer$preloader = new ModelBakeryPreloader();
    }

    @Inject(method = "loadBlocks", at = @At("HEAD"))
    private void liteoptimizer$preloadBlockStates(CallbackInfo ci) {
        if (this.liteoptimizer$preloader == null) {
            return;
        }
        BlockStateMapper mapper = this.blockModelShapes.getBlockStateMapper();
        Set<ResourceLocation> locations = new LinkedHashSet<ResourceLocation>();
        for (Block block : Block.REGISTRY) {
            for (ResourceLocation loc : mapper.getBlockstateLocations(block)) {
                locations.add(this.getBlockstateLocation(loc));
            }
        }
        this.liteoptimizer$preloader.preloadBlockStates(this.resourceManager, locations);
    }

    @Inject(method = "getModelBlockDefinition", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$usePreloadedBlockState(
            ResourceLocation location,
            CallbackInfoReturnable<ModelBlockDefinition> cir) {
        if (this.liteoptimizer$preloader == null) {
            return;
        }
        ResourceLocation blockstateLoc = this.getBlockstateLocation(location);
        ModelBlockDefinition cached = this.blockDefinitions.get(blockstateLoc);
        if (cached != null) {
            cir.setReturnValue(cached);
            return;
        }
        ModelBlockDefinition preloaded = this.liteoptimizer$preloader.takeBlockDefinition(blockstateLoc);
        if (preloaded != null) {
            this.blockDefinitions.put(blockstateLoc, preloaded);
            cir.setReturnValue(preloaded);
        }
    }

    @Inject(method = "loadVariantModels", at = @At("HEAD"))
    private void liteoptimizer$preloadBlockModels(CallbackInfo ci) {
        if (this.liteoptimizer$preloader == null) {
            return;
        }
        Set<ResourceLocation> locations = new LinkedHashSet<ResourceLocation>();
        for (VariantList list : this.variants.values()) {
            for (Variant variant : list.getVariantList()) {
                locations.add(variant.getModelLocation());
            }
        }
        for (ModelBlockDefinition def : this.multipartVariantMap.keySet()) {
            for (VariantList list : def.getMultipartVariants()) {
                for (Variant variant : list.getVariantList()) {
                    locations.add(variant.getModelLocation());
                }
            }
        }
        this.liteoptimizer$preloader.preloadModels(this.resourceManager, locations);
    }

    @Inject(
        method = "loadItemModels",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/block/model/ModelBakery;registerVariantNames()V",
            shift = At.Shift.AFTER
        )
    )
    private void liteoptimizer$preloadItemModels(CallbackInfo ci) {
        if (this.liteoptimizer$preloader == null) {
            return;
        }
        List<ResourceLocation> locations = new ArrayList<ResourceLocation>();
        for (Item item : Item.REGISTRY) {
            for (String name : this.getVariantNames(item)) {
                locations.add(this.getItemLocation(name));
            }
        }
        this.liteoptimizer$preloader.preloadModels(this.resourceManager, locations);
    }

    @Inject(method = "loadModel", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$usePreloadedModel(
            ResourceLocation location,
            CallbackInfoReturnable<ModelBlock> cir) {
        if (this.liteoptimizer$preloader == null) {
            return;
        }
        ModelBlock preloaded = this.liteoptimizer$preloader.takeModel(location);
        if (preloaded != null) {
            cir.setReturnValue(preloaded);
        }
    }

    @Inject(method = "loadModelsCheck", at = @At("RETURN"))
    private void liteoptimizer$clearPreloadedAfterLoad(CallbackInfo ci) {
        if (this.liteoptimizer$preloader != null) {
            this.liteoptimizer$preloader.clear();
        }
    }

    @Inject(method = "setupModelRegistry", at = @At("RETURN"))
    private void liteoptimizer$endPreload(CallbackInfoReturnable<IRegistry<ModelResourceLocation, IBakedModel>> cir) {
        if (this.liteoptimizer$preloader != null) {
            this.liteoptimizer$preloader.clear();
            this.liteoptimizer$preloader = null;
        }
    }
}
