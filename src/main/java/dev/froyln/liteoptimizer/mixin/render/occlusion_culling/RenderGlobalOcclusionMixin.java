package dev.froyln.liteoptimizer.mixin.render.occlusion_culling;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.occlusion.OcclusionCuller;

@Mixin(RenderGlobal.class)
public abstract class RenderGlobalOcclusionMixin {
    @Shadow @Final private Minecraft mc;
    @Shadow private WorldClient world;

    @Inject(method = "renderEntities", at = @At("HEAD"))
    private void liteoptimizer$occlusionBeginFrame(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        OcclusionCuller.beginFrame(this.mc, this.world, renderViewEntity, partialTicks);
    }

    @Inject(method = "markBlocksForUpdate", at = @At("HEAD"))
    private void liteoptimizer$occlusionInvalidateRange(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean updateImmediately, CallbackInfo ci) {
        OcclusionCuller.invalidateBlockRange(minX, minY, minZ, maxX, maxY, maxZ);
    }

    @Inject(method = "loadRenderers", at = @At("HEAD"))
    private void liteoptimizer$occlusionResetOnLoad(CallbackInfo ci) {
        OcclusionCuller.reset();
    }

    @Inject(method = "setWorldAndLoadRenderers", at = @At("HEAD"))
    private void liteoptimizer$occlusionResetOnWorld(WorldClient worldClientIn, CallbackInfo ci) {
        OcclusionCuller.reset();
    }
}
