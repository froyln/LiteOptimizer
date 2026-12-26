package dev.froyln.liteoptimizer.render.occlusion;

import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Thread-safe bitset cache of opaque full-cube blocks per 16x16x16 chunk section.
 * Sections are populated exclusively on the client main thread and read concurrently by the
 * low-priority occlusion ray-cast worker thread. Missing entries always return {@code false}.
 */
public final class SectionOpacityCache implements VoxelRayTracer.OpacityLookup {
    private static final long[] EMPTY_SECTION = new long[0];
    private static final long[] FULL_SECTION = new long[] { -1L };

    private final ConcurrentHashMap<Long, long[]> sections = new ConcurrentHashMap<Long, long[]>(256);

    public static long packSectionKey(int sx, int sy, int sz) {
        return (((long) (sx & 0x3FFFFFF)) << 38) | (((long) (sz & 0x3FFFFFF)) << 12) | (sy & 0xFFFL);
    }

    public boolean ensureSection(WorldClient world, int sx, int sy, int sz) {
        if (world == null || sy < 0 || sy >= 16) {
            return false;
        }
        Long key = Long.valueOf(packSectionKey(sx, sy, sz));
        if (this.sections.containsKey(key)) {
            return false;
        }
        Chunk chunk = world.getChunkProvider().getLoadedChunk(sx, sz);
        if (chunk == null) {
            return false;
        }
        ExtendedBlockStorage[] arr = chunk.getBlockStorageArray();
        ExtendedBlockStorage ebs = arr != null && sy < arr.length ? arr[sy] : null;
        if (ebs == null || ebs.isEmpty()) {
            this.sections.put(key, EMPTY_SECTION);
            return true;
        }
        long[] bits = new long[64];
        int opaqueCount = 0;
        for (int y = 0; y < 16; y++) {
            int yOff = y << 8;
            for (int z = 0; z < 16; z++) {
                int yzOff = yOff | (z << 4);
                for (int x = 0; x < 16; x++) {
                    IBlockState state = ebs.get(x, y, z);
                    if (state.isOpaqueCube() && state.isFullCube()) {
                        int idx = yzOff | x;
                        bits[idx >>> 6] |= (1L << (idx & 63));
                        opaqueCount++;
                    }
                }
            }
        }
        if (opaqueCount == 0) {
            this.sections.put(key, EMPTY_SECTION);
        } else if (opaqueCount == 4096) {
            this.sections.put(key, FULL_SECTION);
        } else {
            this.sections.put(key, bits);
        }
        return true;
    }

    public void invalidateBlockRange(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int sMinX = minX >> 4;
        int sMaxX = maxX >> 4;
        int sMinY = Math.max(0, minY >> 4);
        int sMaxY = Math.min(15, maxY >> 4);
        int sMinZ = minZ >> 4;
        int sMaxZ = maxZ >> 4;
        for (int sx = sMinX; sx <= sMaxX; sx++) {
            for (int sz = sMinZ; sz <= sMaxZ; sz++) {
                for (int sy = sMinY; sy <= sMaxY; sy++) {
                    this.sections.remove(Long.valueOf(packSectionKey(sx, sy, sz)));
                }
            }
        }
    }

    public void putRawForTest(int sx, int sy, int sz, long[] bits) {
        this.sections.put(Long.valueOf(packSectionKey(sx, sy, sz)), bits);
    }

    public int size() {
        return this.sections.size();
    }

    public void clear() {
        this.sections.clear();
    }

    @Override
    public boolean isOpaque(int x, int y, int z) {
        if (y < 0 || y > 255) {
            return false;
        }
        long[] bits = this.sections.get(Long.valueOf(packSectionKey(x >> 4, y >> 4, z >> 4)));
        if (bits == null || bits.length == 0) {
            return false;
        }
        if (bits.length == 1) {
            return true;
        }
        int idx = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15);
        return (bits[idx >>> 6] & (1L << (idx & 63))) != 0L;
    }
}
