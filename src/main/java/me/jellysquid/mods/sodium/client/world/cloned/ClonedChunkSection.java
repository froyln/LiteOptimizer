package me.jellysquid.mods.sodium.client.world.cloned;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.BlockEntityMesh;
import it.unimi.dsi.fastutil.shorts.Short2ByteOpenHashMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectMap;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import me.jellysquid.mods.sodium.client.util.math.ChunkSectionPos;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.gen.structure.StructureBoundingBox;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class ClonedChunkSection {
    private static final int SECTION_BLOCK_COUNT = 16 * 16 * 16;

    private final AtomicInteger referenceCount = new AtomicInteger(0);
    private boolean inCache;
    private boolean nullSection;
    private int[] heightMap;
    private final ClonedChunkSectionCache backingCache;

    private final Short2ObjectMap<TileEntity> blockEntities;
    private Short2ObjectMap<BlockEntityMesh> entityMeshes;
    private Short2ByteOpenHashMap blockEntityFlags;
    private final World world;

    private ChunkSectionPos pos;

    private IBlockState[] blockStates;

    private Biome[] biomeData;

    private NibbleArray blockLight;
    private NibbleArray skyLight;

    private IBlockState[] reusableBlockStates;
    private byte[] reusableBlockLightData;
    private NibbleArray reusableBlockLight;
    private byte[] reusableSkyLightData;
    private NibbleArray reusableSkyLight;
    private int[] reusableHeightMap;
    private Biome[] reusableBiomeData;

    private long lastUsedTimestamp = Long.MAX_VALUE;

    ClonedChunkSection(ClonedChunkSectionCache backingCache, World world) {
        this.backingCache = backingCache;
        this.world = world;
        this.blockEntities = new Short2ObjectOpenHashMap<>();
    }

    public void init(ChunkSectionPos pos) {
        Chunk chunk = world.getChunk(pos.getX(), pos.getZ());

        if (chunk == null) {
            throw new RuntimeException("Couldn't retrieve chunk at " + pos.toChunkPos());
        }

        ExtendedBlockStorage section = getChunkSection(chunk, pos);

        // LiteOptimizer: vanilla Chunk.getLightFor answers for a missing section from the heightmap
        // (sky light only above it); outside the build height (ChunkCache.getLightForExt) and in the
        // blank unloaded chunk (EmptyChunk.getLightFor) it is the type's default light everywhere
        this.heightMap = null;
        this.nullSection = section == Chunk.NULL_BLOCK_STORAGE;
        this.blockStates = null;
        this.blockLight = null;
        this.skyLight = null;

        boolean pooling = Config.isActive(Option.CHUNK_SECTION_POOLING);
        if (this.nullSection) {
            if (!chunk.isEmpty() && !isOutsideBuildHeight(ChunkSectionPos.getBlockCoord(pos.getY()))) {
                int[] srcHeightMap = chunk.getHeightMap();
                if (pooling) {
                    if (this.reusableHeightMap == null || this.reusableHeightMap.length != srcHeightMap.length) {
                        this.reusableHeightMap = new int[srcHeightMap.length];
                    }
                    System.arraycopy(srcHeightMap, 0, this.reusableHeightMap, 0, srcHeightMap.length);
                    this.heightMap = this.reusableHeightMap;
                } else {
                    this.heightMap = srcHeightMap.clone();
                }
            }
        } else {
            if (!section.isEmpty()) {
                IBlockState[] states;
                if (pooling) {
                    if (this.reusableBlockStates == null) {
                        this.reusableBlockStates = new IBlockState[SECTION_BLOCK_COUNT];
                    }
                    states = this.reusableBlockStates;
                } else {
                    states = new IBlockState[SECTION_BLOCK_COUNT];
                }
                for (int y = 0; y < 16; y++) {
                    int yOff = y << 8;
                    for (int z = 0; z < 16; z++) {
                        int yzOff = yOff | (z << 4);
                        for (int x = 0; x < 16; x++) {
                            states[yzOff | x] = section.get(x, y, z);
                        }
                    }
                }
                this.blockStates = states;
            }
            NibbleArray srcBlockLight = section.getBlockLight();
            if (srcBlockLight != null) {
                byte[] srcData = srcBlockLight.getData();
                if (pooling) {
                    if (this.reusableBlockLightData == null || this.reusableBlockLightData.length != srcData.length) {
                        this.reusableBlockLightData = new byte[srcData.length];
                        this.reusableBlockLight = new NibbleArray(this.reusableBlockLightData);
                    }
                    System.arraycopy(srcData, 0, this.reusableBlockLightData, 0, srcData.length);
                    this.blockLight = this.reusableBlockLight;
                } else {
                    this.blockLight = new NibbleArray(srcData.clone());
                }
            }
            NibbleArray srcSkyLight = section.getSkyLight();
            if (srcSkyLight != null) {
                byte[] srcData = srcSkyLight.getData();
                if (pooling) {
                    if (this.reusableSkyLightData == null || this.reusableSkyLightData.length != srcData.length) {
                        this.reusableSkyLightData = new byte[srcData.length];
                        this.reusableSkyLight = new NibbleArray(this.reusableSkyLightData);
                    }
                    System.arraycopy(srcData, 0, this.reusableSkyLightData, 0, srcData.length);
                    this.skyLight = this.reusableSkyLight;
                } else {
                    this.skyLight = new NibbleArray(srcData.clone());
                }
            }
        }

        this.pos = pos;

        int biomeLength = chunk.getBiomeArray().length;
        if (pooling) {
            if (this.reusableBiomeData == null || this.reusableBiomeData.length != biomeLength) {
                this.reusableBiomeData = new Biome[biomeLength];
            }
            this.biomeData = this.reusableBiomeData;
        } else {
            this.biomeData = new Biome[biomeLength];
        }

        StructureBoundingBox box = new StructureBoundingBox(pos.getMinX(), pos.getMinY(), pos.getMinZ(), pos.getMaxX(), pos.getMaxY(), pos.getMaxZ());

        this.blockEntities.clear();
        this.entityMeshes = null;
        this.blockEntityFlags = null;

        for (Map.Entry<BlockPos, TileEntity> entry : chunk.getTileEntityMap().entrySet()) {
            BlockPos entityPos = entry.getKey();

            if (box.isVecInside(entityPos)) {
                //this.blockEntities.put(BlockPos.asLong(entityPos.getX() & 15, entityPos.getY() & 15, entityPos.getZ() & 15), entry.getValue());
                short key = ChunkSectionPos.packLocal(entityPos);
                TileEntity tile = entry.getValue();
                this.blockEntities.put(key, tile);
                if (BlockEntityMesh.ENABLED && tile instanceof TileEntityChest) {
                    ((TileEntityChest) tile).checkForAdjacentChests();
                }
            }
        }

        if (!this.blockEntities.isEmpty()) {
            for (Map.Entry<BlockPos, TileEntity> entry : chunk.getTileEntityMap().entrySet()) {
                BlockPos entityPos = entry.getKey();

                if (box.isVecInside(entityPos)) {
                    short key = ChunkSectionPos.packLocal(entityPos);
                    TileEntity tile = entry.getValue();
                    BlockEntityMesh mesh = BlockEntityMesh.ENABLED
                            ? BlockEntityMesh.capture(tile, getBlockState(entityPos.getX() & 15, entityPos.getY() & 15, entityPos.getZ() & 15))
                            : null;
                    if (mesh != null) {
                        if (entityMeshes == null) entityMeshes = new Short2ObjectOpenHashMap<>();
                        entityMeshes.put(key, mesh);
                    } else {
                        TileEntitySpecialRenderer<TileEntity> renderer = TileEntityRendererDispatcher.instance.getRenderer(tile);
                        if (renderer != null) {
                            if (this.blockEntityFlags == null) {
                                this.blockEntityFlags = new Short2ByteOpenHashMap();
                            }
                            byte flags = renderer.isGlobalRenderer(tile) ? (byte) 3 : (byte) 1;
                            this.blockEntityFlags.put(key, flags);
                        }
                    }
                }
            }
        }

        BlockPos.MutableBlockPos biomePos = new BlockPos.MutableBlockPos();
        // Fill biome data
        for(int z = pos.getMinZ(); z <= pos.getMaxZ(); z++) {
            for(int x = pos.getMinX(); x <= pos.getMaxX(); x++) {
                biomePos.setPos(x, 100, z);
                this.biomeData[((z & 15) << 4) | (x & 15)] = world.getBiome(biomePos);
            }
        }
    }

    public IBlockState getBlockState(int x, int y, int z) {
        if (this.blockStates == null) {
            return Blocks.AIR.getDefaultState();
        }
        return this.blockStates[(y << 8) | (z << 4) | x];
    }

    public IBlockState[] getBlockStatesArray() {
        return this.blockStates;
    }

    public Biome getBiomeForNoiseGen(int x, int z) {
        return this.biomeData[x | z << 4];
    }

    public Biome[] getBiomeData() {
        return this.biomeData;
    }

    public BlockEntityMesh getEntityMesh(BlockPos pos) {
        return entityMeshes == null ? null : entityMeshes.get(ChunkSectionPos.packLocal(pos));
    }

    public byte getBlockEntityFlags(BlockPos pos) {
        return this.blockEntityFlags == null ? 0 : this.blockEntityFlags.get(ChunkSectionPos.packLocal(pos));
    }

    public TileEntity getBlockEntity(int x, int y, int z) {
        return this.blockEntities.get(packLocal(x, y, z));
    }

    public ChunkSectionPos getPosition() {
        return this.pos;
    }

    public int getLightLevel(int x, int y, int z, EnumSkyBlock type) {
        if (this.nullSection) {
            if (this.heightMap == null) {
                return type.defaultLightValue; // EmptyChunk.getLightFor
            }

            return this.pos.getMinY() + y >= this.heightMap[z << 4 | x] ? type.defaultLightValue : 0; // Chunk.canSeeSky
        }

        NibbleArray lightArray = type == EnumSkyBlock.BLOCK ? this.blockLight : this.skyLight;
        return lightArray != null ? lightArray.get(x, y, z) : type.defaultLightValue;
    }

    private static ExtendedBlockStorage getChunkSection(Chunk chunk, ChunkSectionPos pos) {
        ExtendedBlockStorage section = null;

        if (!isOutsideBuildHeight(ChunkSectionPos.getBlockCoord(pos.getY()))) {
            section = chunk.getBlockStorageArray()[pos.getY()];
        }

        return section;
    }

    private static boolean isOutsideBuildHeight(int y) {
        return y < 0 || y >= 256;
    }

    public void acquireReference() {
        this.referenceCount.incrementAndGet();
    }

    public boolean releaseReference() {
        return this.referenceCount.decrementAndGet() <= 0;
    }

    int getReferenceCount() {
        return this.referenceCount.get();
    }

    boolean isInCache() {
        return this.inCache;
    }

    void setInCache(boolean inCache) {
        this.inCache = inCache;
    }

    void clearReferencesForPool() {
        this.blockEntities.clear();
        this.entityMeshes = null;
        this.blockEntityFlags = null;
        this.pos = null;
        this.blockStates = null;
        this.blockLight = null;
        this.skyLight = null;
        this.heightMap = null;
        this.biomeData = null;
        this.lastUsedTimestamp = Long.MAX_VALUE;
    }

    public long getLastUsedTimestamp() {
        return this.lastUsedTimestamp;
    }

    public void setLastUsedTimestamp(long timestamp) {
        this.lastUsedTimestamp = timestamp;
    }

    public ClonedChunkSectionCache getBackingCache() {
        return this.backingCache;
    }
    
    /**
     * @param x The local x-coordinate
     * @param y The local y-coordinate
     * @param z The local z-coordinate
     * @return An index which can be used to key entities or blocks within a chunk
     */
    private static short packLocal(int x, int y, int z) {
        return (short) (x << 8 | z << 4 | y);
    }
}
