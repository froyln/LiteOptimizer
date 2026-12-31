package dev.froyln.liteoptimizer.world.starlight;

import java.util.Arrays;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Thread-local Minecraft 1.12.2 adapter for {@link StarlightCore}.
 * Operates directly on cached 5x5 chunk {@link ExtendedBlockStorage} nibble arrays while keeping
 * {@link ExtendedBlockStorage#isEmpty()} honest for all downstream optimizations.
 */
public final class StarlightEngine implements StarlightCore.LightGrid {
    private static final int GRID_CHUNKS = 5;
    private static final int GRID_CHUNK_COUNT = GRID_CHUNKS * GRID_CHUNKS;
    private static final int SECTIONS_PER_CHUNK = 16;
    private static final int CENTER_OFFSET = 2;
    private static final IBlockState AIR = Blocks.AIR.getDefaultState();

    private static final ThreadLocal<StarlightEngine> LOCAL = new ThreadLocal<StarlightEngine>() {
        @Override
        protected StarlightEngine initialValue() {
            return new StarlightEngine();
        }
    };

    private final StarlightCore core = new StarlightCore();
    private final Chunk[] chunks = new Chunk[GRID_CHUNK_COUNT];
    private final ExtendedBlockStorage[] storages = new ExtendedBlockStorage[GRID_CHUNK_COUNT * SECTIONS_PER_CHUNK];
    private final byte[][] lightData = new byte[GRID_CHUNK_COUNT * SECTIONS_PER_CHUNK][];
    private final long[] dirtyBlocks = new long[GRID_CHUNK_COUNT * SECTIONS_PER_CHUNK];
    private final boolean[] chunkDirty = new boolean[GRID_CHUNK_COUNT];

    private World world;
    private boolean hasSkyLight;
    private boolean skyMode;
    private int originChunkX;
    private int originChunkZ;

    private StarlightEngine() {
    }

    public static boolean checkLightFor(World world, EnumSkyBlock type, BlockPos pos) {
        if (type == EnumSkyBlock.SKY && !world.provider.hasSkyLight()) {
            return false;
        }
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        if (y < 0 || y >= StarlightCore.GRID_SIZE_Y) {
            return false;
        }
        if (!world.isAreaLoaded(pos, 17, false)) {
            return false;
        }
        boolean sky = type == EnumSkyBlock.SKY;
        if (world instanceof IStarlightWorld) {
            StarlightBatchQueue queue = ((IStarlightWorld) world).liteoptimizer$getStarlightQueue();
            if (queue != null && !queue.isFlushing()) {
                queue.enqueue(sky, x, y, z);
                if (queue.totalSize() >= StarlightBatchQueue.AUTO_FLUSH_THRESHOLD) {
                    flushWorld(world);
                }
                return true;
            }
        }
        StarlightEngine engine = LOCAL.get();
        engine.begin(world, x >> 4, z >> 4, sky);
        try {
            int gx = x - (engine.originChunkX << 4);
            int gz = z - (engine.originChunkZ << 4);
            engine.core.queueSeed(gx, y, gz);
            engine.core.propagate(engine, sky);
            engine.flushDirty();
        } finally {
            engine.end();
        }
        return true;
    }

    public static void flushWorld(final World world) {
        if (!(world instanceof IStarlightWorld)) {
            return;
        }
        StarlightBatchQueue queue = ((IStarlightWorld) world).liteoptimizer$getStarlightQueue();
        if (queue == null || !queue.hasPending() || queue.isFlushing()) {
            return;
        }
        queue.drain(new StarlightBatchQueue.ClusterConsumer() {
            @Override
            public void accept(boolean sky, int centerChunkX, int centerChunkZ, int[] xs, int[] ys, int[] zs, int count) {
                propagateBatch(world, sky, centerChunkX, centerChunkZ, xs, ys, zs, count);
            }
        });
    }

    public static void propagateBatch(
            World world,
            boolean sky,
            int centerChunkX,
            int centerChunkZ,
            int[] xs,
            int[] ys,
            int[] zs,
            int count) {
        if (count <= 0) {
            return;
        }
        if (sky && !world.provider.hasSkyLight()) {
            return;
        }
        StarlightEngine engine = LOCAL.get();
        engine.begin(world, centerChunkX, centerChunkZ, sky);
        try {
            int originX = engine.originChunkX << 4;
            int originZ = engine.originChunkZ << 4;
            for (int i = 0; i < count; i++) {
                engine.core.queueSeed(xs[i] - originX, ys[i], zs[i] - originZ);
            }
            engine.core.propagate(engine, sky);
            engine.flushDirty();
        } finally {
            engine.end();
        }
    }

    public static void checkLightColumn(World world, EnumSkyBlock type, int x, int z, int minY, int maxY) {
        flushWorld(world);
        if (type == EnumSkyBlock.SKY && !world.provider.hasSkyLight()) {
            return;
        }
        if (minY > maxY) {
            int tmp = minY;
            minY = maxY;
            maxY = tmp;
        }
        if (minY < 0) {
            minY = 0;
        }
        if (maxY >= StarlightCore.GRID_SIZE_Y) {
            maxY = StarlightCore.GRID_SIZE_Y - 1;
        }
        if (minY > maxY) {
            return;
        }
        IChunkProvider provider = world.getChunkProvider();
        int cx = x >> 4;
        int cz = z >> 4;
        if (provider.getLoadedChunk(cx, cz) == null) {
            return;
        }
        boolean sky = type == EnumSkyBlock.SKY;
        StarlightEngine engine = LOCAL.get();
        engine.begin(world, cx, cz, sky);
        try {
            int gx = x - (engine.originChunkX << 4);
            int gz = z - (engine.originChunkZ << 4);
            for (int y = minY; y <= maxY; y++) {
                engine.core.queueSeed(gx, y, gz);
            }
            engine.core.propagate(engine, sky);
            engine.flushDirty();
        } finally {
            engine.end();
        }
    }

    public static void generateSkylightMap(Chunk chunk, int[] heightMap, int[] precipitationHeightMap, int topSegment) {
        World world = chunk.getWorld();
        ExtendedBlockStorage[] storageArray = chunk.getBlockStorageArray();
        boolean hasSky = world.provider.hasSkyLight();
        int minHeight = Integer.MAX_VALUE;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int colIdx = (lz << 4) | lx;
                precipitationHeightMap[colIdx] = -999;
                int y = topSegment + 16;
                while (y > 0) {
                    int opacity = getOpacityFromArray(storageArray, lx, y - 1, lz);
                    if (opacity != 0) {
                        heightMap[colIdx] = y;
                        if (y < minHeight) {
                            minHeight = y;
                        }
                        break;
                    }
                    y--;
                }
                if (y == 0) {
                    heightMap[colIdx] = 0;
                    minHeight = 0;
                }
                if (hasSky && topSegment >= 0) {
                    int light = 15;
                    int sy = Math.min(255, topSegment + 15);
                    do {
                        int opacity = getOpacityFromArray(storageArray, lx, sy, lz);
                        if (opacity == 0 && light != 15) {
                            opacity = 1;
                        }
                        light -= opacity;
                        if (light > 0) {
                            ExtendedBlockStorage storage = storageArray[sy >> 4];
                            if (storage != Chunk.NULL_BLOCK_STORAGE) {
                                NibbleArray skyArr = storage.getSkyLight();
                                if (skyArr != null) {
                                    StarlightCore.setNibble(skyArr.getData(), lx, sy & 15, lz, light);
                                }
                            }
                        }
                        sy--;
                    } while (sy > 0 && light > 0);
                }
            }
        }
        chunk.setModified(true);
                    if (world.isRemote && topSegment >= 0) {
            int baseX = chunk.x << 4;
            int baseZ = chunk.z << 4;
            world.markBlockRangeForRenderUpdate(baseX, Math.max(0, minHeight), baseZ, baseX + 15, Math.min(255, topSegment + 15), baseZ + 15);
        }
    }

    public static int computeHeightMapMinimum(int[] heightMap) {
        int min = Integer.MAX_VALUE;
        for (int i = 0; i < 256; i++) {
            int h = heightMap[i];
            if (h < min) {
                min = h;
            }
        }
        return min;
    }

    /**
     * Replaces vanilla {@code Chunk.relightBlock}: updates heightMap and runs a single batched
     * Starlight column propagation instead of per-Y {@code World.checkLightFor} calls.
     */
    public static int relightBlock(Chunk chunk, int lx, int y, int lz, int[] heightMap, int heightMapMinimum) {
        int colIdx = (lz << 4) | lx;
        // A block at y 255 makes this 256. Vanilla masks it to 0, which lights the whole column.
        int oldHeight = heightMap[colIdx];
        int newHeight = y > oldHeight ? y : oldHeight;
        ExtendedBlockStorage[] storageArray = chunk.getBlockStorageArray();
        while (newHeight > 0 && getOpacityFromArray(storageArray, lx, newHeight - 1, lz) == 0) {
            newHeight--;
        }
        if (newHeight == oldHeight) {
            return heightMapMinimum;
        }
        World world = chunk.getWorld();
        flushWorld(world);
        heightMap[colIdx] = newHeight;
        if (newHeight < heightMapMinimum) {
            heightMapMinimum = newHeight;
        }
        int wx = (chunk.x << 4) + lx;
        int wz = (chunk.z << 4) + lz;
        if (world.provider.hasSkyLight()) {
            int minY = newHeight < oldHeight ? newHeight : oldHeight;
            int maxY = newHeight < oldHeight ? oldHeight : newHeight;
            StarlightEngine engine = LOCAL.get();
            engine.begin(world, chunk.x, chunk.z, true);
            try {
                int gx = (CENTER_OFFSET << 4) + lx;
                int gz = (CENTER_OFFSET << 4) + lz;
                if (newHeight < oldHeight) {
                    for (int cy = newHeight; cy < oldHeight; cy++) {
                        engine.setLight(gx, cy, gz, 15);
                        engine.core.queueIncrease(gx, cy, gz, 15);
                    }
                    // Update column translucents below newHeight down to zero.
                    int light = 15;
                    for (int cy = newHeight - 1; cy >= 0 && light > 0; cy--) {
                        int opacity = getOpacityFromArray(storageArray, lx, cy, lz);
                        if (opacity == 0 && light != 15) {
                            opacity = 1;
                        }
                        if (opacity >= 15 && getEmissionFromArray(storageArray, lx, cy, lz) > 0) {
                            opacity = 1;
                        }
                        light -= opacity;
                        if (light < 0) {
                            light = 0;
                        }
                        int oldSky = engine.getLight(gx, cy, gz);
                        if (light > oldSky) {
                            engine.setLight(gx, cy, gz, light);
                            engine.core.queueIncrease(gx, cy, gz, light);
                        } else if (light < oldSky) {
                            engine.core.queueSeed(gx, cy, gz);
                        }
                        if (cy < minY) {
                            minY = cy;
                        }
                    }
                } else {
                    for (int cy = oldHeight; cy < newHeight; cy++) {
                        int oldSky = engine.hasLightData(gx, cy, gz) ? engine.getLight(gx, cy, gz) : 15;
                        if (oldSky != 0) {
                            engine.setLight(gx, cy, gz, 0);
                            engine.core.queueDecrease(gx, cy, gz, oldSky);
                        }
                    }
                    for (int cy = oldHeight - 1; cy >= 0; cy--) {
                        int oldSky = engine.getLight(gx, cy, gz);
                        if (oldSky == 0) {
                            break;
                        }
                        engine.core.queueSeed(gx, cy, gz);
                        if (cy < minY) {
                            minY = cy;
                        }
                    }
                }
                engine.core.propagate(engine, true);
                engine.flushDirty();
            } finally {
                engine.end();
            }
            if (world.isRemote) {
                world.markBlockRangeForRenderUpdate(wx, Math.max(0, minY), wz, wx, Math.min(255, maxY), wz);
            }
        } else if (world.isRemote) {
            int minY = newHeight < oldHeight ? newHeight : oldHeight;
            int maxY = newHeight < oldHeight ? oldHeight : newHeight;
            world.markBlockRangeForRenderUpdate(wx, Math.max(0, minY), wz, wx, Math.min(255, maxY), wz);
        }
        chunk.setModified(true);
        return heightMapMinimum;
    }

    /**
     * Replaces vanilla {@code Chunk.checkLight()} with batched SKY and BLOCK passes over this chunk.
     */
    public static void populateChunkLight(Chunk chunk) {
        World world = chunk.getWorld();
        flushWorld(world);
        if (!world.provider.hasSkyLight()) {
            return;
        }
        int baseX = chunk.x << 4;
        int baseZ = chunk.z << 4;
        BlockPos minPos = new BlockPos(baseX - 1, 0, baseZ - 1);
        BlockPos maxPos = new BlockPos(baseX + 16, world.getSeaLevel(), baseZ + 16);
        if (!world.isAreaLoaded(minPos, maxPos)) {
            chunk.setLightPopulated(false);
            return;
        }
        ExtendedBlockStorage[] storageArray = chunk.getBlockStorageArray();
        int topSegment = chunk.getTopFilledSegment();
        if (topSegment < 0) {
            chunk.setLightPopulated(true);
            return;
        }
        int seaLevel = world.getSeaLevel();
        StarlightEngine engine = LOCAL.get();
        engine.begin(world, chunk.x, chunk.z, true);
        try {
            boolean anySeed = false;
            int[] heightMap = chunk.getHeightMap();
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    int gx = (CENTER_OFFSET << 4) + lx;
                    int gz = (CENTER_OFFSET << 4) + lz;
                    int h = heightMap[(lz << 4) | lx];
                    int minNeighborH = Math.min(
                            Math.min(engine.getHeightAt(gx - 1, gz), engine.getHeightAt(gx + 1, gz)),
                            Math.min(engine.getHeightAt(gx, gz - 1), engine.getHeightAt(gx, gz + 1)));
                    if (minNeighborH < h) {
                        for (int y = h - 1; y >= minNeighborH; y--) {
                            if (getOpacityFromArray(storageArray, lx, y, lz) < 15) {
                                engine.core.queueSeed(gx, y, gz);
                                anySeed = true;
                            }
                        }
                    }
                    // Also seed any translucent/air transition under overhangs above sea level or facing neighbors.
                    boolean hitSolid = false;
                    int topY = Math.min(255, topSegment + 15);
                    for (int y = topY; y >= 0; y--) {
                        int op = getOpacityFromArray(storageArray, lx, y, lz);
                        if (!hitSolid && op > 0) {
                            hitSolid = true;
                        } else if (hitSolid && op < 15) {
                            if (y >= seaLevel || y < h) {
                                if (op == 0 && (engine.getHeightAt(gx - 1, gz) <= y
                                        || engine.getHeightAt(gx + 1, gz) <= y
                                        || engine.getHeightAt(gx, gz - 1) <= y
                                        || engine.getHeightAt(gx, gz + 1) <= y)) {
                                    engine.core.queueSeed(gx, y, gz);
                                    anySeed = true;
                                }
                            }
                            if (op == 0 && y < seaLevel) {
                                break;
                            }
                        }
                    }
                }
            }
            if (anySeed) {
                engine.core.propagate(engine, true);
                engine.flushDirty();
            }
        } finally {
            engine.end();
        }
        chunk.setLightPopulated(true);
    }

    /**
     * Replaces vanilla {@code Chunk.recheckGaps} with a single batched Starlight sky pass.
     */
    public static void recheckGaps(Chunk chunk, boolean[] updateSkylightColumns) {
        World world = chunk.getWorld();
        flushWorld(world);
        if (!world.provider.hasSkyLight()) {
            return;
        }
        int baseX = chunk.x << 4;
        int baseZ = chunk.z << 4;
        if (!world.isAreaLoaded(new BlockPos(baseX + 8, 0, baseZ + 8), 16)) {
            return;
        }
        int[] heightMap = chunk.getHeightMap();
        StarlightEngine engine = LOCAL.get();
        engine.begin(world, chunk.x, chunk.z, true);
        try {
            boolean anySeed = false;
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    int idx = lx + (lz << 4);
                    if (!updateSkylightColumns[idx]) {
                        continue;
                    }
                    updateSkylightColumns[idx] = false;
                    int gx = (CENTER_OFFSET << 4) + lx;
                    int gz = (CENTER_OFFSET << 4) + lz;
                    int selfHeight = heightMap[(lz << 4) | lx];
                    int minNeighbor = Integer.MAX_VALUE;
                    int maxNeighbor = 0;
                    int[] ox = {-1, 1, 0, 0};
                    int[] oz = {0, 0, -1, 1};
                    for (int d = 0; d < 4; d++) {
                        int nh = engine.getHeightAt(gx + ox[d], gz + oz[d]);
                        if (nh < minNeighbor) {
                            minNeighbor = nh;
                        }
                        if (nh > maxNeighbor) {
                            maxNeighbor = nh;
                        }
                    }
                    if (minNeighbor < selfHeight) {
                        for (int y = minNeighbor; y < selfHeight; y++) {
                            engine.core.queueSeed(gx, y, gz);
                            anySeed = true;
                        }
                    }
                    if (maxNeighbor > selfHeight) {
                        for (int d = 0; d < 4; d++) {
                            int ngx = gx + ox[d];
                            int ngz = gz + oz[d];
                            int nh = engine.getHeightAt(ngx, ngz);
                            for (int y = selfHeight; y < nh; y++) {
                                engine.core.queueSeed(ngx, y, ngz);
                                anySeed = true;
                            }
                        }
                    }
                }
            }
            if (anySeed) {
                engine.core.propagate(engine, true);
                engine.flushDirty();
            }
        } finally {
            engine.end();
        }
    }

    /**
     * Used by {@code SPacketChunkDataStarlightMixin} so empty sections carrying non-default
     * block or sky light are still sent to clients while {@code ExtendedBlockStorage.isEmpty()}
     * stays honest globally.
     */
    public static boolean isEffectivelyEmptyForPacket(ExtendedBlockStorage storage) {
        if (!storage.isEmpty()) {
            return false;
        }
        NibbleArray blockArr = storage.getBlockLight();
        NibbleArray skyArr = storage.getSkyLight();
        return !StarlightCore.hasNonDefaultLight(
                blockArr != null ? blockArr.getData() : null,
                skyArr != null ? skyArr.getData() : null);
    }

    private static boolean hasHigherOpenNeighbor(Chunk chunk, int lx, int y, int lz, int selfHeight) {
        return lx > 0 && chunk.getHeightValue(lx - 1, lz) <= y
                || lx < 15 && chunk.getHeightValue(lx + 1, lz) <= y
                || lz > 0 && chunk.getHeightValue(lx, lz - 1) <= y
                || lz < 15 && chunk.getHeightValue(lx, lz + 1) <= y
                || selfHeight <= y;
    }

    private void begin(World world, int centerChunkX, int centerChunkZ, boolean sky) {
        this.world = world;
        this.hasSkyLight = world.provider.hasSkyLight();
        this.skyMode = sky;
        this.originChunkX = centerChunkX - CENTER_OFFSET;
        this.originChunkZ = centerChunkZ - CENTER_OFFSET;
        this.core.reset();
        Arrays.fill(this.dirtyBlocks, 0L);
        IChunkProvider provider = world.getChunkProvider();
        for (int cx = 0; cx < GRID_CHUNKS; cx++) {
            for (int cz = 0; cz < GRID_CHUNKS; cz++) {
                int chunkIdx = cx * GRID_CHUNKS + cz;
                Chunk c = provider.getLoadedChunk(this.originChunkX + cx, this.originChunkZ + cz);
                this.chunks[chunkIdx] = c;
                this.chunkDirty[chunkIdx] = false;
                if (c != null) {
                    ExtendedBlockStorage[] arr = c.getBlockStorageArray();
                    int base = chunkIdx << 4;
                    for (int sy = 0; sy < SECTIONS_PER_CHUNK; sy++) {
                        ExtendedBlockStorage s = arr[sy];
                        this.storages[base | sy] = s;
                        if (s != Chunk.NULL_BLOCK_STORAGE) {
                            NibbleArray nib = sky ? s.getSkyLight() : s.getBlockLight();
                            this.lightData[base | sy] = nib != null ? nib.getData() : null;
                        } else {
                            this.lightData[base | sy] = null;
                        }
                    }
                }
            }
        }
    }

    private void end() {
        Arrays.fill(this.chunks, null);
        Arrays.fill(this.storages, null);
        Arrays.fill(this.lightData, null);
        this.world = null;
    }

    private void flushDirty() {
        boolean remote = this.world.isRemote;
        for (int cx = 0; cx < GRID_CHUNKS; cx++) {
            for (int cz = 0; cz < GRID_CHUNKS; cz++) {
                int chunkIdx = cx * GRID_CHUNKS + cz;
                Chunk c = this.chunks[chunkIdx];
                if (c == null || !this.chunkDirty[chunkIdx]) {
                    continue;
                }
                c.setModified(true);
                if (remote) {
                    int bx = c.x << 4;
                    int bz = c.z << 4;
                    for (int sy = 0; sy < SECTIONS_PER_CHUNK; sy++) {
                        long dirty = this.dirtyBlocks[(chunkIdx << 4) | sy];
                        if (dirty != 0L) {
                            int by = sy << 4;
                            // RenderGlobal adds the one-block margin that smooth lighting needs
                            this.world.markBlockRangeForRenderUpdate(
                                    bx + StarlightCore.dirtyMin(dirty, 0), by + StarlightCore.dirtyMin(dirty, 1), bz + StarlightCore.dirtyMin(dirty, 2),
                                    bx + StarlightCore.dirtyMax(dirty, 0), by + StarlightCore.dirtyMax(dirty, 1), bz + StarlightCore.dirtyMax(dirty, 2));
                        }
                    }
                }
            }
        }
    }

    private int getHeightAt(int gx, int gz) {
        if (gx < 0 || gx >= StarlightCore.GRID_SIZE_XZ || gz < 0 || gz >= StarlightCore.GRID_SIZE_XZ) {
            return 255;
        }
        int chunkIdx = (gx >> 4) * GRID_CHUNKS + (gz >> 4);
        Chunk c = this.chunks[chunkIdx];
        if (c == null) {
            return 255;
        }
        return c.getHeightMap()[((gz & 15) << 4) | (gx & 15)];
    }

    @Override
    public boolean isLoaded(int gx, int gz) {
        int chunkIdx = (gx >> 4) * GRID_CHUNKS + (gz >> 4);
        return this.chunks[chunkIdx] != null;
    }

    private boolean hasLightData(int gx, int y, int gz) {
        int chunkIdx = (gx >> 4) * GRID_CHUNKS + (gz >> 4);
        return this.lightData[(chunkIdx << 4) | (y >> 4)] != null;
    }

    @Override
    public int getLight(int gx, int y, int gz) {
        int chunkIdx = (gx >> 4) * GRID_CHUNKS + (gz >> 4);
        int slot = (chunkIdx << 4) | (y >> 4);
        byte[] data = this.lightData[slot];
        if (data != null) {
            return StarlightCore.getNibble(data, gx & 15, y & 15, gz & 15);
        }
        if (this.skyMode && this.hasSkyLight) {
            Chunk c = this.chunks[chunkIdx];
            if (c != null && y >= c.getHeightMap()[((gz & 15) << 4) | (gx & 15)]) {
                return 15;
            }
        }
        return 0;
    }

    @Override
    public void setLight(int gx, int y, int gz, int value) {
        int chunkIdx = (gx >> 4) * GRID_CHUNKS + (gz >> 4);
        Chunk c = this.chunks[chunkIdx];
        if (c == null) {
            return;
        }
        if (this.skyMode && !this.hasSkyLight) {
            return;
        }
        int sy = y >> 4;
        int slot = (chunkIdx << 4) | sy;
        byte[] data = this.lightData[slot];
        if (data == null) {
            if (value == 0) {
                return;
            }
            if (this.skyMode && value == 15 && y >= c.getHeightMap()[((gz & 15) << 4) | (gx & 15)]) {
                return;
            }
            ExtendedBlockStorage s = this.storages[slot];
            if (s == Chunk.NULL_BLOCK_STORAGE) {
                s = new ExtendedBlockStorage(sy << 4, this.hasSkyLight);
                c.getBlockStorageArray()[sy] = s;
                this.storages[slot] = s;
                if (this.hasSkyLight) {
                    initEmptySectionSkyLight(s, c.getHeightMap(), sy << 4);
                }
            }
            NibbleArray nib = this.skyMode ? s.getSkyLight() : s.getBlockLight();
            if (nib == null) {
                return;
            }
            data = nib.getData();
            this.lightData[slot] = data;
        }
        int lx = gx & 15;
        int ly = y & 15;
        int lz = gz & 15;
        int old = StarlightCore.getNibble(data, lx, ly, lz);
        if (old != value) {
            StarlightCore.setNibble(data, lx, ly, lz, value);
            this.chunkDirty[chunkIdx] = true;
            int dirtySlot = (chunkIdx << 4) | sy;
            this.dirtyBlocks[dirtySlot] = StarlightCore.addDirtyBlock(this.dirtyBlocks[dirtySlot], lx, ly, lz);
        }
    }

    @Override
    public int getEffectiveOpacity(int gx, int y, int gz) {
        int chunkIdx = (gx >> 4) * GRID_CHUNKS + (gz >> 4);
        ExtendedBlockStorage s = this.storages[(chunkIdx << 4) | (y >> 4)];
        if (s == Chunk.NULL_BLOCK_STORAGE) {
            return 1;
        }
        IBlockState state = s.get(gx & 15, y & 15, gz & 15);
        int opacity = state.getLightOpacity();
        if (opacity >= 15 && state.getLightValue() > 0) {
            return 1;
        }
        return opacity < 1 ? 1 : opacity;
    }

    @Override
    public int getBaseLight(int gx, int y, int gz, boolean sky) {
        int chunkIdx = (gx >> 4) * GRID_CHUNKS + (gz >> 4);
        if (sky) {
            Chunk c = this.chunks[chunkIdx];
            if (c != null && this.hasSkyLight && y >= c.getHeightMap()[((gz & 15) << 4) | (gx & 15)]) {
                return 15;
            }
            return 0;
        }
        ExtendedBlockStorage s = this.storages[(chunkIdx << 4) | (y >> 4)];
        if (s == Chunk.NULL_BLOCK_STORAGE) {
            return 0;
        }
        IBlockState state = s.get(gx & 15, y & 15, gz & 15);
        int emission = state.getLightValue();
        if (emission <= 0) {
            return 0;
        }
        return emission;
    }

    private static void initEmptySectionSkyLight(ExtendedBlockStorage storage, int[] heightMap, int yBase) {
        NibbleArray skyArr = storage.getSkyLight();
        if (skyArr == null) {
            return;
        }
        byte[] data = skyArr.getData();
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                int h = heightMap[(lz << 4) | lx];
                if (h <= yBase) {
                    for (int ly = 0; ly < 16; ly++) {
                        StarlightCore.setNibble(data, lx, ly, lz, 15);
                    }
                } else if (h < yBase + 16) {
                    for (int ly = h - yBase; ly < 16; ly++) {
                        StarlightCore.setNibble(data, lx, ly, lz, 15);
                    }
                }
            }
        }
    }

    private static int getOpacityFromArray(ExtendedBlockStorage[] arr, int lx, int y, int lz) {
        ExtendedBlockStorage s = arr[y >> 4];
        if (s == Chunk.NULL_BLOCK_STORAGE) {
            return 0;
        }
        IBlockState state = s.get(lx, y & 15, lz);
        return state == AIR ? 0 : state.getLightOpacity();
    }

    private static int getEmissionFromArray(ExtendedBlockStorage[] arr, int lx, int y, int lz) {
        ExtendedBlockStorage s = arr[y >> 4];
        if (s == Chunk.NULL_BLOCK_STORAGE) {
            return 0;
        }
        IBlockState state = s.get(lx, y & 15, lz);
        return state == AIR ? 0 : state.getLightValue();
    }
}
