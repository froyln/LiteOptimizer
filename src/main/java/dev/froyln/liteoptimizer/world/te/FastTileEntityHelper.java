package dev.froyln.liteoptimizer.world.te;

import java.util.Arrays;
import java.util.List;

import net.minecraft.block.BlockStainedGlass;
import net.minecraft.block.BlockStainedGlassPane;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.passive.EntitySheep;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Direct-section helpers for {@code TileEntityBeacon.updateSegmentColors} that skip empty
 * {@link ExtendedBlockStorage} sections in O(1) and avoid repeated {@code World.getBlockState}
 * chunk map lookups.
 */
public final class FastTileEntityHelper {
    private FastTileEntityHelper() {
    }

    /**
     * Scans the beacon beam column directly from {@link ExtendedBlockStorage} sections.
     * Returns {@code true} if the beam reached world height unobstructed (beacon pyramid levels
     * should then be computed), or {@code false} if blocked.
     */
    public static boolean scanBeamSegments(
        World world,
        BlockPos pos,
        List<TileEntityBeacon.BeamSegment> beamSegments
    ) {
        beamSegments.clear();
        int bx = pos.getX();
        int by = pos.getY();
        int bz = pos.getZ();
        int lx = bx & 15;
        int lz = bz & 15;
        Chunk chunk = world.getChunk(bx >> 4, bz >> 4);
        ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();

        TileEntityBeacon.BeamSegment segment = new TileEntityBeacon.BeamSegment(EntitySheep.getDyeRgb(EnumDyeColor.WHITE));
        beamSegments.add(segment);
        boolean firstColor = true;

        for (int y = by + 1; y < 256; y++) {
            int sy = y >> 4;
            ExtendedBlockStorage storage = (sy >= 0 && sy < storages.length) ? storages[sy] : Chunk.NULL_BLOCK_STORAGE;
            if (storage == Chunk.NULL_BLOCK_STORAGE || storage.isEmpty()) {
                int endY = Math.min(255, ((sy + 1) << 4) - 1);
                ((IBeamSegmentHeight) (Object) segment).liteoptimizer$addHeight(endY - y + 1);
                y = endY;
                continue;
            }
            IBlockState state = storage.get(lx, y & 15, lz);
            float[] color;
            if (state.getBlock() == Blocks.STAINED_GLASS) {
                color = state.getValue(BlockStainedGlass.COLOR).getColorComponentValues();
            } else if (state.getBlock() == Blocks.STAINED_GLASS_PANE) {
                color = state.getValue(BlockStainedGlassPane.COLOR).getColorComponentValues();
            } else if (state.getLightOpacity() < 15 || state.getBlock() == Blocks.BEDROCK) {
                ((IBeamSegmentHeight) (Object) segment).liteoptimizer$addHeight(1);
                continue;
            } else {
                beamSegments.clear();
                return false;
            }

            if (!firstColor) {
                float[] prev = segment.getColors();
                color = new float[] {
                    (prev[0] + color[0]) / 2.0F,
                    (prev[1] + color[1]) / 2.0F,
                    (prev[2] + color[2]) / 2.0F
                };
            }
            if (Arrays.equals(color, segment.getColors())) {
                ((IBeamSegmentHeight) (Object) segment).liteoptimizer$addHeight(1);
            } else {
                segment = new TileEntityBeacon.BeamSegment(color);
                beamSegments.add(segment);
            }
            firstColor = false;
        }
        return true;
    }

    /**
     * Checks whether the beacon pyramid layers (1..4) are complete using direct chunk-cached lookups.
     */
    public static int computePyramidLevels(World world, int bx, int by, int bz) {
        int levels = 0;
        for (int level = 1; level <= 4; level++) {
            int y = by - level;
            if (y < 0) {
                break;
            }
            int sy = y >> 4;
            int ly = y & 15;
            boolean valid = true;
            int lastCx = Integer.MIN_VALUE;
            int lastCz = Integer.MIN_VALUE;
            ExtendedBlockStorage storage = Chunk.NULL_BLOCK_STORAGE;

            for (int x = bx - level; x <= bx + level && valid; x++) {
                int cx = x >> 4;
                int lx = x & 15;
                for (int z = bz - level; z <= bz + level; z++) {
                    int cz = z >> 4;
                    if (cx != lastCx || cz != lastCz) {
                        lastCx = cx;
                        lastCz = cz;
                        Chunk chunk = world.getChunk(cx, cz);
                        ExtendedBlockStorage[] arr = chunk.getBlockStorageArray();
                        storage = (sy >= 0 && sy < arr.length) ? arr[sy] : Chunk.NULL_BLOCK_STORAGE;
                    }
                    if (storage == Chunk.NULL_BLOCK_STORAGE || storage.isEmpty()) {
                        valid = false;
                        break;
                    }
                    net.minecraft.block.Block block = storage.get(lx, ly, z & 15).getBlock();
                    if (block != Blocks.EMERALD_BLOCK
                        && block != Blocks.GOLD_BLOCK
                        && block != Blocks.DIAMOND_BLOCK
                        && block != Blocks.IRON_BLOCK) {
                        valid = false;
                        break;
                    }
                }
            }
            if (!valid) {
                break;
            }
            levels = level;
        }
        return levels;
    }
}
