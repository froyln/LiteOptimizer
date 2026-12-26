package dev.froyln.liteoptimizer.mixin.render.idle_client_te_sleep;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityEnderChest;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.render.IClientSleepableTileEntity;

/**
 * Sleeps idle closed ender chests on the client after {@code update()} settles. Wakes on block
 * events or invalidation.
 */
@Mixin(TileEntityEnderChest.class)
public abstract class TileEntityEnderChestSleepMixin extends TileEntity implements IClientSleepableTileEntity {
    @Shadow public int numPlayersUsing;
    @Shadow public float lidAngle;
    @Shadow public float prevLidAngle;

    @Unique private boolean liteoptimizer$clientSleeping;

    @Override
    public boolean liteoptimizer$isClientSleeping() {
        return this.liteoptimizer$clientSleeping
                && !this.isInvalid()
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

    @Inject(method = "invalidate", at = @At("HEAD"))
    private void liteoptimizer$wakeOnInvalidate(CallbackInfo ci) {
        this.liteoptimizer$clientSleeping = false;
    }
}
