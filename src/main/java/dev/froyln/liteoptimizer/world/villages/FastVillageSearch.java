package dev.froyln.liteoptimizer.world.villages;

import java.util.List;

import net.minecraft.util.math.BlockPos;
import net.minecraft.village.Village;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Allocation-free helpers for {@code VillageCollection} door scans and nearest-village queries.
 */
public final class FastVillageSearch {
    public static final int MAX_SECTIONS = 18;

    private FastVillageSearch() {
    }

    /**
     * Collects the at-most 3x3x2 {@link ExtendedBlockStorage} sections overlapping
     * {@code [minX..maxX] x [minY..maxY] x [minZ..maxZ]}. Returns {@code true} if at least one
     * non-empty section exists in the box.
     */
    public static boolean collectSections(
        World world,
        int minX,
        int minY,
        int minZ,
        int maxX,
        int maxY,
        int maxZ,
        ExtendedBlockStorage[] outSections
    ) {
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        int minSy = minY >> 4;
        int maxSy = maxY >> 4;
        boolean anyNonEmpty = false;
        for (int cx = minCx; cx <= maxCx; cx++) {
            int cxBase = (cx - minCx) * 6;
            for (int cz = minCz; cz <= maxCz; cz++) {
                int czBase = cxBase + (cz - minCz) * 2;
                Chunk chunk = world.getChunk(cx, cz);
                ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
                for (int sy = minSy; sy <= maxSy; sy++) {
                    int idx = czBase + (sy - minSy);
                    ExtendedBlockStorage storage = null;
                    if (sy >= 0 && sy < storages.length) {
                        ExtendedBlockStorage candidate = storages[sy];
                        if (candidate != Chunk.NULL_BLOCK_STORAGE && !candidate.isEmpty()) {
                            storage = candidate;
                            anyNonEmpty = true;
                        }
                    }
                    outSections[idx] = storage;
                }
            }
        }
        return anyNonEmpty;
    }

    /**
     * Exact vanilla {@code VillageCollection.getNearestVillage} semantics with indexed iteration
     * and integer bounding-box rejection before floating-point {@code distanceSq}.
     */
    public static Village findNearestVillage(List<Village> villages, BlockPos target, int radius) {
        Village best = null;
        double bestDistSq = Float.MAX_VALUE;
        int tx = target.getX();
        int ty = target.getY();
        int tz = target.getZ();
        for (int i = 0, n = villages.size(); i < n; i++) {
            Village village = villages.get(i);
            BlockPos center = village.getCenter();
            long dx = (long) center.getX() - tx;
            long dy = (long) center.getY() - ty;
            long dz = (long) center.getZ() - tz;
            long maxR = (long) radius + village.getVillageRadius();
            if (dx > maxR || dx < -maxR || dy > maxR || dy < -maxR || dz > maxR || dz < -maxR) {
                continue;
            }
            double distSq = (double) (dx * dx + dy * dy + dz * dz);
            if (distSq >= bestDistSq) {
                continue;
            }
            float maxDist = (float) (radius + village.getVillageRadius());
            if (distSq > (double) (maxDist * maxDist)) {
                continue;
            }
            best = village;
            bestDistSq = distSq;
        }
        return best;
    }
}
