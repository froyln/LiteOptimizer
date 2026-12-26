package dev.froyln.liteoptimizer.world.worldgen;

/**
 * Pure-Java scalar-inlined replacement for vanilla 1.12.2
 * {@code NoiseGeneratorImproved.populateNoiseArray}.
 * Preserves exact IEEE-754 evaluation order for bit-for-bit parity in both 2D and 3D modes.
 */
public final class FastNoiseHelper {
    private static final double[] GRAD_X = {
        1.0D, -1.0D, 1.0D, -1.0D, 1.0D, -1.0D, 1.0D, -1.0D,
        0.0D, 0.0D, 0.0D, 0.0D, 1.0D, 0.0D, -1.0D, 0.0D
    };
    private static final double[] GRAD_Y = {
        1.0D, 1.0D, -1.0D, -1.0D, 0.0D, 0.0D, 0.0D, 0.0D,
        1.0D, -1.0D, 1.0D, -1.0D, 1.0D, -1.0D, 1.0D, -1.0D
    };
    private static final double[] GRAD_Z = {
        0.0D, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, -1.0D, -1.0D,
        1.0D, 1.0D, -1.0D, -1.0D, 0.0D, 1.0D, 0.0D, -1.0D
    };
    private static final double[] GRAD_2X = {
        1.0D, -1.0D, 1.0D, -1.0D, 1.0D, -1.0D, 1.0D, -1.0D,
        0.0D, 0.0D, 0.0D, 0.0D, 1.0D, 0.0D, -1.0D, 0.0D
    };
    private static final double[] GRAD_2Z = {
        0.0D, 0.0D, 0.0D, 0.0D, 1.0D, 1.0D, -1.0D, -1.0D,
        1.0D, 1.0D, -1.0D, -1.0D, 0.0D, 1.0D, 0.0D, -1.0D
    };

    private FastNoiseHelper() {
    }

