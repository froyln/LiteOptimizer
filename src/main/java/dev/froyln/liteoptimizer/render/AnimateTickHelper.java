package dev.froyln.liteoptimizer.render;

import java.lang.reflect.Method;
import java.util.Random;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Detects whether a {@link Block} subclass overrides {@code randomDisplayTick} using the unique
 * {@code (IBlockState, World, BlockPos, Random) -> void} method signature on {@link Block} so it
 * works identically in MCP, Searge, and Notch obfuscated environments.
 */
public final class AnimateTickHelper {
    private static final String RANDOM_DISPLAY_TICK_NAME = findRandomDisplayTickName();

    private static final ClassValue<Boolean> OVERRIDES_DISPLAY_TICK = new ClassValue<Boolean>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            if (RANDOM_DISPLAY_TICK_NAME == null) {
                return Boolean.TRUE;
            }
            Class<?> current = type;
            while (current != null && current != Block.class && current != Object.class) {
                try {
                    current.getDeclaredMethod(
                            RANDOM_DISPLAY_TICK_NAME,
                            IBlockState.class,
                            World.class,
                            BlockPos.class,
                            Random.class);
                    return Boolean.TRUE;
                } catch (NoSuchMethodException ignored) {
                    current = current.getSuperclass();
                }
            }
            return Boolean.FALSE;
        }
    };

    private AnimateTickHelper() {
    }

    private static String findRandomDisplayTickName() {
        String match = null;
        for (Method method : Block.class.getDeclaredMethods()) {
            if (method.getReturnType() != void.class) {
                continue;
            }
            Class<?>[] params = method.getParameterTypes();
            if (params.length == 4
                    && params[0] == IBlockState.class
                    && params[1] == World.class
                    && params[2] == BlockPos.class
                    && params[3] == Random.class) {
                if (match != null) {
                    return null;
                }
                match = method.getName();
            }
        }
        return match;
    }

    public static boolean hasRandomDisplayTick(Block block) {
        return block != null && OVERRIDES_DISPLAY_TICK.get(block.getClass());
    }
}
