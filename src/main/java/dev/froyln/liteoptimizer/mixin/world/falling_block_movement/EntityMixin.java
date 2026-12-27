package dev.froyln.liteoptimizer.mixin.world.falling_block_movement;

import java.util.Collections;
import java.util.List;
import java.util.Random;

import net.minecraft.entity.Entity;
import net.minecraft.entity.MoverType;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.FallingMovementHelper;
import dev.froyln.liteoptimizer.world.MoveBoxPool;

/**
 * Catalog row world/falling_block_movement.
 *
 * Targets {@link Entity#move} (not {@code EntityFallingBlock#onUpdate}) so it stays
 * conflict-free with {@code Kisde-Carpet}'s redirect on {@code EntityFallingBlock.onUpdate}.
 */
@Mixin(Entity.class)
public abstract class EntityMixin {
    @Shadow public World world;
    @Shadow public boolean noClip;
    @Shadow protected boolean isInWeb;
    @Shadow public float stepHeight;
    @Shadow public boolean collidedHorizontally;
    @Shadow public boolean collidedVertically;
    @Shadow public boolean collided;
    @Shadow public boolean onGround;
    @Shadow public float fallDistance;
    @Shadow protected Random rand;
    @Shadow private int fire;

    @Shadow public abstract AxisAlignedBB getEntityBoundingBox();
    @Shadow public abstract void setEntityBoundingBox(AxisAlignedBB bb);
    @Shadow public abstract void resetPositionToBB();
    @Shadow protected abstract int getFireImmuneTicks();
    @Shadow public abstract boolean isBurning();
    @Shadow public abstract boolean isWet();
    @Shadow public abstract void playSound(SoundEvent soundIn, float volume, float pitch);

    private boolean liteoptimizer$zeroMove;

    @Inject(method = "move", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastFallingAndZeroMove(MoverType type, double x, double y, double z, CallbackInfo ci) {
        this.liteoptimizer$zeroMove = false;
        if (this.noClip || type == MoverType.PISTON || this.isInWeb) {
            return;
        }
        if (x == 0.0D && y == 0.0D && z == 0.0D) {
            this.liteoptimizer$zeroMove = true;
            return;
        }
        if (type == MoverType.SELF && this.stepHeight == 0.0F && FallingMovementHelper.isTargetEntity((Entity) (Object) this)) {
            AxisAlignedBB bb = this.getEntityBoundingBox();
            if (FallingMovementHelper.isEmptyAirSweep(this.world, (Entity) (Object) this, bb, x, y, z)) {
                this.setEntityBoundingBox(bb.offset(x, y, z));
                this.resetPositionToBB();
                this.collidedHorizontally = false;
                this.collidedVertically = false;
                this.onGround = false;
                this.collided = false;
                if (y < 0.0D) {
                    this.fallDistance = (float) ((double) this.fallDistance - y);
                }
                if (this.fire <= 0) {
                    this.fire = -this.getFireImmuneTicks();
                }
                if (this.isBurning() && this.isWet()) {
                    this.playSound(SoundEvents.ENTITY_GENERIC_EXTINGUISH_FIRE, 0.7F, 1.6F + (this.rand.nextFloat() - this.rand.nextFloat()) * 0.4F);
                    this.fire = -this.getFireImmuneTicks();
                }
                ci.cancel();
            }
        }
    }

    @Redirect(
        method = "move",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;getCollisionBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;",
            ordinal = 3
        )
    )
    private List<AxisAlignedBB> liteoptimizer$skipCollisionBoxesOnZeroMove(World world, Entity entity, AxisAlignedBB aabb) {
        if (this.liteoptimizer$zeroMove) {
            this.liteoptimizer$zeroMove = false;
            MoveBoxPool.skip();
            return Collections.emptyList();
        }
        return MoveBoxPool.query(world, entity, aabb);
    }

    @Inject(method = "move", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;resetPositionToBB()V", ordinal = 1))
    private void liteoptimizer$releaseBoxes(MoverType type, double x, double y, double z, CallbackInfo ci) {
        MoveBoxPool.release();
    }

    @Inject(method = "move", at = @At("RETURN"))
    private void liteoptimizer$clearZeroMove(MoverType type, double x, double y, double z, CallbackInfo ci) {
        this.liteoptimizer$zeroMove = false;
    }
}
