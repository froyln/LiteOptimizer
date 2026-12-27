package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import net.minecraft.world.gen.layer.GenLayer;
import net.minecraft.world.gen.layer.GenLayerVoronoiZoom;
import net.minecraft.world.gen.layer.IntCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Bit-identical {@code GenLayerVoronoiZoom.getInts} hoisting per-cell corner offsets and
 * squaring terms outside the 4×4 pixel loop so redundant double math executes once per cell.
 */
@Mixin(GenLayerVoronoiZoom.class)
public abstract class GenLayerVoronoiZoomFastMixin extends GenLayer {
    public GenLayerVoronoiZoomFastMixin(long seed) {
        super(seed);
    }

    @Inject(method = "getInts", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastVoronoiZoom(int areaX, int areaY, int areaWidth, int areaHeight, CallbackInfoReturnable<int[]> cir) {
        int sx = areaX - 2;
        int sz = areaY - 2;
        int px = sx >> 2;
        int pz = sz >> 2;
        int pw = (areaWidth >> 2) + 2;
        int ph = (areaHeight >> 2) + 2;
        int[] parentVals = this.parent.getInts(px, pz, pw, ph);
        int zw = (pw - 1) << 2;
        int zh = (ph - 1) << 2;
        int[] outFull = IntCache.getIntCache(zw * zh);

        for (int z = 0; z < ph - 1; z++) {
            int row0 = z * pw;
            int row1 = row0 + pw;
            int c00 = parentVals[row0];
            int c01 = parentVals[row1];
            int baseZ = (z << 2) * zw;
            long worldZ0 = (long) ((z + pz) << 2);
            long worldZ1 = (long) ((z + pz + 1) << 2);

            for (int x = 0; x < pw - 1; x++) {
                long worldX0 = (long) ((x + px) << 2);
                long worldX1 = (long) ((x + px + 1) << 2);

                this.initChunkSeed(worldX0, worldZ0);
                double x0 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D;
                double z0 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D;

                this.initChunkSeed(worldX1, worldZ0);
                double x1 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D + 4.0D;
                double z1 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D;

                this.initChunkSeed(worldX0, worldZ1);
                double x2 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D;
                double z2 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D + 4.0D;

                this.initChunkSeed(worldX1, worldZ1);
                double x3 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D + 4.0D;
                double z3 = ((double) this.nextInt(1024) / 1024.0D - 0.5D) * 3.6D + 4.0D;

                int c10 = parentVals[row0 + x + 1] & 255;
                int c11 = parentVals[row1 + x + 1] & 255;
                int cellX = x << 2;

                for (int dz = 0; dz < 4; dz++) {
                    double dzd = (double) dz;
                    double dz0 = dzd - z0; double dz0Sq = dz0 * dz0;
                    double dz1 = dzd - z1; double dz1Sq = dz1 * dz1;
                    double dz2 = dzd - z2; double dz2Sq = dz2 * dz2;
                    double dz3 = dzd - z3; double dz3Sq = dz3 * dz3;
                    int dst = baseZ + dz * zw + cellX;

                    for (int dx = 0; dx < 4; dx++) {
                        double dxd = (double) dx;
                        double dx0 = dxd - x0; double dist0 = dz0Sq + dx0 * dx0;
                        double dx1 = dxd - x1; double dist1 = dz1Sq + dx1 * dx1;
                        double dx2 = dxd - x2; double dist2 = dz2Sq + dx2 * dx2;
                        double dx3 = dxd - x3; double dist3 = dz3Sq + dx3 * dx3;

                        if (dist0 < dist1 && dist0 < dist2 && dist0 < dist3) {
                            outFull[dst++] = c00;
                        } else if (dist1 < dist0 && dist1 < dist2 && dist1 < dist3) {
                            outFull[dst++] = c10;
                        } else if (dist2 < dist0 && dist2 < dist1 && dist2 < dist3) {
                            outFull[dst++] = c01;
                        } else {
                            outFull[dst++] = c11;
                        }
                    }
                }
                c00 = c10;
                c01 = c11;
            }
        }

        int[] out = IntCache.getIntCache(areaWidth * areaHeight);
        int xOff = sx & 3;
        int zOff = sz & 3;
        for (int z = 0; z < areaHeight; z++) {
            System.arraycopy(outFull, (z + zOff) * zw + xOff, out, z * areaWidth, areaWidth);
        }
        cir.setReturnValue(out);
    }
}
