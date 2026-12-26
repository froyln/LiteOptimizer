package dev.froyln.liteoptimizer.world;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.world.World;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** Optional reflection bridge for Kisde-Carpet; LiteOptimizer has no runtime dependency on it. */
public final class CarpetCompat {
    private static final Logger LOGGER = LogManager.getLogger("LiteOptimizer");
    private static final Method IS_ACTIVE_FOR_WORLD;
    private static final Method IS_ACTIVE_FOR_SERVER_WORLD;
    private static final Field HOPPER_NO_ITEM_COST;
    private static final Field HOPPER_COUNTERS;
    private static final Field TNT_RANDOM_RANGE;
    private static boolean warnedHopper;
    private static boolean warnedTnt;

    static {
        Method activeWorld = null;
        Method activeServerWorld = null;
        Field noItemCost = null;
        Field counters = null;
        Field tntRange = null;
        try {
            Class<?> settings = Class.forName("dev.bulletcarpet.singleplayer.rules.SingleplayerCarpetSettings");
            activeWorld = settings.getMethod("isActiveForWorld", World.class);
            activeServerWorld = settings.getMethod("isActiveForServerWorld", World.class);
            noItemCost = settings.getField("hopperNoItemCost");
            counters = settings.getField("hopperCounters");
            tntRange = settings.getField("tntRandomRange");
        } catch (ClassNotFoundException ignored) {
            // Kisde-Carpet is optional.
        } catch (ReflectiveOperationException | LinkageError ex) {
            LOGGER.warn("Could not bind Kisde-Carpet singleplayer rule settings", ex);
        }
        IS_ACTIVE_FOR_WORLD = activeWorld;
        IS_ACTIVE_FOR_SERVER_WORLD = activeServerWorld;
        HOPPER_NO_ITEM_COST = noItemCost;
        HOPPER_COUNTERS = counters;
        TNT_RANDOM_RANGE = tntRange;
    }

    private CarpetCompat() {
    }

    public static boolean hasActiveHopperTransferRules(World world) {
        if (world == null || IS_ACTIVE_FOR_SERVER_WORLD == null || HOPPER_NO_ITEM_COST == null || HOPPER_COUNTERS == null) {
            return false;
        }
        try {
            boolean noItemCost = HOPPER_NO_ITEM_COST.getBoolean(null);
            Object counterMode = HOPPER_COUNTERS.get(null);
            boolean countersOn = counterMode instanceof String && !"off".equalsIgnoreCase((String) counterMode);
            if (!noItemCost && !countersOn) {
                return false;
            }
            return Boolean.TRUE.equals(IS_ACTIVE_FOR_SERVER_WORLD.invoke(null, world));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            if (!warnedHopper) {
                LOGGER.warn("Could not read Kisde-Carpet hopper rule settings", ex);
                warnedHopper = true;
            }
            return false;
        }
    }

    public static boolean hasActiveTntRandomRange(World world) {
        if (world == null || IS_ACTIVE_FOR_WORLD == null || TNT_RANDOM_RANGE == null) {
            return false;
        }
        try {
            if (TNT_RANDOM_RANGE.getDouble(null) < 0.0D) {
                return false;
            }
            return Boolean.TRUE.equals(IS_ACTIVE_FOR_WORLD.invoke(null, world));
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ex) {
            if (!warnedTnt) {
                LOGGER.warn("Could not read Kisde-Carpet tntRandomRange setting", ex);
                warnedTnt = true;
            }
            return false;
        }
    }
}
