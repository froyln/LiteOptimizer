package dev.froyln.liteoptimizer.mixin.memory.baked_quad_dedup;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.memory.BakedQuadDedup;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelBakery;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.util.registry.IRegistry;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Scopes deduplication to ModelManager's call to ModelBakery, not the whole reload. */
@Mixin(ModelManager.class)
public abstract class ModelBakeryMixin {
    @Redirect(method = "onResourceManagerReload(Lnet/minecraft/client/resources/IResourceManager;)V",
              at = @At(value = "INVOKE",
                       target = "Lnet/minecraft/client/renderer/block/model/ModelBakery;setupModelRegistry()Lnet/minecraft/util/registry/IRegistry;"),
              require = 1)
    private IRegistry<ModelResourceLocation, IBakedModel> liteoptimizer$bakeWithDedup(ModelBakery bakery) {
        if (!Config.isActive(Option.BAKED_QUAD_DEDUP)) {
            return bakery.setupModelRegistry();
        }
        return BakedQuadDedup.duringBake(bakery::setupModelRegistry);
    }
}
