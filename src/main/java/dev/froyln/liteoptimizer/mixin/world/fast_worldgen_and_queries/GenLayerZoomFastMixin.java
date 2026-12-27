package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import net.minecraft.world.gen.layer.GenLayer;
import net.minecraft.world.gen.layer.GenLayerZoom;
import net.minecraft.world.gen.layer.IntCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;

/**
 * Allocation-free bit-identical {@code GenLayerZoom.getInts} eliminating the three {@code new int[]}
 * varargs allocations vanilla makes for every 2×2 parent cell.
 */
@Mixin(GenLayerZoom.class)
public abstract class GenLayerZoomFastMixin extends GenLayer {
    public GenLayerZoomFastMixin(long seed) {
        super(seed);
    }

    /**
     * @author LiteOptimizer
     * @reason Keep the int[] return type on Mixin 0.7.5, which omits the cancellation cast (#108).
     */
    @Overwrite
    public int[] getInts(int areaX, int areaY, int areaWidth, int areaHeight) {
        boolean standard = ((Object) this).getClass() == GenLayerZoom.class;
        int px = areaX >> 1;
        int pz = areaY >> 1;
        int pw = (areaWidth >> 1) + 2;
        int ph = (areaHeight >> 1) + 2;
        int[] parentVals = this.parent.getInts(px, pz, pw, ph);
        int zw = (pw - 1) << 1;
        int zh = (ph - 1) << 1;
        int[] zoomed = IntCache.getIntCache(zw * zh);

        for (int z = 0; z < ph - 1; z++) {
            int dstIdx = (z << 1) * zw;
            int row0 = z * pw;
            int row1 = row0 + pw;
            int a = parentVals[row0];
            int b = parentVals[row1];
            for (int x = 0; x < pw - 1; x++) {
                this.initChunkSeed((long) ((x + px) << 1), (long) ((z + pz) << 1));
                int c = parentVals[row0 + x + 1];
                int d = parentVals[row1 + x + 1];
                zoomed[dstIdx] = a;
                zoomed[dstIdx + zw] = standard ? (this.nextInt(2) == 0 ? a : b) : this.selectRandom(a, b);
                dstIdx++;
                zoomed[dstIdx] = standard ? (this.nextInt(2) == 0 ? a : c) : this.selectRandom(a, c);
                int mode;
                if (!standard) mode = this.selectModeOrRandom(a, c, b, d);
                else if (c == b && b == d) mode = c;
                else if (a == c && a == b) mode = a;
                else if (a == c && a == d) mode = a;
                else if (a == b && a == d) mode = a;
                else if (a == c && b != d) mode = a;
                else if (a == b && c != d) mode = a;
                else if (a == d && c != b) mode = a;
                else if (c == b && a != d) mode = c;
                else if (c == d && a != b) mode = c;
                else if (b == d && a != c) mode = b;
                else {
                    int r = this.nextInt(4);
                    mode = r == 0 ? a : (r == 1 ? c : (r == 2 ? b : d));
                }
                zoomed[dstIdx + zw] = mode;
                dstIdx++;
                a = c;
                b = d;
            }
        }

        int[] out = IntCache.getIntCache(areaWidth * areaHeight);
        int xOff = areaX & 1;
        int zOff = areaY & 1;
        for (int z = 0; z < areaHeight; z++) {
            System.arraycopy(zoomed, (z + zOff) * zw + xOff, out, z * areaWidth, areaWidth);
        }
        return out;
    }
}
