package dev.froyln.liteoptimizer.world.portals;

import it.unimi.dsi.fastutil.ints.IntIterator;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Lazily indexes {@link Blocks#PORTAL} block positions per chunk in packed 16-bit local ints so
 * {@code Teleporter.placeInExistingPortal} skips scanning 257x256x257 blocks on portal cache misses.
 */
public final class PortalBlockIndex {
    private PortalBlockIndex() {
    }

    public static int packLocal(int lx, int y, int lz) {
        return (y << 8) | (lz << 4) | lx;
    }

    public static int unpackX(int packed) {
        return packed & 15;
    }

    public static int unpackZ(int packed) {
        return (packed >>> 4) & 15;
    }

    public static int unpackY(int packed) {
        return packed >>> 8;
    }

    /**
     * Tie-breaking order matching vanilla {@code Teleporter.placeInExistingPortal}:
     * smaller distanceSq wins; ties break by smaller world X, smaller world Z, then larger Y.
     */
    public static boolean isBetterCandidate(
            double distSq, int wx, int y, int wz,
            double bestDistSq, int bestX, int bestY, int bestZ) {
        if (bestDistSq < 0.0D || distSq < bestDistSq) {
            return true;
        }
        if (distSq > bestDistSq) {
            return false;
        }
        if (wx != bestX) {
            return wx < bestX;
        }
        if (wz != bestZ) {
            return wz < bestZ;
        }
        return y > bestY;
    }

    public static void onBlockChanged(Chunk chunk, int lx, int y, int lz, IBlockState oldState, IBlockState newState) {
        if (!(chunk instanceof IPortalIndexedChunk)) {
            return;
        }
        IPortalIndexedChunk indexed = (IPortalIndexedChunk) chunk;
        if (!indexed.liteoptimizer$isPortalIndexed()) {
            return;
        }
        boolean wasPortal = oldState.getBlock() == Blocks.PORTAL;
        boolean isPortal = newState.getBlock() == Blocks.PORTAL;
        if (wasPortal == isPortal) {
            return;
        }
        int key = packLocal(lx, y, lz);
        IntOpenHashSet set = indexed.liteoptimizer$getPortalBlocks();
        if (isPortal) {
            if (set == null) {
                set = new IntOpenHashSet();
                indexed.liteoptimizer$setPortalBlocks(set);
            }
            set.add(key);
        } else if (set != null) {
            set.remove(key);
            if (set.isEmpty()) {
                indexed.liteoptimizer$setPortalBlocks(null);
            }
        }
    }

    private static IntOpenHashSet getOrBuildIndex(Chunk chunk) {
        IPortalIndexedChunk indexed = (IPortalIndexedChunk) chunk;
        if (indexed.liteoptimizer$isPortalIndexed()) {
            return indexed.liteoptimizer$getPortalBlocks();
        }
        IntOpenHashSet set = null;
        ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
        for (int sy = 0; sy < storages.length; sy++) {
            ExtendedBlockStorage storage = storages[sy];
            if (storage == Chunk.NULL_BLOCK_STORAGE || storage.isEmpty()) {
                continue;
            }
            if (storage.getClass() == ExtendedBlockStorage.class) {
                BlockStateContainer data = storage.getData();
                if (data instanceof PortalPalette && data.getClass() == BlockStateContainer.class
                        && !((PortalPalette) data).liteoptimizer$mayContainPortal()) continue;
            }
            int yBase = sy << 4;
            for (int ly = 0; ly < 16; ly++) {
                int y = yBase | ly;
                for (int lz = 0; lz < 16; lz++) {
                    for (int lx = 0; lx < 16; lx++) {
                        if (storage.get(lx, ly, lz).getBlock() == Blocks.PORTAL) {
                            if (set == null) {
                                set = new IntOpenHashSet();
                            }
                            set.add(packLocal(lx, y, lz));
                        }
                    }
                }
            }
        }
        indexed.liteoptimizer$setPortalBlocks(set);
        indexed.liteoptimizer$setPortalIndexed(true);
        return set;
    }

    public static BlockPos findNearestPortal(WorldServer world, int ex, int ey, int ez, int radius) {
        int minX = ex - radius;
        int maxX = ex + radius;
        int minZ = ez - radius;
        int maxZ = ez + radius;
        int maxY = world.getActualHeight() - 1;
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;

        double bestDistSq = -1.0D;
        int bestX = 0;
        int bestY = 0;
        int bestZ = 0;

        for (int cx = minCx; cx <= maxCx; cx++) {
            int baseX = cx << 4;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int baseZ = cz << 4;
                Chunk chunk = world.getChunk(cx, cz);
                IntOpenHashSet set = getOrBuildIndex(chunk);
                if (set == null || set.isEmpty()) {
                    continue;
                }
                IntIterator it = set.iterator();
                while (it.hasNext()) {
                    int packed = it.nextInt();
                    int lx = unpackX(packed);
                    int lz = unpackZ(packed);
                    int y = unpackY(packed);
                    int wx = baseX | lx;
                    int wz = baseZ | lz;
                    if (wx < minX || wx > maxX || wz < minZ || wz > maxZ || y < 0 || y > maxY) {
                        continue;
                    }
                    // Step down to the lowest contiguous portal block in this column (vanilla rule).
                    while (y > 0 && set.contains(packLocal(lx, y - 1, lz))) {
                        y--;
                    }
                    double dx = (double) (wx - ex);
                    double dy = (double) (y - ey);
                    double dz = (double) (wz - ez);
                    double distSq = dx * dx + dy * dy + dz * dz;
                    if (isBetterCandidate(distSq, wx, y, wz, bestDistSq, bestX, bestY, bestZ)) {
                        bestDistSq = distSq;
                        bestX = wx;
                        bestY = y;
                        bestZ = wz;
                    }
                }
            }
        }
        return bestDistSq >= 0.0D ? new BlockPos(bestX, bestY, bestZ) : null;
    }
}
