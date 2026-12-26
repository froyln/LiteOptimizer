package dev.froyln.liteoptimizer.world;

import net.minecraft.block.BlockRedstoneWire;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

/**
 * Minecraft world adapter for {@link FastRedstoneSolver} plus allocation-free weak power bitmask
 * evaluation preserving exact vanilla connection rules (including Kisde-Carpet hooks into
 * {@code BlockRedstoneWire.canConnectTo}).
 */
public final class FastRedstoneHandler {
    private static final EnumFacing[] HORIZONTAL = {
        EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.NORTH, EnumFacing.EAST
    };

    private FastRedstoneHandler() {
    }

    public static IBlockState updateNetwork(final World world, final BlockRedstoneWire wire,
                                            BlockPos pos, IBlockState state) {
        final IRedstoneWireAccess access = (IRedstoneWireAccess) wire;
        IBlockState live = world.getBlockState(pos);
        final int removedOldPower = live.getBlock() == wire
                ? -1
                : state.getValue(BlockRedstoneWire.POWER).intValue();

        final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        int newPower = FastRedstoneSolver.solve(new FastRedstoneSolver.WireWorld() {
            @Override
            public boolean isWire(int x, int y, int z) {
                scratch.setPos(x, y, z);
                return world.getBlockState(scratch).getBlock() == wire;
            }

            @Override
            public int getWirePower(int x, int y, int z) {
                scratch.setPos(x, y, z);
                IBlockState st = world.getBlockState(scratch);
                return st.getBlock() == wire ? st.getValue(BlockRedstoneWire.POWER).intValue() : 0;
            }

            @Override
            public boolean isNormalCube(int x, int y, int z) {
                scratch.setPos(x, y, z);
                return world.getBlockState(scratch).isNormalCube();
            }

            @Override
            public int getExternalPower(int x, int y, int z) {
                scratch.setPos(x, y, z);
                boolean prev = access.liteoptimizer$getCanProvidePower();
                access.liteoptimizer$setCanProvidePower(false);
                try {
                    return world.getRedstonePowerFromNeighbors(scratch);
                } finally {
                    access.liteoptimizer$setCanProvidePower(prev);
                }
            }

            @Override
            public void setWirePower(int x, int y, int z, int power) {
                BlockPos target = new BlockPos(x, y, z);
                IBlockState cur = world.getBlockState(target);
                if (cur.getBlock() == wire) {
                    world.setBlockState(target, cur.withProperty(BlockRedstoneWire.POWER, Integer.valueOf(power)), 2);
                }
            }

            @Override
            public void notifyNeighbors(int x, int y, int z) {
                world.notifyNeighborsOfStateChange(new BlockPos(x, y, z), wire, false);
            }
        }, pos.getX(), pos.getY(), pos.getZ(), removedOldPower);

        if (removedOldPower >= 0) {
            return state;
        }
        return state.withProperty(BlockRedstoneWire.POWER, Integer.valueOf(newPower));
    }

    public static int computeWeakPower(BlockRedstoneWire wire, IBlockState state,
                                       IBlockAccess world, BlockPos pos, EnumFacing side) {
        IRedstoneWireAccess access = (IRedstoneWireAccess) wire;
        if (!access.liteoptimizer$getCanProvidePower()) {
            return 0;
        }
        int power = state.getValue(BlockRedstoneWire.POWER).intValue();
        if (power == 0) {
            return 0;
        }
        if (side == EnumFacing.UP) {
            return power;
        }
        if (!side.getAxis().isHorizontal()) {
            return 0;
        }
        int mask = 0;
        for (int i = 0; i < HORIZONTAL.length; i++) {
            EnumFacing dir = HORIZONTAL[i];
            if (access.liteoptimizer$isPowerSourceAt(world, pos, dir)) {
                mask |= (1 << dir.getHorizontalIndex());
            }
        }
        return matchesWeakPowerMask(mask, side.getHorizontalIndex(),
                side.rotateYCCW().getHorizontalIndex(), side.rotateY().getHorizontalIndex()) ? power : 0;
    }

    /** Pure-Java helper exposed for exhaustive parity verification against vanilla EnumSet logic. */
    public static boolean matchesWeakPowerMask(int horizontalMask, int sideIdx, int ccwIdx, int cwIdx) {
        if (horizontalMask == 0) {
            return true;
        }
        return (horizontalMask & (1 << sideIdx)) != 0
                && (horizontalMask & (1 << ccwIdx)) == 0
                && (horizontalMask & (1 << cwIdx)) == 0;
    }
}
