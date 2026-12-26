package dev.froyln.liteoptimizer.mixin.render.occlusion_culling;

import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.render.occlusion.OcclusionCuller;

@Mixin(TileEntityRendererDispatcher.class)
public abstract class TileEntityOcclusionMixin {
    @Inject(method = "render(Lnet/minecraft/tileentity/TileEntity;FI)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$cullOccludedTileEntity(TileEntity te, float partialTicks, int destroyStage, CallbackInfo ci) {
        if (destroyStage < 0 && OcclusionCuller.isTileEntityOccluded(te)) {
            ci.cancel();
        }
    }
}
