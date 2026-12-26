package dev.froyln.liteoptimizer.world;

import net.minecraft.world.World;

/**
 * Zero-allocation per-thread marker linking {@code World.getCollisionBoxes} to its immediate
 * {@code World.getEntitiesWithinAABBExcludingEntity} call without using {@code @Redirect},
 * keeping {@code world/hard_hitbox_entity_list} compatible with mods (e.g. Kisde-Carpet) that
 * redirect the same invocation.
 */
public final class HardHitboxQuery {
    private static final ThreadLocal<World> ACTIVE_WORLD = new ThreadLocal<World>();

    private HardHitboxQuery() {
    }

    public static void enter(World world) {
        ACTIVE_WORLD.set(world);
    }

    public static boolean consume(World world) {
        if (ACTIVE_WORLD.get() == world) {
            ACTIVE_WORLD.set(null);
            return true;
        }
        return false;
    }

    public static void exit(World world) {
        if (ACTIVE_WORLD.get() == world) {
            ACTIVE_WORLD.set(null);
        }
    }
}
