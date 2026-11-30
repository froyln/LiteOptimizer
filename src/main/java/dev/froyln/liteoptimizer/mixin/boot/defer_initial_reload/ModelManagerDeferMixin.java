package dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload;

import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.util.registry.IRegistry;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Guards {@link ModelManager#getModel} while {@code ModelManager}'s initial reload is deferred:
 * {@code RenderItem.<init>} calls {@code ItemModelMesher.register -> getModel} before LiteLoader's
 * {@code onStartupComplete} runs the real {@code ModelManager} + {@code RenderItem} reload.
 */
@Mixin(ModelManager.class)
public abstract class ModelManagerDeferMixin {
    @Shadow
    private IRegistry<ModelResourceLocation, IBakedModel> modelRegistry;

    @Shadow
    private IBakedModel defaultModel;

    @Inject(method = "getModel", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$guardBeforeFirstReload(ModelResourceLocation modelLocation, CallbackInfoReturnable<IBakedModel> cir) {
        if (this.modelRegistry == null) {
            cir.setReturnValue(this.defaultModel);
        }
    }
}
