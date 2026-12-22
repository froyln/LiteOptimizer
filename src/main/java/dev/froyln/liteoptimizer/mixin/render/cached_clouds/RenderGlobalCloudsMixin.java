package dev.froyln.liteoptimizer.mixin.render.cached_clouds;

import dev.froyln.liteoptimizer.render.CachedCloudsRenderer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Replaces per-frame Fast and Fancy cloud tessellation with cached GPU VBOs. */
@Mixin(RenderGlobal.class)
public abstract class RenderGlobalCloudsMixin {
    @Shadow @Final private static ResourceLocation CLOUDS_TEXTURES;
    @Shadow @Final private Minecraft mc;
    @Shadow @Final private TextureManager renderEngine;
    @Shadow private WorldClient world;
    @Shadow private int cloudTickCounter;

    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$renderCachedClouds(float partialTicks, int pass, double x, double y, double z, CallbackInfo ci) {
        if (!this.mc.world.provider.isSurfaceWorld()) {
            return;
        }
        int mode = this.mc.gameSettings.shouldRenderClouds();
        if (CachedCloudsRenderer.render(mode, this.world, this.renderEngine, CLOUDS_TEXTURES,
                this.cloudTickCounter, partialTicks, pass, x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "onResourceManagerReload", at = @At("HEAD"))
    private void liteoptimizer$clearCloudsOnReload(IResourceManager resourceManager, CallbackInfo ci) {
        CachedCloudsRenderer.clear();
    }

    @Inject(method = "loadRenderers", at = @At("HEAD"))
    private void liteoptimizer$clearCloudsOnRendererReload(CallbackInfo ci) {
        CachedCloudsRenderer.clear();
    }

    @Inject(method = "setWorldAndLoadRenderers", at = @At("HEAD"))
    private void liteoptimizer$clearCloudsOnUnload(WorldClient worldClientIn, CallbackInfo ci) {
        if (worldClientIn == null) {
            CachedCloudsRenderer.clear();
        }
    }
}
