package dev.froyln.liteoptimizer.mixin.render.instanced_entity_models;

import java.util.List;

import dev.froyln.liteoptimizer.render.instanced.IInstancedModelPart;
import dev.froyln.liteoptimizer.render.instanced.InstancedEntityRenderer;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Registers vanilla {@link ModelBox} geometry in the shared mega-VBO and intercepts
 * {@code render}/{@code renderWithRotation} at {@code HEAD} (zero {@code @Redirect} conflict with
 * {@code ModelRendererFastMixin}) to queue whole skeletons purely in JOML CPU math.
 */
@Mixin(value = ModelRenderer.class, priority = 900)
public abstract class ModelRendererInstancedMixin implements IInstancedModelPart {
    @Shadow private boolean compiled;
    @Shadow public boolean isHidden;
    @Shadow public boolean showModel;
    @Shadow public float offsetX;
    @Shadow public float offsetY;
    @Shadow public float offsetZ;
    @Shadow public float rotationPointX;
    @Shadow public float rotationPointY;
    @Shadow public float rotationPointZ;
    @Shadow public float rotateAngleX;
    @Shadow public float rotateAngleY;
    @Shadow public float rotateAngleZ;
    @Shadow public List<ModelBox> cubeList;
    @Shadow public List<ModelRenderer> childModels;

    @Shadow
    private void compileDisplayList(float scale) {
        throw new AssertionError();
    }

    @Unique
    private int liteoptimizer$megaMeshId = -2;

    @Override
    public int liteoptimizer$getMegaMeshId() {
        return this.liteoptimizer$megaMeshId;
    }

    @Override
    public boolean liteoptimizer$isHidden() {
        return this.isHidden;
    }

    @Override
    public boolean liteoptimizer$isShowModel() {
        return this.showModel;
    }

    @Override
    public boolean liteoptimizer$isCompiled() {
        return this.compiled;
    }

    @Override
    public void liteoptimizer$ensureCompiled(float scale) {
        if (!this.compiled) {
            this.compileDisplayList(scale);
        }
    }

    @Override public float liteoptimizer$getOffsetX() { return this.offsetX; }
    @Override public float liteoptimizer$getOffsetY() { return this.offsetY; }
    @Override public float liteoptimizer$getOffsetZ() { return this.offsetZ; }
    @Override public float liteoptimizer$getRotPointX() { return this.rotationPointX; }
    @Override public float liteoptimizer$getRotPointY() { return this.rotationPointY; }
    @Override public float liteoptimizer$getRotPointZ() { return this.rotationPointZ; }
    @Override public float liteoptimizer$getRotAngleX() { return this.rotateAngleX; }
    @Override public float liteoptimizer$getRotAngleY() { return this.rotateAngleY; }
    @Override public float liteoptimizer$getRotAngleZ() { return this.rotateAngleZ; }
    @Override public List<ModelRenderer> liteoptimizer$getChildModels() { return this.childModels; }

    @Inject(method = "compileDisplayList", at = @At("RETURN"))
    private void liteoptimizer$registerMegaVboPart(float scale, CallbackInfo ci) {
        if (this.cubeList.isEmpty()) {
            this.liteoptimizer$megaMeshId = -3;
        } else {
            this.liteoptimizer$megaMeshId = InstancedEntityRenderer.registerPart(this.cubeList, scale);
        }
    }

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$tryInstanceRender(float scale, CallbackInfo ci) {
        if (InstancedEntityRenderer.tryEnqueueTree((ModelRenderer) (Object) this, scale)) {
            ci.cancel();
        }
    }

    @Inject(method = "renderWithRotation", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$tryInstanceRenderWithRotation(float scale, CallbackInfo ci) {
        if (InstancedEntityRenderer.tryEnqueueWithRotation((ModelRenderer) (Object) this, scale)) {
            ci.cancel();
        }
    }
}
