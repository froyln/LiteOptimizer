package dev.froyln.liteoptimizer.mixin.world.fast_tile_entity_ticks;

import java.util.List;

import dev.froyln.liteoptimizer.world.te.FastTileEntityHelper;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Replaces {@link TileEntityBeacon}'s vertical beam and pyramid scans with direct
 * {@code ExtendedBlockStorage} section reads while preserving exact color mixing and advancements.
 */
@Mixin(TileEntityBeacon.class)
public abstract class TileEntityBeaconFastMixin {
    @Shadow
    @Final
    private List<TileEntityBeacon.BeamSegment> beamSegments;

    @Shadow
    private boolean isComplete;

    @Shadow
    private int levels;

    @Inject(method = "updateSegmentColors", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastUpdateSegmentColors(CallbackInfo ci) {
        TileEntityBeacon self = (TileEntityBeacon) (Object) this;
        World world = ((TileEntity) self).getWorld();
        if (world == null) {
            return;
        }
        int prevLevels = this.levels;
        BlockPos pos = self.getPos();
        int bx = pos.getX();
        int by = pos.getY();
        int bz = pos.getZ();
        this.levels = 0;
        this.isComplete = FastTileEntityHelper.scanBeamSegments(world, pos, this.beamSegments);
        if (this.isComplete) {
            this.levels = FastTileEntityHelper.computePyramidLevels(world, bx, by, bz);
            if (this.levels == 0) {
                this.isComplete = false;
            }
        }
        if (!world.isRemote && prevLevels < this.levels) {
            AxisAlignedBB box = new AxisAlignedBB(bx, by, bz, bx, by - 4, bz).grow(10.0D, 5.0D, 10.0D);
            List<EntityPlayerMP> players = world.getEntitiesWithinAABB(EntityPlayerMP.class, box);
            for (int i = 0, n = players.size(); i < n; i++) {
                CriteriaTriggers.CONSTRUCT_BEACON.trigger(players.get(i), self);
            }
        }
        ci.cancel();
    }
}
