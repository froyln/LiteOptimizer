package dev.froyln.liteoptimizer.render.particles;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEnchantmentTable;
import net.minecraft.client.particle.ParticleExplosionLarge;
import net.minecraft.client.particle.ParticleFirework;
import net.minecraft.client.particle.ParticleItemPickup;
import net.minecraft.client.particle.ParticleMobAppearance;
import net.minecraft.client.particle.ParticlePortal;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.util.math.AxisAlignedBB;

import java.lang.reflect.Field;

/** Visual bounds shared by the async and vanilla particle render paths. */
public final class ParticleVisibility {
    // A billboard corner can project both half-edges onto the same world axis.
    private static final double OVERLAY_RADIUS = (double) 7.1F * Math.sqrt(2.0D);
    private static final double LARGE_EXPLOSION_RADIUS = 2.0D * Math.sqrt(2.0D);

    private ParticleVisibility() {
    }

    /** Returns null when the physics bound cannot safely be used to cull the effect. */
    public static AxisAlignedBB visualBounds(Particle particle, float partialTicks) {
        if (particle instanceof ParticleMobAppearance || particle instanceof ParticleItemPickup) {
            // The guardian is camera-locked; pickup renders an entity moving toward a target.
            return null;
        }

        double radius;
        if (particle instanceof ParticlePortal || particle instanceof ParticleEnchantmentTable) {
            // These particles update their position but not their bounding box.
            radius = 0.0D;
        } else if (particle instanceof ParticleFirework.Overlay) {
            radius = OVERLAY_RADIUS;
        } else if (particle instanceof ParticleExplosionLarge) {
            radius = LARGE_EXPLOSION_RADIUS;
        } else {
            return particle.getBoundingBox();
        }

        return RenderPosition.bounds(particle, partialTicks, radius);
    }

    public static boolean intersectsFrustum(Frustum frustum, AxisAlignedBB box) {
        return frustum.isBoxInFrustum(
                box.minX - 1.0D, box.minY - 1.0D, box.minZ - 1.0D,
                box.maxX + 1.0D, box.maxY + 1.0D, box.maxZ + 1.0D);
    }

    // Particle exposes no position getters. Resolve the 1.12.2 MCP/SRG/Notch
    // fields once, only for effects whose render position is needed. If mapping
    // or access is unavailable, fail open for those effects, not ordinary ones.
    private static final class RenderPosition {
        private static final Field PREV_X = findField("prevPosX", "field_187123_c", "d");
        private static final Field PREV_Y = findField("prevPosY", "field_187124_d", "e");
        private static final Field PREV_Z = findField("prevPosZ", "field_187125_e", "f");
        private static final Field X = findField("posX", "field_187126_f", "g");
        private static final Field Y = findField("posY", "field_187127_g", "h");
        private static final Field Z = findField("posZ", "field_187128_h", "i");
        private static final boolean AVAILABLE = PREV_X != null && PREV_Y != null && PREV_Z != null
                && X != null && Y != null && Z != null;

        private static Field findField(String... names) {
            for (String name : names) {
                try {
                    Field field = Particle.class.getDeclaredField(name);
                    if (field.getType() == double.class) {
                        field.setAccessible(true);
                        return field;
                    }
                } catch (NoSuchFieldException ignored) {
                    // Try the next naming environment.
                } catch (SecurityException ignored) {
                    return null;
                }
            }
            return null;
        }

        private static AxisAlignedBB bounds(Particle particle, float partialTicks, double radius) {
            if (!AVAILABLE) {
                return null;
            }
            try {
                double x = interpolate(particle, PREV_X, X, partialTicks);
                double y = interpolate(particle, PREV_Y, Y, partialTicks);
                double z = interpolate(particle, PREV_Z, Z, partialTicks);
                if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                    return null;
                }
                return new AxisAlignedBB(x - radius, y - radius, z - radius,
                        x + radius, y + radius, z + radius);
            } catch (IllegalAccessException ignored) {
                return null;
            }
        }

        private static double interpolate(Particle particle, Field previous, Field current, float partialTicks)
                throws IllegalAccessException {
            double start = previous.getDouble(particle);
            return start + (current.getDouble(particle) - start) * partialTicks;
        }
    }
}