    public static void populateNoiseArray(
            int[] perm,
            double xCoord,
            double yCoord,
            double zCoord,
            double[] noiseArray,
            double xOffset,
            double yOffset,
            double zOffset,
            int xSize,
            int ySize,
            int zSize,
            double xScale,
            double yScale,
            double zScale,
            double noiseScale) {
        double[] gx = GRAD_X;
        double[] gy = GRAD_Y;
        double[] gz = GRAD_Z;
        double invScale = 1.0D / noiseScale;

        if (ySize == 1) {
            double[] g2x = GRAD_2X;
            double[] g2z = GRAD_2Z;
            int outIdx = 0;
            for (int ix = 0; ix < xSize; ix++) {
                double dx = xOffset + (double) ix * xScale + xCoord;
                int fx = (int) dx;
                if (dx < (double) fx) {
                    fx--;
                }
                int px = fx & 255;
                dx -= (double) fx;
                double fadeX = dx * dx * dx * (dx * (dx * 6.0D - 15.0D) + 10.0D);
                double dx1 = dx - 1.0D;
                int pX0 = perm[px];
                int pX1 = perm[px + 1];

                for (int iz = 0; iz < zSize; iz++) {
                    double dz = zOffset + (double) iz * zScale + zCoord;
                    int fz = (int) dz;
                    if (dz < (double) fz) {
                        fz--;
                    }
                    int pz = fz & 255;
                    dz -= (double) fz;
                    double fadeZ = dz * dz * dz * (dz * (dz * 6.0D - 15.0D) + 10.0D);
                    double dz1 = dz - 1.0D;

                    int p00 = perm[pX0] + pz;
                    int p10 = perm[pX1] + pz;

                    int h00 = perm[p00] & 15;
                    int h10 = perm[p10] & 15;
                    int h01 = perm[p00 + 1] & 15;
                    int h11 = perm[p10 + 1] & 15;

                    double g00 = g2x[h00] * dx + g2z[h00] * dz;
                    double g10 = gx[h10] * dx1 + gy[h10] * 0.0D + gz[h10] * dz;
                    double n0 = g00 + fadeX * (g10 - g00);

                    double g01 = gx[h01] * dx + gy[h01] * 0.0D + gz[h01] * dz1;
                    double g11 = gx[h11] * dx1 + gy[h11] * 0.0D + gz[h11] * dz1;
                    double n1 = g01 + fadeX * (g11 - g01);

                    double val = n0 + fadeZ * (n1 - n0);
                    noiseArray[outIdx++] += val * invScale;
                }
            }
            return;
        }

        int outIdx = 0;
        int lastY = -1;
        double n0 = 0.0D;
        double n1 = 0.0D;
        double n2 = 0.0D;
        double n3 = 0.0D;

        for (int ix = 0; ix < xSize; ix++) {
            double dx = xOffset + (double) ix * xScale + xCoord;
            int fx = (int) dx;
            if (dx < (double) fx) {
                fx--;
            }
            int px = fx & 255;
            dx -= (double) fx;
            double fadeX = dx * dx * dx * (dx * (dx * 6.0D - 15.0D) + 10.0D);
            double dx1 = dx - 1.0D;
            int pX0 = perm[px];
            int pX1 = perm[px + 1];

            for (int iz = 0; iz < zSize; iz++) {
                double dz = zOffset + (double) iz * zScale + zCoord;
                int fz = (int) dz;
                if (dz < (double) fz) {
                    fz--;
                }
                int pz = fz & 255;
                dz -= (double) fz;
                double fadeZ = dz * dz * dz * (dz * (dz * 6.0D - 15.0D) + 10.0D);
                double dz1 = dz - 1.0D;

                for (int iy = 0; iy < ySize; iy++) {
                    double dy = yOffset + (double) iy * yScale + yCoord;
                    int fy = (int) dy;
                    if (dy < (double) fy) {
                        fy--;
                    }
                    int py = fy & 255;
                    dy -= (double) fy;
                    double fadeY = dy * dy * dy * (dy * (dy * 6.0D - 15.0D) + 10.0D);

                    if (iy == 0 || py != lastY) {
                        lastY = py;
                        double dy1 = dy - 1.0D;

                        int p0 = pX0 + py;
                        int p00 = perm[p0] + pz;
                        int p01 = perm[p0 + 1] + pz;
                        int p1 = pX1 + py;
                        int p10 = perm[p1] + pz;
                        int p11 = perm[p1 + 1] + pz;

                        int h000 = perm[p00] & 15;
                        int h100 = perm[p10] & 15;
                        int h010 = perm[p01] & 15;
                        int h110 = perm[p11] & 15;
                        int h001 = perm[p00 + 1] & 15;
                        int h101 = perm[p10 + 1] & 15;
                        int h011 = perm[p01 + 1] & 15;
                        int h111 = perm[p11 + 1] & 15;

                        double a0 = gx[h000] * dx + gy[h000] * dy + gz[h000] * dz;
                        double b0 = gx[h100] * dx1 + gy[h100] * dy + gz[h100] * dz;
                        n0 = a0 + fadeX * (b0 - a0);

                        double a1 = gx[h010] * dx + gy[h010] * dy1 + gz[h010] * dz;
                        double b1 = gx[h110] * dx1 + gy[h110] * dy1 + gz[h110] * dz;
                        n1 = a1 + fadeX * (b1 - a1);

                        double a2 = gx[h001] * dx + gy[h001] * dy + gz[h001] * dz1;
                        double b2 = gx[h101] * dx1 + gy[h101] * dy + gz[h101] * dz1;
                        n2 = a2 + fadeX * (b2 - a2);

                        double a3 = gx[h011] * dx + gy[h011] * dy1 + gz[h011] * dz1;
                        double b3 = gx[h111] * dx1 + gy[h111] * dy1 + gz[h111] * dz1;
                        n3 = a3 + fadeX * (b3 - a3);
                    }

                    double y0 = n0 + fadeY * (n1 - n0);
                    double y1 = n2 + fadeY * (n3 - n2);
                    double val = y0 + fadeZ * (y1 - y0);
                    noiseArray[outIdx++] += val * invScale;
                }
            }
        }
    }
}
