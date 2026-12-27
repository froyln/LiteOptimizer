package dev.froyln.liteoptimizer.mixin.world.fast_tile_entity_ticks;

import dev.froyln.liteoptimizer.world.te.IBeamSegmentHeight;
import net.minecraft.tileentity.TileEntityBeacon;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Allows {@code FastTileEntityHelper} to advance a beacon beam segment across an entire empty
 * chunk section in one addition.
 */
@Mixin(TileEntityBeacon.BeamSegment.class)
public abstract class BeamSegmentHeightMixin implements IBeamSegmentHeight {
    @Shadow
    private int height;

    @Override
    public void liteoptimizer$addHeight(int delta) {
        this.height += delta;
    }
}
