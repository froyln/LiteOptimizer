package dev.froyln.liteoptimizer.world.worldgen;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Branch-and-bound BFS replacement for {@code BlockDynamicLiquid.getPossibleFlowDirections}.
 * Uses a reusable per-thread stamp grid and pooled mutable positions, preserving exact vanilla
 * tie semantics while eliminating duplicate DFS visits and temporary {@link BlockPos} allocations.
 */
public final class FastLiquidFlow {
    // Matches EnumFacing.Plane.HORIZONTAL order (NORTH, EAST, SOUTH, WEST)
    private static final int[] DX = {0, 1, 0, -1};
    private static final int[] DZ = {-1, 0, 1, 0};
    private static final EnumFacing[] HORIZONTAL = {
        EnumFacing.NORTH, EnumFacing.EAST, EnumFacing.SOUTH, EnumFacing.WEST
    };

    private static final int GRID_RADIUS = 5;
    private static final int GRID_WIDTH = GRID_RADIUS * 2 + 1;
    private static final int GRID_SIZE = GRID_WIDTH * GRID_WIDTH;
    private static final int CENTER_IDX = GRID_RADIUS * GRID_WIDTH + GRID_RADIUS;

    @SuppressWarnings("unchecked")
    private static final Set<EnumFacing>[] DIRECTION_SETS = new Set[16];

    static {
        for (int mask = 0; mask < 16; mask++) {
            EnumSet<EnumFacing> set = EnumSet.noneOf(EnumFacing.class);
            for (int d = 0; d < 4; d++) {
                if ((mask & (1 << d)) != 0) {
                    set.add(HORIZONTAL[d]);
                }
            }
            DIRECTION_SETS[mask] = Collections.unmodifiableSet(set);
        }
    }

    private static final ThreadLocal<SearchState> LOCAL = new ThreadLocal<SearchState>() {
        @Override
        protected SearchState initialValue() {
            return new SearchState();
        }
    };

    /**
     * Pure-Java grid probe interface matching vanilla dynamic liquid neighbor rules.
     */
    public interface FlowGrid {
        /** Returns true when {@code (dx, dz)} relative to origin is blocked or a same-material source (level 0). */
        boolean isImpassable(int dx, int dz);

        /** Returns true when {@code (dx, -1, dz)} relative to origin is blocked (no drop underneath). */
        boolean isDownBlocked(int dx, int dz);
    }

    private FastLiquidFlow() {
    }

    /**
     * Returns a 4-bit mask over {@code {NORTH, EAST, SOUTH, WEST}} matching vanilla
     * {@code getPossibleFlowDirections} exactly, pruning any search beyond {@code bestDist}.
     */
    public static int findFlowMask(FlowGrid grid, int maxSlopeDist) {
        return LOCAL.get().computeMask(grid, maxSlopeDist);
    }

    public static Set<EnumFacing> getPossibleFlowDirections(World world, BlockPos pos, Material liquidMaterial) {
        int maxSlopeDist = (liquidMaterial == Material.LAVA && !world.provider.doesWaterVaporize()) ? 2 : 4;
        final int originX = pos.getX();
        final int originY = pos.getY();
        final int originZ = pos.getZ();
        BlockPos.PooledMutableBlockPos scratch = BlockPos.PooledMutableBlockPos.retain();
        SearchState state = LOCAL.get();
        int mask;
        try {
            mask = state.computeMaskWorld(world, originX, originY, originZ, liquidMaterial, maxSlopeDist, scratch);
        } finally {
            scratch.release();
        }
        return DIRECTION_SETS[mask];
    }

    private static boolean isBlocked(World world, BlockPos.PooledMutableBlockPos pos, IBlockState state) {
        Block block = state.getBlock();
        if (block instanceof BlockDoor
                || block == Blocks.STANDING_SIGN
                || block == Blocks.LADDER
                || block == Blocks.REEDS) {
            return true;
        }
        Material mat = block.getDefaultState().getMaterial();
        return mat == Material.PORTAL || mat == Material.STRUCTURE_VOID || mat.blocksMovement();
    }

    private static boolean isImpassableWorld(
            World world,
            int x,
            int y,
            int z,
            Material liquidMaterial,
            BlockPos.PooledMutableBlockPos scratch) {
        scratch.setPos(x, y, z);
        IBlockState state = world.getBlockState(scratch);
        if (isBlocked(world, scratch, state)) {
            return true;
        }
        return state.getMaterial() == liquidMaterial && state.getValue(BlockLiquid.LEVEL).intValue() <= 0;
    }

    private static boolean isDownBlockedWorld(
            World world,
            int x,
            int y,
            int z,
            BlockPos.PooledMutableBlockPos scratch) {
        scratch.setPos(x, y - 1, z);
        IBlockState state = world.getBlockState(scratch);
        return isBlocked(world, scratch, state);
    }

    private static final class SearchState {
        private final int[] seenStamp = new int[GRID_SIZE];
        private final int[] queueX = new int[GRID_SIZE];
        private final int[] queueZ = new int[GRID_SIZE];
        private final int[] queueDist = new int[GRID_SIZE];
        private int stamp;

