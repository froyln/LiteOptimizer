package dev.froyln.liteoptimizer.mixin.boot.parallel_mipmaps;

import java.lang.ref.WeakReference;
import java.util.List;

import net.minecraft.client.renderer.texture.Stitcher;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResourceManager;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.boot.ParallelMipmapGenerator;

/** Runs CPU mipmap generation in parallel after stitching while preserving main-thread upload order. */
@Mixin(TextureMap.class)
public abstract class TextureMapMixin {
    @Shadow
    private int mipmapLevels;

    @Shadow @Final
    private TextureAtlasSprite missingImage;

    @Shadow @Final
    private String basePath;

    @Unique
    private WeakReference<IResourceManager> liteoptimizer$mipmapResources;

    @Inject(method = "loadTextureAtlas", at = @At("HEAD"))
    private void liteoptimizer$beginMipmaps(IResourceManager resourceManager, CallbackInfo ci) {
        this.liteoptimizer$mipmapResources = new WeakReference<IResourceManager>(resourceManager);
        ParallelMipmapGenerator.clear(this);
    }

    @Redirect(
        method = "loadTextureAtlas",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/texture/Stitcher;getStichSlots()Ljava/util/List;"
        )
    )
    private List<TextureAtlasSprite> liteoptimizer$generateMipmapsParallel(Stitcher stitcher) {
        List<TextureAtlasSprite> slots = stitcher.getStichSlots();
        WeakReference<IResourceManager> ref = this.liteoptimizer$mipmapResources;
        IResourceManager resources = ref != null ? ref.get() : null;
        try {
            ParallelMipmapGenerator.generateParallel(
                this, resources, slots, this.missingImage, this.mipmapLevels, this.basePath
            );
        } finally {
            this.liteoptimizer$mipmapResources = null;
        }
        return slots;
    }

    @Inject(method = "generateMipmaps", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipCompletedMipmaps(
        IResourceManager resourceManager,
        TextureAtlasSprite sprite,
        CallbackInfoReturnable<Boolean> cir
    ) {
        if (ParallelMipmapGenerator.consumeCompleted(this, sprite)) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "loadTextureAtlas", at = @At("RETURN"))
    private void liteoptimizer$endMipmaps(IResourceManager resourceManager, CallbackInfo ci) {
        this.liteoptimizer$mipmapResources = null;
        ParallelMipmapGenerator.clear(this);
    }
}
