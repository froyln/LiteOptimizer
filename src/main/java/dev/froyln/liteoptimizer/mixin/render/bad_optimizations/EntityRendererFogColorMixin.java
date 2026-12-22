package dev.froyln.liteoptimizer.mixin.render.bad_optimizations;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.util.math.Vec3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates repeated {@code Math.pow} evaluation and per-frame sunrise-direction {@link Vec3d}
 * allocation inside {@link EntityRenderer#updateFogColor}.
 */
@Mixin(EntityRenderer.class)
public abstract class EntityRendererFogColorMixin {
    private static final Vec3d VEC_NEG_X = new Vec3d(-1.0D, 0.0D, 0.0D);
    private static final Vec3d VEC_POS_X = new Vec3d(1.0D, 0.0D, 0.0D);

    private boolean liteoptimizer$hasPowCache;
    private long liteoptimizer$lastBaseBits;
    private long liteoptimizer$lastExpBits;
    private double liteoptimizer$lastPow;

    @Redirect(
        method = "updateFogColor",
        at = @At(value = "INVOKE", target = "Ljava/lang/Math;pow(DD)D")
    )
    private double liteoptimizer$cachedPow(double base, double exp) {
        long baseBits = Double.doubleToRawLongBits(base);
        long expBits = Double.doubleToRawLongBits(exp);
        if (this.liteoptimizer$hasPowCache
                && this.liteoptimizer$lastBaseBits == baseBits
                && this.liteoptimizer$lastExpBits == expBits) {
            return this.liteoptimizer$lastPow;
        }
        double value = Math.pow(base, exp);
        this.liteoptimizer$lastBaseBits = baseBits;
        this.liteoptimizer$lastExpBits = expBits;
        this.liteoptimizer$lastPow = value;
        this.liteoptimizer$hasPowCache = true;
        return value;
    }

    @Redirect(
        method = "updateFogColor",
        at = @At(value = "NEW", target = "net/minecraft/util/math/Vec3d")
    )
    private Vec3d liteoptimizer$reuseSunVector(double x, double y, double z) {
        if (y == 0.0D && z == 0.0D) {
            if (x == -1.0D) {
                return VEC_NEG_X;
            }
            if (x == 1.0D) {
                return VEC_POS_X;
            }
        }
        return new Vec3d(x, y, z);
    }
}
