package dev.froyln.liteoptimizer.mixin.render.idle_client_te_sleep;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.render.IClientSleepableTileEntity;

/**
 * Sleeps idle closed chests on the client after {@code update()} settles so storage halls stop
 * ticking thousands of static chests every tick. Wakes on block events, neighbor updates, NBT
 * reads, or invalidation.
 */
@Mixin(TileEntityChest.class)
public abstract class TileEntityChestSleepMixin extends TileEntity implements IClientSleepableTileEntity {
    @Shadow public boolean adjacentChestChecked;
    @Shadow public int numPlayersUsing;
    @Shadow public float lidAngle;
    @Shadow public float prevLidAngle;

    @Unique private boolean liteoptimizer$clientSleeping;

    @Override
    public boolean liteoptimizer$isClientSleeping() {
        return this.liteoptimizer$clientSleeping
                && !this.isInvalid()
                && this.adjacentChestChecked
                && this.numPlayersUsing == 0
                && this.lidAngle == 0.0F
                && this.prevLidAngle == 0.0F;
    }

    @Override
    public void liteoptimizer$wakeClientTick() {
        this.liteoptimizer$clientSleeping = false;
    }

    @Inject(method = "update", at = @At("RETURN"))
    private void liteoptimizer$sleepWhenIdle(CallbackInfo ci) {
        if (this.world != null
                && this.world.isRemote
                && !this.isInvalid()
                && this.adjacentChestChecked
                && this.numPlayersUsing == 0
                && this.lidAngle == 0.0F
                && this.prevLidAngle == 0.0F) {
            this.liteoptimizer$clientSleeping = true;
        }
    }

    @Inject(method = "receiveClientEvent", at = @At("HEAD"))
    private void liteoptimizer$wakeOnEvent(int id, int type, CallbackInfoReturnable<Boolean> cir) {
        this.liteoptimizer$clientSleeping = false;
    }

    @Inject(method = "updateContainingBlockInfo", at = @At("HEAD"))
    private void liteoptimizer$wakeOnBlockInfo(CallbackInfo ci) {
        this.liteoptimizer$clientSleeping = false;
    }

    @Inject(method = "setNeighbor", at = @At("HEAD"))
    private void liteoptimizer$wakeOnNeighbor(TileEntityChest chestTe, EnumFacing side, CallbackInfo ci) {
        this.liteoptimizer$clientSleeping = false;
    }

    @Inject(method = "readFromNBT", at = @At("HEAD"))
    private void liteoptimizer$wakeOnRead(NBTTagCompound compound, CallbackInfo ci) {
        this.liteoptimizer$clientSleeping = false;
    }

    @Inject(method = "invalidate", at = @At("HEAD"))
    private void liteoptimizer$wakeOnInvalidate(CallbackInfo ci) {
        this.liteoptimizer$clientSleeping = false;
    }
}
