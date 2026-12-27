package dev.froyln.liteoptimizer.mixin.world.fast_world_micro;

import net.minecraft.world.border.WorldBorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caches clamped {@link WorldBorder} bounds when the border is stationary (zero size transition),
 * avoiding repeated {@code getDiameter()} and clamping checks on hot entity/collision queries.
 */
@Mixin(WorldBorder.class)
public abstract class WorldBorderFastMixin {
    @Shadow private double centerX;
    @Shadow private double centerZ;
    @Shadow private double startDiameter;
    @Shadow private double endDiameter;
    @Shadow private int worldSize;

    @Unique private boolean liteoptimizer$boundsValid;
    @Unique private double liteoptimizer$minX;
    @Unique private double liteoptimizer$maxX;
    @Unique private double liteoptimizer$minZ;
    @Unique private double liteoptimizer$maxZ;

    @Unique
    private void liteoptimizer$ensureBounds() {
        if (this.liteoptimizer$boundsValid) {
            return;
        }
        double half = this.startDiameter * 0.5D;
        double ws = (double) this.worldSize;
        double minX = this.centerX - half;
        if (minX < -ws) minX = -ws;
        double maxX = this.centerX + half;
        if (maxX > ws) maxX = ws;
        double minZ = this.centerZ - half;
        if (minZ < -ws) minZ = -ws;
        double maxZ = this.centerZ + half;
        if (maxZ > ws) maxZ = ws;
        this.liteoptimizer$minX = minX;
        this.liteoptimizer$maxX = maxX;
        this.liteoptimizer$minZ = minZ;
        this.liteoptimizer$maxZ = maxZ;
        this.liteoptimizer$boundsValid = true;
    }

    @Inject(method = "minX", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastMinX(CallbackInfoReturnable<Double> cir) {
        if (this.startDiameter == this.endDiameter) {
            this.liteoptimizer$ensureBounds();
            cir.setReturnValue(Double.valueOf(this.liteoptimizer$minX));
        }
    }

    @Inject(method = "maxX", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastMaxX(CallbackInfoReturnable<Double> cir) {
        if (this.startDiameter == this.endDiameter) {
            this.liteoptimizer$ensureBounds();
            cir.setReturnValue(Double.valueOf(this.liteoptimizer$maxX));
        }
    }

    @Inject(method = "minZ", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastMinZ(CallbackInfoReturnable<Double> cir) {
        if (this.startDiameter == this.endDiameter) {
            this.liteoptimizer$ensureBounds();
            cir.setReturnValue(Double.valueOf(this.liteoptimizer$minZ));
        }
    }

    @Inject(method = "maxZ", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastMaxZ(CallbackInfoReturnable<Double> cir) {
        if (this.startDiameter == this.endDiameter) {
            this.liteoptimizer$ensureBounds();
            cir.setReturnValue(Double.valueOf(this.liteoptimizer$maxZ));
        }
    }

    @Inject(method = {"setCenter", "setSize", "setTransition(D)V", "setTransition(DDJ)V"}, at = @At("RETURN"))
    private void liteoptimizer$invalidateBounds(CallbackInfo ci) {
        this.liteoptimizer$boundsValid = false;
    }
}
