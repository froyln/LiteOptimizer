package dev.froyln.liteoptimizer.mixin.world.fast_portals_pathcache;

import dev.froyln.liteoptimizer.world.portals.PortalPalette;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(BlockStateContainer.class)
public abstract class BlockStateContainerMixin implements PortalPalette {
    @Shadow protected IBlockStatePalette palette;
    @Shadow private int bits;

    @Override
    public boolean liteoptimizer$mayContainPortal() {
        return PortalPalette.mayContainPortal(this.palette, this.bits);
    }
}
