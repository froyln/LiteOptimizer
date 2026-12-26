package dev.froyln.liteoptimizer.mixin.world.fast_portals_pathcache;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.portals.PortalBlockIndex;

/**
 * Populates {@link Teleporter#destinationCoordinateCache} via {@link PortalBlockIndex} on cache
 * misses instead of scanning 257x256x257 blocks.
 */
@Mixin(Teleporter.class)
public abstract class TeleporterPortalMixin {
    @Shadow @Final private WorldServer world;
    @Shadow @Final private Long2ObjectMap<Teleporter.PortalPosition> destinationCoordinateCache;

    @Inject(method = "placeInExistingPortal(Lnet/minecraft/entity/Entity;F)Z", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$indexedPortalLookup(Entity entityIn, float rotationYaw, CallbackInfoReturnable<Boolean> cir) {
        int ex = MathHelper.floor(entityIn.posX);
        int ey = MathHelper.floor(entityIn.posY);
        int ez = MathHelper.floor(entityIn.posZ);
        long key = ChunkPos.asLong(ex, ez);
        if (this.destinationCoordinateCache.containsKey(key)) {
            return;
        }
        BlockPos found = PortalBlockIndex.findNearestPortal(this.world, ex, ey, ez, 128);
        if (found == null) {
            cir.setReturnValue(false);
            return;
        }
        Teleporter self = (Teleporter) (Object) this;
        this.destinationCoordinateCache.put(key, self.new PortalPosition(found, this.world.getTotalWorldTime()));
    }
}
