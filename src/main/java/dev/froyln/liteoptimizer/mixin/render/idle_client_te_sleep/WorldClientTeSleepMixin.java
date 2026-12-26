package dev.froyln.liteoptimizer.mixin.render.idle_client_te_sleep;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.render.IClientSleepableTileEntity;

/**
 * Skips client-side {@code ITickable.update()} dispatch for sleeping storage tile entities in
 * {@code World.updateEntities} without interfering with deferred tile-entity removal.
 */
@Mixin(World.class)
public abstract class WorldClientTeSleepMixin {
    @Shadow @Final public boolean isRemote;

    @Redirect(
        method = "updateEntities",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntity;hasWorld()Z")
    )
    private boolean liteoptimizer$skipSleepingClientTileEntity(TileEntity tileEntity) {
        if (this.isRemote
                && tileEntity instanceof IClientSleepableTileEntity
                && ((IClientSleepableTileEntity) tileEntity).liteoptimizer$isClientSleeping()) {
            return false;
        }
        return tileEntity.hasWorld();
    }
}
