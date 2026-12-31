package dev.froyln.liteoptimizer.render.occlusion;

/**
 * Pure-Java 3D Amanatides &amp; Woo DDA voxel ray tracer for conservative AABB occlusion culling.
 *
 * <p>Strict fail-open contract: any uncached section, out-of-bounds Y coordinate, camera inside an
 * opaque block, close-range target, or ray hitting the step cap returns visible ({@code true}).
 */
public final class VoxelRayTracer {
    private static final double BOX_EXPAND = 0.15D;
    private static final double CLOSE_DIST_SQ = 4.0D;
    private static final int MAX_STEPS = 256;
    private static final double SAMPLE_SPACING = 0.75D;

    public interface OpacityLookup {
        boolean isOpaque(int x, int y, int z);
    }

    private VoxelRayTracer() {
    }

    public static boolean isBoxVisible(double camX, double camY, double camZ,
                                       double minX, double minY, double minZ,
                                       double maxX, double maxY, double maxZ,
                                       OpacityLookup lookup) {
        if (lookup == null) {
            return true;
        }
        double eMinX = minX - BOX_EXPAND;
        double eMinY = minY - BOX_EXPAND;
        double eMinZ = minZ - BOX_EXPAND;
        double eMaxX = maxX + BOX_EXPAND;
        double eMaxY = maxY + BOX_EXPAND;
        double eMaxZ = maxZ + BOX_EXPAND;

        // Squared distance from camera to expanded AABB
        double dx = camX < eMinX ? eMinX - camX : (camX > eMaxX ? camX - eMaxX : 0.0D);
        double dy = camY < eMinY ? eMinY - camY : (camY > eMaxY ? camY - eMaxY : 0.0D);
        double dz = camZ < eMinZ ? eMinZ - camZ : (camZ > eMaxZ ? camZ - eMaxZ : 0.0D);
        if (dx * dx + dy * dy + dz * dz <= CLOSE_DIST_SQ) {
            return true;
        }

        int cx = floor(camX);
        int cy = floor(camY);
        int cz = floor(camZ);
        if (cy >= 0 && cy <= 255 && lookup.isOpaque(cx, cy, cz)) {
            return true;
        }

        int tMinX = floor(eMinX);
        int tMinY = floor(eMinY);
        int tMinZ = floor(eMinZ);
        int tMaxX = floor(eMaxX);
        int tMaxY = floor(eMaxY);
        int tMaxZ = floor(eMaxZ);

        // Center ray first (fast accept for visible targets)
        double midX = (eMinX + eMaxX) * 0.5D;
        double midY = (eMinY + eMaxY) * 0.5D;
        double midZ = (eMinZ + eMaxZ) * 0.5D;
        if (isRayClear(camX, camY, camZ, midX, midY, midZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }

        // All 8 corners of the expanded AABB
        if (isRayClear(camX, camY, camZ, eMinX, eMinY, eMinZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        if (isRayClear(camX, camY, camZ, eMaxX, eMinY, eMinZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        if (isRayClear(camX, camY, camZ, eMinX, eMaxY, eMinZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        if (isRayClear(camX, camY, camZ, eMaxX, eMaxY, eMinZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        if (isRayClear(camX, camY, camZ, eMinX, eMinY, eMaxZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        if (isRayClear(camX, camY, camZ, eMaxX, eMinY, eMaxZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        if (isRayClear(camX, camY, camZ, eMinX, eMaxY, eMaxZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        if (isRayClear(camX, camY, camZ, eMaxX, eMaxY, eMaxZ, tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
            return true;
        }
        // Along the middle of each long side, so a target bigger than a gap is still seen through it
        for (int axis = 0; axis < 3; axis++) {
            double min = axis == 0 ? eMinX : axis == 1 ? eMinY : eMinZ;
            double span = (axis == 0 ? eMaxX : axis == 1 ? eMaxY : eMaxZ) - min;
            int steps = (int) Math.ceil(span / SAMPLE_SPACING);
            for (int i = 1; i < steps; i++) {
                double at = min + span * i / steps;
                if (isRayClear(camX, camY, camZ, axis == 0 ? at : midX, axis == 1 ? at : midY, axis == 2 ? at : midZ,
                        tMinX, tMinY, tMinZ, tMaxX, tMaxY, tMaxZ, lookup)) {
                    return true;
                }
            }
        }

        return false;
    }

    public static boolean isRayClear(double sx, double sy, double sz,
                                     double ex, double ey, double ez,
                                     int tMinX, int tMinY, int tMinZ,
                                     int tMaxX, int tMaxY, int tMaxZ,
                                     OpacityLookup lookup) {
        double dirX = ex - sx;
        double dirY = ey - sy;
        double dirZ = ez - sz;

        int vx = floor(sx);
        int vy = floor(sy);
        int vz = floor(sz);

        int stepX = dirX > 0.0D ? 1 : (dirX < 0.0D ? -1 : 0);
        int stepY = dirY > 0.0D ? 1 : (dirY < 0.0D ? -1 : 0);
        int stepZ = dirZ > 0.0D ? 1 : (dirZ < 0.0D ? -1 : 0);

        double deltaX = stepX != 0 ? Math.abs(1.0D / dirX) : Double.POSITIVE_INFINITY;
        double deltaY = stepY != 0 ? Math.abs(1.0D / dirY) : Double.POSITIVE_INFINITY;
        double deltaZ = stepZ != 0 ? Math.abs(1.0D / dirZ) : Double.POSITIVE_INFINITY;

        double nextX;
        if (stepX > 0) {
            nextX = (vx + 1.0D - sx) * deltaX;
        } else if (stepX < 0) {
            nextX = (sx - vx) * deltaX;
        } else {
            nextX = Double.POSITIVE_INFINITY;
        }

        double nextY;
        if (stepY > 0) {
            nextY = (vy + 1.0D - sy) * deltaY;
        } else if (stepY < 0) {
            nextY = (sy - vy) * deltaY;
        } else {
            nextY = Double.POSITIVE_INFINITY;
        }

        double nextZ;
        if (stepZ > 0) {
            nextZ = (vz + 1.0D - sz) * deltaZ;
        } else if (stepZ < 0) {
            nextZ = (sz - vz) * deltaZ;
        } else {
            nextZ = Double.POSITIVE_INFINITY;
        }

        for (int step = 0; step < MAX_STEPS; step++) {
            double t;
            if (nextX <= nextY) {
                if (nextX <= nextZ) {
                    t = nextX;
                    if (t > 1.0D) {
                        return true;
                    }
                    vx += stepX;
                    nextX += deltaX;
                } else {
                    t = nextZ;
                    if (t > 1.0D) {
                        return true;
                    }
                    vz += stepZ;
                    nextZ += deltaZ;
                }
            } else {
                if (nextY <= nextZ) {
                    t = nextY;
                    if (t > 1.0D) {
                        return true;
                    }
                    vy += stepY;
                    nextY += deltaY;
                } else {
                    t = nextZ;
                    if (t > 1.0D) {
                        return true;
                    }
                    vz += stepZ;
                    nextZ += deltaZ;
                }
            }

            if (vx >= tMinX && vx <= tMaxX && vy >= tMinY && vy <= tMaxY && vz >= tMinZ && vz <= tMaxZ) {
                return true;
            }
            if (vy >= 0 && vy <= 255 && lookup.isOpaque(vx, vy, vz)) {
                return false;
            }
        }
        return true;
    }

    private static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }
}
