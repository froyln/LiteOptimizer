package dev.froyln.liteoptimizer.mixin.render.extended_azdo_instancing;

import dev.froyln.liteoptimizer.render.instanced.BeaconBeamBatcher;
import net.minecraft.client.renderer.tileentity.TileEntityBeaconRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Redirects {@code TileEntityBeaconRenderer.renderBeamSegment} into {@link BeaconBeamBatcher} so
 * all visible beacon beams draw in two batched passes (inner opaque + outer translucent glow).
 */
@Mixin(TileEntityBeaconRenderer.class)
public abstract class TileEntityBeaconBatchMixin {
    @Inject(
        method = "renderBeamSegment(DDDDDDII[FDD)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private static void liteoptimizer$batchBeaconBeam(
            double x, double y, double z,
            double partialTicks, double textureScale, double totalWorldTime,
            int yOffset, int height, float[] colors,
            double beamRadius, double glowRadius, CallbackInfo ci) {
        if (BeaconBeamBatcher.tryEnqueue(x, y, z, partialTicks, textureScale, totalWorldTime, yOffset, height, colors, beamRadius, glowRadius)) {
            ci.cancel();
        }
    }
}
