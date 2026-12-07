package dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.registry.IRegistry;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Guards {@link ModelManager#getModel} while {@code ModelManager}'s initial reload is deferred:
 * {@code RenderItem.<init>} calls {@code ItemModelMesher.register -> getModel} before LiteLoader's
 * {@code onStartupComplete} runs the real {@code ModelManager} + {@code RenderItem} reload.
 * LiteMod.init can also query models in this window. Expose a non-null placeholder without baking
 * the atlas before LiteLoader has loaded the mod resource packs.
 */
@Mixin(ModelManager.class)
public abstract class ModelManagerDeferMixin {
    @Shadow
    private IRegistry<ModelResourceLocation, IBakedModel> modelRegistry;

    @Shadow
    private IBakedModel defaultModel;

    @Shadow
    public abstract TextureMap getTextureMap();

    @Unique
    private IBakedModel liteoptimizer$startupModel;

    @Inject(method = "getModel", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$guardBeforeFirstReload(ModelResourceLocation modelLocation, CallbackInfoReturnable<IBakedModel> cir) {
        if (this.modelRegistry != null) {
            return;
        }
        if (this.defaultModel != null) {
            cir.setReturnValue(this.defaultModel);
            return;
        }
        if (this.liteoptimizer$startupModel == null) {
            List<BakedQuad> noQuads = Collections.emptyList();
            Map<EnumFacing, List<BakedQuad>> faceQuads = new EnumMap<>(EnumFacing.class);
            for (EnumFacing face : EnumFacing.values()) {
                faceQuads.put(face, noQuads);
            }
            this.liteoptimizer$startupModel = new SimpleBakedModel(noQuads, faceQuads, false, false,
                this.getTextureMap().getMissingSprite(), ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
        }
        cir.setReturnValue(this.liteoptimizer$startupModel);
    }
}
