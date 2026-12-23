package dev.froyln.liteoptimizer.ai;

import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.Block;
import net.minecraft.block.BlockBanner;
import net.minecraft.block.BlockBasePressurePlate;
import net.minecraft.block.BlockCauldron;
import net.minecraft.block.BlockChorusPlant;
import net.minecraft.block.BlockDoor;
import net.minecraft.block.BlockFence;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockRailBase;
import net.minecraft.block.BlockSign;
import net.minecraft.block.BlockSnow;
import net.minecraft.block.BlockWall;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

/**
 * Caches state-invariant {@link PathNodeType} results on blockstate instances for
 * {@code WalkNodeProcessor.getPathNodeTypeRaw}. Modded blocks overriding {@code isPassable}
 * are tagged with {@link #DYNAMIC} and fall back to {@code block.isPassable(access, pos)}.
 */
public final class PathNodeCache {
    public static final Object DYNAMIC = new Object();
    private static volatile PathNodeType[] values = PathNodeType.values();

    private static final String IS_PASSABLE_NAME = findIsPassableName();
    private static final ConcurrentHashMap<Class<?>, Class<?>> IS_PASSABLE_OWNER = new ConcurrentHashMap<Class<?>, Class<?>>();

    private PathNodeCache() {
    }

    public static PathNodeType[] getValues() {
        return values;
    }

    public static PathNodeType byOrdinal(int ordinal) {
        PathNodeType[] arr = values;
        if (ordinal >= arr.length) {
            arr = PathNodeType.values();
            values = arr;
        }
        return arr[ordinal];
    }

    private static String findIsPassableName() {
        for (Method m : BlockSign.class.getDeclaredMethods()) {
            if (m.getReturnType() != boolean.class) {
                continue;
            }
            Class<?>[] params = m.getParameterTypes();
            if (params.length == 2 && params[0] == IBlockAccess.class && params[1] == BlockPos.class) {
                try {
                    Block.class.getDeclaredMethod(m.getName(), IBlockAccess.class, BlockPos.class);
                    return m.getName();
                } catch (NoSuchMethodException ignored) {
                }
            }
        }
        return null;
    }

    private static boolean isPassableDeclaredBy(Class<?> cls, Class<?> expectedOwner) {
        if (IS_PASSABLE_NAME == null) {
            return false;
        }
        Class<?> owner = IS_PASSABLE_OWNER.get(cls);
        if (owner == null) {
            try {
                owner = cls.getMethod(IS_PASSABLE_NAME, IBlockAccess.class, BlockPos.class).getDeclaringClass();
            } catch (NoSuchMethodException ignored) {
                owner = Object.class;
            }
            IS_PASSABLE_OWNER.put(cls, owner);
        }
        return owner == expectedOwner;
    }

    public static PathNodeType getRaw(IBlockAccess access, IBlockState state, BlockPos pos) {
        if (state instanceof IPathNodeState) {
            IPathNodeState cache = (IPathNodeState) state;
            Object cached = cache.liteoptimizer$getPathNodeCache();
            if (cached instanceof PathNodeType) {
                return (PathNodeType) cached;
            }
            if (cached == null) {
                Object computed = computeStatic(state);
                cache.liteoptimizer$setPathNodeCache(computed);
                if (computed instanceof PathNodeType) {
                    return (PathNodeType) computed;
                }
            }
            return state.getBlock().isPassable(access, pos.toImmutable()) ? PathNodeType.OPEN : PathNodeType.BLOCKED;
        }
        return computeUncached(access, state, pos);
    }

    public static Object computeStatic(IBlockState state) {
        Material mat = state.getMaterial();
        if (mat == Material.AIR) {
            return PathNodeType.OPEN;
        }
        Block block = state.getBlock();
        if (block == Blocks.TRAPDOOR || block == Blocks.IRON_TRAPDOOR || block == Blocks.WATERLILY) {
            return PathNodeType.TRAPDOOR;
        }
        if (block == Blocks.FIRE) {
            return PathNodeType.DAMAGE_FIRE;
        }
        if (block == Blocks.CACTUS) {
            return PathNodeType.DAMAGE_CACTUS;
        }
        if (block instanceof BlockDoor) {
            boolean open = state.getValue(BlockDoor.OPEN).booleanValue();
            if (!open && mat == Material.WOOD) {
                return PathNodeType.DOOR_WOOD_CLOSED;
            }
            if (!open && mat == Material.IRON) {
                return PathNodeType.DOOR_IRON_CLOSED;
            }
            if (open) {
                return PathNodeType.DOOR_OPEN;
            }
        }
        if (block instanceof BlockRailBase) {
            return PathNodeType.RAIL;
        }
        if (block instanceof BlockFence || block instanceof BlockWall
                || (block instanceof BlockFenceGate && !state.getValue(BlockFenceGate.OPEN).booleanValue())) {
            return PathNodeType.FENCE;
        }
        if (mat == Material.WATER) {
            return PathNodeType.WATER;
        }
        if (mat == Material.LAVA) {
            return PathNodeType.LAVA;
        }
        if (block instanceof BlockFenceGate) {
            return isPassableDeclaredBy(block.getClass(), BlockFenceGate.class) ? PathNodeType.OPEN : DYNAMIC;
        }
        if (block instanceof BlockSnow) {
            if (isPassableDeclaredBy(block.getClass(), BlockSnow.class)) {
                return state.getValue(BlockSnow.LAYERS).intValue() < 5 ? PathNodeType.OPEN : PathNodeType.BLOCKED;
            }
            return DYNAMIC;
        }
        if (block instanceof BlockBanner) {
            return isPassableDeclaredBy(block.getClass(), BlockBanner.class) ? PathNodeType.OPEN : DYNAMIC;
        }
        if (block instanceof BlockBasePressurePlate) {
            return isPassableDeclaredBy(block.getClass(), BlockBasePressurePlate.class) ? PathNodeType.OPEN : DYNAMIC;
        }
        if (block instanceof BlockCauldron) {
            return isPassableDeclaredBy(block.getClass(), BlockCauldron.class) ? PathNodeType.OPEN : DYNAMIC;
        }
        if (block instanceof BlockSign) {
            return isPassableDeclaredBy(block.getClass(), BlockSign.class) ? PathNodeType.OPEN : DYNAMIC;
        }
        if (block instanceof BlockChorusPlant) {
            return isPassableDeclaredBy(block.getClass(), BlockChorusPlant.class) ? PathNodeType.BLOCKED : DYNAMIC;
        }
        if (isPassableDeclaredBy(block.getClass(), Block.class)) {
            return !mat.blocksMovement() ? PathNodeType.OPEN : PathNodeType.BLOCKED;
        }
        return DYNAMIC;
    }

    private static PathNodeType computeUncached(IBlockAccess access, IBlockState state, BlockPos pos) {
        Object result = computeStatic(state);
        if (result instanceof PathNodeType) {
            return (PathNodeType) result;
        }
        return state.getBlock().isPassable(access, pos.toImmutable()) ? PathNodeType.OPEN : PathNodeType.BLOCKED;
    }
}
