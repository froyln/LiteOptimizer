package dev.froyln.liteoptimizer.mixin.render.idle_client_te_sleep;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityShulkerBox;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.render.IClientSleepableTileEntity;

/**
 * Sleeps idle closed shulker boxes on the client after {@code update()} settles. Wakes on block
 * events or NBT reads (and automatically guards {@code !isInvalid()}).
 */
@Mixin(TileEntityShulkerBox.class)
public abstract class TileEntityShulkerBoxSleepMixin extends TileEntity implements IClientSleepableTileEntity {
    @Shadow private TileEntityShulkerBox.AnimationStatus animationStatus;
    @Shadow private float progress;
    @Shadow private float progressOld;
    @Shadow private int openCount;

    @Unique private boolean liteoptimizer$clientSleeping;

    @Override
    public boolean liteoptimizer$isClientSleeping() {
        return this.liteoptimizer$clientSleeping
                && !this.isInvalid()
                && this.animationStatus == TileEntityShulkerBox.AnimationStatus.CLOSED
                && this.progress == 0.0F
                && this.progressOld == 0.0F
                && this.openCount == 0;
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
                && this.animationStatus == TileEntityShulkerBox.AnimationStatus.CLOSED
                && this.progress == 0.0F
                && this.progressOld == 0.0F
                && this.openCount == 0) {
            this.liteoptimizer$clientSleeping = true;
        }
    }

    @Inject(method = "receiveClientEvent", at = @At("HEAD"))
    private void liteoptimizer$wakeOnEvent(int id, int type, CallbackInfoReturnable<Boolean> cir) {
        this.liteoptimizer$clientSleeping = false;
    }

    @Inject(method = "readFromNBT", at = @At("HEAD"))
    private void liteoptimizer$wakeOnRead(NBTTagCompound compound, CallbackInfo ci) {
        this.liteoptimizer$clientSleeping = false;
    }
}
