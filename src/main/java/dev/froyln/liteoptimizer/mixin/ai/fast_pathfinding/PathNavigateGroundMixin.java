package dev.froyln.liteoptimizer.mixin.ai.fast_pathfinding;

import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNavigateGround;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PathNavigateGround.class)
public abstract class PathNavigateGroundMixin extends PathNavigate {
    protected PathNavigateGroundMixin(EntityLiving entity, World world) {
        super(entity, world);
    }

    // Preserve getAllInBox order and immutable positions for modded passability callbacks.
    @Inject(method = "isPositionClear", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$forwardCells(int x, int y, int z, int width, int height, int depth,
            Vec3d start, double dx, double dz, CallbackInfoReturnable<Boolean> cir) {
        int endX = x + width, endY = y + height, endZ = z + depth;
        if (endX <= x || endY <= y || endZ <= z) return;
        for (int bz = z; bz < endZ; bz++) {
            double side = (bz + 0.5D - start.z) * dz;
            for (int by = y; by < endY; by++) {
                for (int bx = x; bx < endX; bx++) {
                    if ((bx + 0.5D - start.x) * dx + side < 0.0D) continue;
                    BlockPos pos = new BlockPos(bx, by, bz);
                    if (!this.world.getBlockState(pos).getBlock().isPassable(this.world, pos)) {
                        cir.setReturnValue(false);
                        return;
                    }
                }
            }
        }
        cir.setReturnValue(true);
    }
}
