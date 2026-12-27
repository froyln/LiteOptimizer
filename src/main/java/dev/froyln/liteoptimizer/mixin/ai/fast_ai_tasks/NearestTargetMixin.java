package dev.froyln.liteoptimizer.mixin.ai.fast_ai_tasks;

import net.minecraft.entity.ai.EntityAINearestAttackableTarget;
import net.minecraft.util.math.AxisAlignedBB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(EntityAINearestAttackableTarget.class)
public abstract class NearestTargetMixin {
    private AxisAlignedBB liteoptimizer$source;
    private AxisAlignedBB liteoptimizer$area;
    private long liteoptimizer$range;

    // Share immutable search bounds while stationary. Never cache candidates.
    @Redirect(method = "getTargetableArea", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/math/AxisAlignedBB;grow(DDD)Lnet/minecraft/util/math/AxisAlignedBB;"))
    private AxisAlignedBB liteoptimizer$grow(AxisAlignedBB box, double x, double y, double z) {
        long range = Double.doubleToRawLongBits(x);
        if (box.getClass() != AxisAlignedBB.class || y != 4.0D || range != Double.doubleToRawLongBits(z)) {
            return box.grow(x, y, z);
        }
        if (box != liteoptimizer$source || range != liteoptimizer$range) {
            liteoptimizer$area = box.grow(x, y, z);
            liteoptimizer$source = box;
            liteoptimizer$range = range;
        }
        return liteoptimizer$area;
    }
}
