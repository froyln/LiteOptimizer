package dev.froyln.liteoptimizer.mixin.render.fast_entity_models;

import java.util.List;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.FastEntityModelCompiler;

/**
 * Compiles all vanilla {@link ModelBox} cubes in a {@link ModelRenderer} into one batched draw
 * inside its display list, skips display list allocation for empty pivot nodes, and skips zero
 * {@code GlStateManager.translate(0, 0, 0)} calls.
 */
@Mixin(ModelRenderer.class)
public abstract class ModelRendererFastMixin {
    @Shadow private boolean compiled;
    @Shadow private int displayList;
    @Shadow public List<ModelBox> cubeList;

    @Inject(method = "compileDisplayList", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$compileBatchedDisplayList(float scale, CallbackInfo ci) {
        if (this.cubeList.isEmpty()) {
            this.displayList = 0;
            this.compiled = true;
            ci.cancel();
            return;
        }
        this.displayList = GLAllocation.generateDisplayLists(1);
        GlStateManager.glNewList(this.displayList, 4864);
        FastEntityModelCompiler.compileCubes(this.cubeList, Tessellator.getInstance().getBuffer(), scale);
        GlStateManager.glEndList();
        this.compiled = true;
        ci.cancel();
    }

    @Redirect(
        method = {"render", "renderWithRotation"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;translate(FFF)V")
    )
    private void liteoptimizer$skipZeroTranslate(float x, float y, float z) {
        if (x != 0.0F || y != 0.0F || z != 0.0F) {
            GlStateManager.translate(x, y, z);
        }
    }

    @Redirect(
        method = {"render", "renderWithRotation"},
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/GlStateManager;callList(I)V")
    )
    private void liteoptimizer$skipEmptyCallList(int list) {
        if (list != 0) {
            GlStateManager.callList(list);
        }
    }
}
