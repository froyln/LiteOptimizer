package dev.froyln.liteoptimizer.mixin.world.blockpos_garbage;

import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Catalog row world/blockpos_garbage: avoid per-tick BlockPos/MutableBlockPos allocations on Entity.
 */
@Mixin(Entity.class)
public abstract class EntityBlockPosMixin {
    @Shadow public World world;
    @Shadow protected boolean inWater;
    @Shadow public double posX;
    @Shadow public double posY;
    @Shadow public double posZ;

    @Shadow public abstract Entity getRidingEntity();
    @Shadow public abstract float getEyeHeight();

    @Inject(method = "isWet", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipRainPosWhenDry(CallbackInfoReturnable<Boolean> cir) {
        if (!this.inWater && !this.world.isRaining()) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "isInsideOfMaterial", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$isInsideOfMaterialPooled(Material materialIn, CallbackInfoReturnable<Boolean> cir) {
        if (this.getRidingEntity() instanceof EntityBoat) {
            cir.setReturnValue(false);
            return;
        }
        double eyeY = this.posY + (double) this.getEyeHeight();
        BlockPos.PooledMutableBlockPos pos = BlockPos.PooledMutableBlockPos.retain(this.posX, eyeY, this.posZ);
        try {
            IBlockState state = this.world.getBlockState(pos);
            if (state.getMaterial() == materialIn) {
                float liquidHeight = BlockLiquid.getLiquidHeightPercent(state.getBlock().getMetaFromState(state)) - 0.11111111F;
                float surfaceY = (float) (pos.getY() + 1) - liquidHeight;
                boolean inside = eyeY < (double) surfaceY;
                if (!inside && ((Object) this) instanceof EntityPlayer) {
                    cir.setReturnValue(false);
                } else {
                    cir.setReturnValue(inside);
                }
            } else {
                cir.setReturnValue(false);
            }
        } finally {
            pos.release();
        }
    }

    @Inject(method = "getBrightnessForRender", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getBrightnessForRenderPooled(CallbackInfoReturnable<Integer> cir) {
        BlockPos.PooledMutableBlockPos pos = BlockPos.PooledMutableBlockPos.retain(
                MathHelper.floor(this.posX), 0, MathHelper.floor(this.posZ));
        try {
            if (this.world.isBlockLoaded(pos)) {
                pos.setY(MathHelper.floor(this.posY + (double) this.getEyeHeight()));
                cir.setReturnValue(this.world.getCombinedLight(pos, 0));
            } else {
                cir.setReturnValue(0);
            }
        } finally {
            pos.release();
        }
    }

    @Inject(method = "getBrightness", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getBrightnessPooled(CallbackInfoReturnable<Float> cir) {
        BlockPos.PooledMutableBlockPos pos = BlockPos.PooledMutableBlockPos.retain(
                MathHelper.floor(this.posX), 0, MathHelper.floor(this.posZ));
        try {
            if (this.world.isBlockLoaded(pos)) {
                pos.setY(MathHelper.floor(this.posY + (double) this.getEyeHeight()));
                cir.setReturnValue(this.world.getLightBrightness(pos));
            } else {
                cir.setReturnValue(0.0F);
            }
        } finally {
            pos.release();
        }
    }
}