        int computeMask(FlowGrid grid, int maxSlopeDist) {
            int bestDist = 1000;
            int bestMask = 0;

            for (int d = 0; d < 4; d++) {
                int nx = DX[d];
                int nz = DZ[d];
                if (grid.isImpassable(nx, nz)) {
                    continue;
                }
                int dist;
                if (!grid.isDownBlocked(nx, nz)) {
                    dist = 0;
                } else if (bestDist == 0) {
                    continue;
                } else {
                    int limit = maxSlopeDist < bestDist ? maxSlopeDist : bestDist;
                    dist = bfsSlopeDistance(grid, nx, nz, limit);
                }
                if (dist < bestDist) {
                    bestDist = dist;
                    bestMask = 1 << d;
                } else if (dist == bestDist) {
                    bestMask |= 1 << d;
                }
            }
            return bestMask;
        }

        private int bfsSlopeDistance(FlowGrid grid, int startX, int startZ, int limit) {
            if (limit <= 0) {
                return 1000;
            }
            int s = ++this.stamp;
            if (s == 0) {
                java.util.Arrays.fill(this.seenStamp, 0);
                s = ++this.stamp;
            }
            this.seenStamp[CENTER_IDX] = s;
            int startIdx = (startZ + GRID_RADIUS) * GRID_WIDTH + (startX + GRID_RADIUS);
            this.seenStamp[startIdx] = s;

            int head = 0;
            int tail = 0;
            this.queueX[tail] = startX;
            this.queueZ[tail] = startZ;
            this.queueDist[tail] = 1;
            tail++;

            while (head < tail) {
                int x = this.queueX[head];
                int z = this.queueZ[head];
                int dist = this.queueDist[head];
                head++;

                for (int d = 0; d < 4; d++) {
                    int nx = x + DX[d];
                    int nz = z + DZ[d];
                    if (nx < -GRID_RADIUS || nx > GRID_RADIUS || nz < -GRID_RADIUS || nz > GRID_RADIUS) {
                        continue;
                    }
                    int idx = (nz + GRID_RADIUS) * GRID_WIDTH + (nx + GRID_RADIUS);
                    if (this.seenStamp[idx] == s) {
                        continue;
                    }
                    this.seenStamp[idx] = s;
                    if (grid.isImpassable(nx, nz)) {
                        continue;
                    }
                    if (!grid.isDownBlocked(nx, nz)) {
                        return dist;
                    }
                    if (dist < limit) {
                        this.queueX[tail] = nx;
                        this.queueZ[tail] = nz;
                        this.queueDist[tail] = dist + 1;
                        tail++;
                    }
                }
            }
            return 1000;
        }

        int computeMaskWorld(
                World world,
                int originX,
                int originY,
                int originZ,
                Material liquidMaterial,
                int maxSlopeDist,
                BlockPos.PooledMutableBlockPos scratch) {
            int bestDist = 1000;
            int bestMask = 0;

            for (int d = 0; d < 4; d++) {
                int nx = DX[d];
                int nz = DZ[d];
                if (isImpassableWorld(world, originX + nx, originY, originZ + nz, liquidMaterial, scratch)) {
                    continue;
                }
                int dist;
                if (!isDownBlockedWorld(world, originX + nx, originY, originZ + nz, scratch)) {
                    dist = 0;
                } else if (bestDist == 0) {
                    continue;
                } else {
                    int limit = maxSlopeDist < bestDist ? maxSlopeDist : bestDist;
                    dist = bfsSlopeDistanceWorld(world, originX, originY, originZ, liquidMaterial, nx, nz, limit, scratch);
                }
                if (dist < bestDist) {
                    bestDist = dist;
                    bestMask = 1 << d;
                } else if (dist == bestDist) {
                    bestMask |= 1 << d;
                }
            }
            return bestMask;
        }

        private int bfsSlopeDistanceWorld(
                World world,
                int originX,
                int originY,
                int originZ,
                Material liquidMaterial,
                int startX,
                int startZ,
                int limit,
                BlockPos.PooledMutableBlockPos scratch) {
            if (limit <= 0) {
                return 1000;
            }
            int s = ++this.stamp;
            if (s == 0) {
                java.util.Arrays.fill(this.seenStamp, 0);
                s = ++this.stamp;
            }
            this.seenStamp[CENTER_IDX] = s;
            int startIdx = (startZ + GRID_RADIUS) * GRID_WIDTH + (startX + GRID_RADIUS);
            this.seenStamp[startIdx] = s;

            int head = 0;
            int tail = 0;
            this.queueX[tail] = startX;
            this.queueZ[tail] = startZ;
            this.queueDist[tail] = 1;
            tail++;

            while (head < tail) {
                int x = this.queueX[head];
                int z = this.queueZ[head];
                int dist = this.queueDist[head];
                head++;

                for (int d = 0; d < 4; d++) {
                    int nx = x + DX[d];
                    int nz = z + DZ[d];
                    if (nx < -GRID_RADIUS || nx > GRID_RADIUS || nz < -GRID_RADIUS || nz > GRID_RADIUS) {
                        continue;
                    }
                    int idx = (nz + GRID_RADIUS) * GRID_WIDTH + (nx + GRID_RADIUS);
                    if (this.seenStamp[idx] == s) {
                        continue;
                    }
                    this.seenStamp[idx] = s;
                    if (isImpassableWorld(world, originX + nx, originY, originZ + nz, liquidMaterial, scratch)) {
                        continue;
                    }
                    if (!isDownBlockedWorld(world, originX + nx, originY, originZ + nz, scratch)) {
                        return dist;
                    }
                    if (dist < limit) {
                        this.queueX[tail] = nx;
                        this.queueZ[tail] = nz;
                        this.queueDist[tail] = dist + 1;
                        tail++;
                    }
                }
            }
            return 1000;
        }
    }
}
