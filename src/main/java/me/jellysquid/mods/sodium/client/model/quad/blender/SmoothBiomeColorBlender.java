package me.jellysquid.mods.sodium.client.model.quad.blender;

import me.jellysquid.mods.sodium.client.model.quad.ModelQuadView;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFlags;
import me.jellysquid.mods.sodium.client.util.color.ColorABGR;
import me.jellysquid.mods.sodium.client.util.color.ColorARGB;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.color.IBlockColor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.IBlockAccess;

public class SmoothBiomeColorBlender implements BiomeColorBlender {
    private final int[] cachedRet = new int[4];

    private final BlockPos.MutableBlockPos mpos = new BlockPos.MutableBlockPos();

    @Override
    public int[] getColors(IBlockColor colorizer, IBlockAccess world, IBlockState state, BlockPos origin,
                           ModelQuadView quad) {
        final int[] colors = this.cachedRet;

        int flags = quad.getFlags();
        boolean aligned = (flags & (ModelQuadFlags.IS_ALIGNED | ModelQuadFlags.IS_PARTIAL)) == ModelQuadFlags.IS_ALIGNED;

        for (int i = 0; i < 4; i++) {
            // If the vertex is aligned to the block grid, we do not need to interpolate
            if (aligned) {
                colors[i] = this.getVertexColor(colorizer, world, state, origin, quad, i);
            } else {
                colors[i] = this.getInterpolatedVertexColor(colorizer, world, state, origin, quad, i);
            }
        }

        return colors;
    }

    private int getVertexColor(IBlockColor colorizer, IBlockAccess world, IBlockState state, BlockPos origin,
                               ModelQuadView quad, int vertexIdx) {
        final int x = origin.getX() + MathHelper.floor(quad.getX(vertexIdx));
        final int z = origin.getZ() + MathHelper.floor(quad.getZ(vertexIdx));

        final int color = this.getBlockColor(colorizer, world, state, origin, x, z, quad.getColorIndex());

        return ColorARGB.toABGR(color);
    }

    private int getBlockColor(IBlockColor colorizer, IBlockAccess world, IBlockState state, BlockPos origin,
                              int x, int z, int colorIdx) {
        return colorizer.colorMultiplier(state, world, this.mpos.setPos(x, origin.getY(), z), colorIdx);
    }

    private int getInterpolatedVertexColor(IBlockColor colorizer, IBlockAccess world, IBlockState state,
                                           BlockPos origin, ModelQuadView quad, int vertexIdx) {
        final float x = quad.getX(vertexIdx);
        final float z = quad.getZ(vertexIdx);

        final int intX = MathHelper.floor(x);
        final int intZ = MathHelper.floor(z);

        // Integer component of position vector
        final int originX = origin.getX() + intX;
        final int originZ = origin.getZ() + intZ;

        // Fraction component of position vector
        final float fracX = x - intX;
        final float fracZ = z - intZ;
        final int colorIdx = quad.getColorIndex();

        if (fracX == 0.0F && fracZ == 0.0F) {
            return ColorARGB.toABGR(this.getBlockColor(colorizer, world, state, origin, originX, originZ, colorIdx));
        }
        if (fracX == 0.0F) {
            final int c1 = this.getBlockColor(colorizer, world, state, origin, originX, originZ, colorIdx);
            final int c2 = this.getBlockColor(colorizer, world, state, origin, originX, originZ + 1, colorIdx);
            if (c1 == c2) {
                return ColorARGB.toABGR(c1);
            }
            return lerpRgbToAbgr(c1, c2, Math.round(fracZ * 256.0F));
        }
        if (fracZ == 0.0F) {
            final int c1 = this.getBlockColor(colorizer, world, state, origin, originX, originZ, colorIdx);
            final int c3 = this.getBlockColor(colorizer, world, state, origin, originX + 1, originZ, colorIdx);
            if (c1 == c3) {
                return ColorARGB.toABGR(c1);
            }
            return lerpRgbToAbgr(c1, c3, Math.round(fracX * 256.0F));
        }

        // Retrieve the color values for each neighbor
        final int c1 = this.getBlockColor(colorizer, world, state, origin, originX, originZ, colorIdx);
        final int c2 = this.getBlockColor(colorizer, world, state, origin, originX, originZ + 1, colorIdx);
        final int c3 = this.getBlockColor(colorizer, world, state, origin, originX + 1, originZ, colorIdx);
        final int c4 = this.getBlockColor(colorizer, world, state, origin, originX + 1, originZ + 1, colorIdx);

        // All the colors are the same, so the results of interpolation will be useless.
        if (c1 == c2 && c2 == c3 && c3 == c4) {
            return ColorARGB.toABGR(c1);
        }

        final int fx = Math.round(fracX * 256.0F);
        final int fz = Math.round(fracZ * 256.0F);
        final int r = bilerpChannel(ColorARGB.unpackRed(c1), ColorARGB.unpackRed(c2), ColorARGB.unpackRed(c3), ColorARGB.unpackRed(c4), fx, fz);
        final int g = bilerpChannel(ColorARGB.unpackGreen(c1), ColorARGB.unpackGreen(c2), ColorARGB.unpackGreen(c3), ColorARGB.unpackGreen(c4), fx, fz);
        final int b = bilerpChannel(ColorARGB.unpackBlue(c1), ColorARGB.unpackBlue(c2), ColorARGB.unpackBlue(c3), ColorARGB.unpackBlue(c4), fx, fz);
        return ColorABGR.pack(r, g, b, 0xFF);
    }

    private static int lerpRgbToAbgr(int c1, int c2, int f) {
        int r = clampByte(((ColorARGB.unpackRed(c1) << 8) + (ColorARGB.unpackRed(c2) - ColorARGB.unpackRed(c1)) * f + 128) >> 8);
        int g = clampByte(((ColorARGB.unpackGreen(c1) << 8) + (ColorARGB.unpackGreen(c2) - ColorARGB.unpackGreen(c1)) * f + 128) >> 8);
        int b = clampByte(((ColorARGB.unpackBlue(c1) << 8) + (ColorARGB.unpackBlue(c2) - ColorARGB.unpackBlue(c1)) * f + 128) >> 8);
        return ColorABGR.pack(r, g, b, 0xFF);
    }

    private static int bilerpChannel(int c1, int c2, int c3, int c4, int fx, int fz) {
        int r1 = (c1 << 8) + (c2 - c1) * fz;
        int r2 = (c3 << 8) + (c4 - c3) * fz;
        return clampByte((r1 + (((r2 - r1) * fx) >> 8) + 128) >> 8);
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}