package dev.froyln.liteoptimizer.world;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.item.EntityTNTPrimed;
import net.minecraft.init.Blocks;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Helpers for {@code world/falling_block_movement}.
 *
 * Detects when a falling block or primed TNT sweeps strictly through loaded, empty/air
 * sections inside the world border with no hard-hitbox entities nearby so {@code Entity.move}
 * can skip {@code getCollisionBoxes}, list allocation, and fence/step-sound lookups.
 */
public final class FallingMovementHelper {
    private static final double MAX_FAST_DISPLACEMENT = 32.0D;

    private FallingMovementHelper() {
    }

    public static boolean isTargetEntity(Entity entity) {
        return entity instanceof EntityFallingBlock || entity instanceof EntityTNTPrimed;
    }

    public static boolean isEmptyAirSweep(World world, Entity entity, AxisAlignedBB bb, double x, double y, double z) {
        if (world == null || entity == null || bb == null) {
            return false;
        }
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return false;
        }
        if (Math.abs(x) > MAX_FAST_DISPLACEMENT
                || Math.abs(y) > MAX_FAST_DISPLACEMENT
                || Math.abs(z) > MAX_FAST_DISPLACEMENT) {
            return false;
        }
        AxisAlignedBB swept = bb.expand(x, y, z);
        if (!world.getWorldBorder().contains(swept)) {
            return false;
        }

        int minX = MathHelper.floor(swept.minX) - 1;
        int maxX = MathHelper.ceil(swept.maxX);
        int minY = MathHelper.floor(swept.minY) - 1;
        int maxY = MathHelper.ceil(swept.maxY);
        int minZ = MathHelper.floor(swept.minZ) - 1;
        int maxZ = MathHelper.ceil(swept.maxZ);

        IChunkProvider provider = world.getChunkProvider();

        int cMinX = minX >> 4;
        int cMaxX = maxX >> 4;
        int cMinZ = minZ >> 4;
        int cMaxZ = maxZ >> 4;
        for (int cx = cMinX; cx <= cMaxX; cx++) {
            for (int cz = cMinZ; cz <= cMaxZ; cz++) {
                Chunk chunk = provider.getLoadedChunk(cx, cz);
                if (chunk == null) {
                    return false;
                }
                if (maxY < 0 || minY > 255) {
                    continue;
                }
                int sy0 = Math.max(0, minY >> 4);
                int sy1 = Math.min(15, maxY >> 4);
                ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
                int bx0 = Math.max(minX, cx << 4);
                int bx1 = Math.min(maxX, (cx << 4) + 15);
                int bz0 = Math.max(minZ, cz << 4);
                int bz1 = Math.min(maxZ, (cz << 4) + 15);
                for (int sy = sy0; sy <= sy1; sy++) {
                    ExtendedBlockStorage storage = storages[sy];
                    if (storage == Chunk.NULL_BLOCK_STORAGE || storage.isEmpty()) {
                        continue;
                    }
                    int by0 = Math.max(minY, sy << 4);
                    int by1 = Math.min(maxY, (sy << 4) + 15);
                    for (int bx = bx0; bx <= bx1; bx++) {
                        int lx = bx & 15;
                        for (int by = by0; by <= by1; by++) {
                            int ly = by & 15;
                            for (int bz = bz0; bz <= bz1; bz++) {
                                if (storage.get(lx, ly, bz & 15).getBlock() != Blocks.AIR) {
                                    return false;
                                }
                            }
                        }
                    }
                }
            }
        }

        AxisAlignedBB grown = swept.grow(0.25D);
        int eMinX = MathHelper.floor((grown.minX - 2.0D) / 16.0D);
        int eMaxX = MathHelper.floor((grown.maxX + 2.0D) / 16.0D);
        int eMinZ = MathHelper.floor((grown.minZ - 2.0D) / 16.0D);
        int eMaxZ = MathHelper.floor((grown.maxZ + 2.0D) / 16.0D);
        int eMinY = MathHelper.clamp(MathHelper.floor((grown.minY - 2.0D) / 16.0D), 0, 15);
        int eMaxY = MathHelper.clamp(MathHelper.floor((grown.maxY + 2.0D) / 16.0D), 0, 15);

        for (int cx = eMinX; cx <= eMaxX; cx++) {
            for (int cz = eMinZ; cz <= eMaxZ; cz++) {
                Chunk chunk = provider.getLoadedChunk(cx, cz);
                if (chunk == null) {
                    return false;
                }
                if (chunk instanceof IHardHitboxChunk) {
                    IHardHitboxChunk hardChunk = (IHardHitboxChunk) chunk;
                    for (int sy = eMinY; sy <= eMaxY; sy++) {
                        if (hardChunk.liteoptimizer$hardHitboxEntities(sy) != null) {
                            return false;
                        }
                    }
                } else {
                    ClassInheritanceMultiMap<Entity>[] lists = chunk.getEntityLists();
                    for (int sy = eMinY; sy <= eMaxY; sy++) {
                        ClassInheritanceMultiMap<Entity> list = lists[sy];
                        if (!list.isEmpty()) {
                            for (Entity other : list) {
                                if (other != entity && other.getCollisionBoundingBox() != null) {
                                    return false;
                                }
                            }
                        }
                    }
                }
            }
        }

        return true;
    }
}
