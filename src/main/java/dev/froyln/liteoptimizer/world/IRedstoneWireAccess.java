package dev.froyln.liteoptimizer.world;

import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * Bridge interface giving {@link FastRedstoneHandler} access to {@code BlockRedstoneWire}'s
 * power-providing flag and connection query without referencing any mixin class.
 */
public interface IRedstoneWireAccess {
    boolean liteoptimizer$getCanProvidePower();

    void liteoptimizer$setCanProvidePower(boolean value);

    boolean liteoptimizer$isPowerSourceAt(IBlockAccess world, BlockPos pos, EnumFacing side);
}
