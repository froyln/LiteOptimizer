package dev.froyln.liteoptimizer.world;

import net.minecraft.block.Block;
import net.minecraft.block.BlockFarmland;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

public final class FarmScan {
    private FarmScan() {}

    /** Keep vanilla load order at chunk edges, in debug worlds and for custom providers. */
    public static ExtendedBlockStorage[] sections(World world, BlockPos pos, int radius) {
        int x = pos.getX() & 15;
        int z = pos.getZ() & 15;
        if (x < radius || x + radius >= 16 || z < radius || z + radius >= 16
                || pos.getY() < 1 || pos.getY() > 254 || world.getClass() != WorldServer.class
                || world.getWorldType() == WorldType.DEBUG_ALL_BLOCK_STATES) return null;
        Chunk chunk = world.getChunk(pos);
        return chunk.getClass() == Chunk.class ? chunk.getBlockStorageArray() : null;
    }

    public static boolean hasWater(ExtendedBlockStorage[] sections, int x, int y, int z) {
        for (int dz = -4; dz <= 4; dz++) {
            for (int h = y; h <= y + 1; h++) {
                ExtendedBlockStorage section = sections[h >> 4];
                if (section == Chunk.NULL_BLOCK_STORAGE) continue;
                for (int dx = -4; dx <= 4; dx++) {
                    if (section.get(x + dx, h & 15, z + dz).getMaterial() == Material.WATER) return true;
                }
            }
        }
        return false;
    }

    public static float growth(Block crop, ExtendedBlockStorage[] sections, int x, int y, int z) {
        float chance = 1.0F;
        ExtendedBlockStorage soil = sections[(y - 1) >> 4];
        if (soil != Chunk.NULL_BLOCK_STORAGE) {
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    IBlockState state = soil.get(x + dx, (y - 1) & 15, z + dz);
                    if (state.getBlock() == Blocks.FARMLAND) {
                        float weight = state.getValue(BlockFarmland.MOISTURE) > 0 ? 3.0F : 1.0F;
                        chance += dx == 0 && dz == 0 ? weight : weight * 0.25F;
                    }
                }
            }
        }
        ExtendedBlockStorage plants = sections[y >> 4];
        if (plants == Chunk.NULL_BLOCK_STORAGE) return crop == Blocks.AIR ? chance * 0.5F : chance;
        int h = y & 15;
        boolean row = plants.get(x - 1, h, z).getBlock() == crop || plants.get(x + 1, h, z).getBlock() == crop;
        boolean column = plants.get(x, h, z - 1).getBlock() == crop || plants.get(x, h, z + 1).getBlock() == crop;
        if ((row && column) || plants.get(x - 1, h, z - 1).getBlock() == crop
                || plants.get(x + 1, h, z - 1).getBlock() == crop
                || plants.get(x + 1, h, z + 1).getBlock() == crop
                || plants.get(x - 1, h, z + 1).getBlock() == crop) return chance * 0.5F;
        return chance;
    }
}
