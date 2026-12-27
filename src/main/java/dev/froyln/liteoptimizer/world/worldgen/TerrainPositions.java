package dev.froyln.liteoptimizer.world.worldgen;

import net.minecraft.util.math.BlockPos;

/** Per-worker coordinates only. Never retain chunks, worlds, RNGs or block states. */
public final class TerrainPositions {
    private static final ThreadLocal<TerrainPositions> LOCAL = ThreadLocal.withInitial(TerrainPositions::new);
    private final BlockPos[] ore = new BlockPos[256];
    private BlockPos.MutableBlockPos ravine;
    private BlockPos.MutableBlockPos terrain;

    private TerrainPositions() {}

    // Consecutive overlapping ore ellipsoids revisit the same coordinates. Both world calls
    // still receive immutable positions, even when a custom predicate generates another vein.
    public static BlockPos ore(int x, int y, int z) {
        BlockPos[] cache = LOCAL.get().ore;
        int index = (x * 73 + y * 19 + z) & 255;
        BlockPos pos = cache[index];
        if (pos == null || pos.getX() != x || pos.getY() != y || pos.getZ() != z) {
            cache[index] = pos = new BlockPos(x, y, z);
        }
        return pos;
    }

    public static BlockPos.MutableBlockPos scratch(boolean carving) {
        TerrainPositions pool = LOCAL.get();
        BlockPos.MutableBlockPos pos = carving ? pool.ravine : pool.terrain;
        if (pos == null) {
            pos = new BlockPos.MutableBlockPos();
            if (carving) pool.ravine = pos;
            else pool.terrain = pos;
        }
        return pos;
    }

    // Only unused scratch positions may be reused. Detach before any world or temperature
    // callback can observe the position, including callbacks that re-enter generation.
    public static BlockPos.MutableBlockPos use(BlockPos.MutableBlockPos pos, int x, int y, int z) {
        TerrainPositions pool = LOCAL.get();
        if (pool.ravine == pos) pool.ravine = null;
        if (pool.terrain == pos) pool.terrain = null;
        return pos.setPos(x, y, z);
    }
}
