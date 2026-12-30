package dev.froyln.liteoptimizer.mixin.world.entity_fluid_checks;

import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.froyln.liteoptimizer.world.chunk.CountedContainer;
import dev.froyln.liteoptimizer.world.chunk.SectionRefCounts;

@Mixin(BlockStateContainer.class)
public abstract class BlockStateContainerMixin implements CountedContainer {
    @Shadow private int bits;
    @Shadow protected IBlockStatePalette palette;
    @Shadow protected BitArray storage;

    @Override
    public long liteoptimizer$countBlocks() {
        if (((Object) this).getClass() != BlockStateContainer.class || this.storage.getClass() != BitArray.class) {
            return -1L;
        }
        return SectionRefCounts.count(this.storage.getBackingLongArray(), this.bits, this.palette);
    }
}
