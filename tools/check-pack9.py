#!/usr/bin/env python3
"""Verify Pack 9:
- StarlightCore brute-force fixed-point parity (torches, dual torches, walls, translucents,
  opaque emitters, skylight open/close, overhangs, 3x3 chunk borders, Nether, hasNonDefaultLight)
- FastWeatherRenderer column classification and max-2-batch count
- FastNoiseHelper bit-for-bit IEEE-754 parity vs vanilla NoiseGeneratorImproved in deobfed.jar
- FastLiquidFlow exhaustive parity vs vanilla DFS + strictly fewer grid probes
- Wiring invariants (73/73 Option entries defaulting true, mixins, UI, 3 locales, mod-newlight guard,
  zero inner classes inside @Mixin sources)
"""

import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
RESOURCES = ROOT / 'src/main/resources'
DEOBFED_JAR = ROOT / 'build/tmp/deobfMcMCP/deobfed.jar'

STUBS = {
    'org.lwjgl.opengl.GL11': '''
        package org.lwjgl.opengl;
        public final class GL11 { public static final int GL_QUADS = 7; }
    ''',
    'net.minecraft.client.Minecraft': '''
        package net.minecraft.client;
        import net.minecraft.client.multiplayer.WorldClient;
        import net.minecraft.client.renderer.texture.TextureManager;
        import net.minecraft.client.settings.GameSettings;
        import net.minecraft.entity.Entity;
        public class Minecraft {
            public WorldClient world;
            public GameSettings gameSettings;
            public Entity getRenderViewEntity() { return null; }
            public TextureManager getTextureManager() { return null; }
        }
    ''',
    'net.minecraft.client.multiplayer.WorldClient': '''
        package net.minecraft.client.multiplayer;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.biome.BiomeProvider;
        import net.minecraft.world.chunk.IChunkProvider;
        public class WorldClient {
            public BiomeProvider getBiomeProvider() { return null; }
            public IChunkProvider getChunkProvider() { return null; }
            public int getCombinedLight(BlockPos p, int m) { return 0; }
        }
    ''',
    'net.minecraft.world.chunk.IChunkProvider': '''
        package net.minecraft.world.chunk;
        public interface IChunkProvider {
            Chunk getLoadedChunk(int x, int z);
        }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        package net.minecraft.world.chunk;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.biome.Biome;
        import net.minecraft.world.biome.BiomeProvider;
        public class Chunk {
            public Biome getBiome(BlockPos p, BiomeProvider bp) { return null; }
            public BlockPos getPrecipitationHeight(BlockPos p) { return p; }
        }
    ''',
    'net.minecraft.world.biome.Biome': '''
        package net.minecraft.world.biome;
        import net.minecraft.util.math.BlockPos;
        public class Biome {
            public boolean canRain() { return true; }
            public boolean getEnableSnow() { return false; }
            public float getTemperature(BlockPos p) { return 0.5f; }
        }
    ''',
    'net.minecraft.world.biome.BiomeProvider': '''
        package net.minecraft.world.biome;
        public class BiomeProvider {
            public float getTemperatureAtHeight(float t, int h) { return t; }
        }
    ''',
    'net.minecraft.client.settings.GameSettings': '''
        package net.minecraft.client.settings;
        public class GameSettings { public boolean fancyGraphics; }
    ''',
    'net.minecraft.client.renderer.GlStateManager': '''
        package net.minecraft.client.renderer;
        public final class GlStateManager {
            public enum SourceFactor { SRC_ALPHA, ONE }
            public enum DestFactor { ONE_MINUS_SRC_ALPHA, ZERO }
            public static void disableCull() {}
            public static void enableCull() {}
            public static void glNormal3f(float x, float y, float z) {}
            public static void enableBlend() {}
            public static void disableBlend() {}
            public static void tryBlendFuncSeparate(SourceFactor a, DestFactor b, SourceFactor c, DestFactor d) {}
            public static void alphaFunc(int f, float r) {}
            public static void color(float r, float g, float b, float a) {}
        }
    ''',
    'net.minecraft.client.renderer.vertex.VertexFormat': '''
        package net.minecraft.client.renderer.vertex;
        public class VertexFormat {}
    ''',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': '''
        package net.minecraft.client.renderer.vertex;
        public final class DefaultVertexFormats {
            public static final VertexFormat PARTICLE_POSITION_TEX_COLOR_LMAP = new VertexFormat();
        }
    ''',
    'net.minecraft.client.renderer.BufferBuilder': '''
        package net.minecraft.client.renderer;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        public class BufferBuilder {
            public void setTranslation(double x, double y, double z) {}
            public void begin(int mode, VertexFormat fmt) {}
            public BufferBuilder pos(double x, double y, double z) { return this; }
            public BufferBuilder tex(double u, double v) { return this; }
            public BufferBuilder color(float r, float g, float b, float a) { return this; }
            public BufferBuilder lightmap(int s, int b) { return this; }
            public void endVertex() {}
        }
    ''',
    'net.minecraft.client.renderer.Tessellator': '''
        package net.minecraft.client.renderer;
        public class Tessellator {
            private static final Tessellator INST = new Tessellator();
            private final BufferBuilder buf = new BufferBuilder();
            public static Tessellator getInstance() { return INST; }
            public BufferBuilder getBuffer() { return buf; }
            public void draw() {}
        }
    ''',
    'net.minecraft.client.renderer.texture.TextureManager': '''
        package net.minecraft.client.renderer.texture;
        import net.minecraft.util.ResourceLocation;
        public class TextureManager { public void bindTexture(ResourceLocation rl) {} }
    ''',
    'net.minecraft.entity.Entity': '''
        package net.minecraft.entity;
        public class Entity {
            public double posX, posY, posZ, lastTickPosX, lastTickPosY, lastTickPosZ;
        }
    ''',
    'net.minecraft.util.ResourceLocation': '''
        package net.minecraft.util;
        public class ResourceLocation { public ResourceLocation(String s) {} }
    ''',
    'net.minecraft.util.math.MathHelper': '''
        package net.minecraft.util.math;
        public final class MathHelper {
            public static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; }
            public static float sqrt(double v) { return (float) Math.sqrt(v); }
        }
    ''',
    'net.minecraft.util.math.BlockPos': '''
        package net.minecraft.util.math;
        public class BlockPos {
            public int x, y, z;
            public BlockPos() {}
            public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
            public static class MutableBlockPos extends BlockPos {
                public MutableBlockPos setPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; return this; }
            }
            public static class PooledMutableBlockPos extends MutableBlockPos {
                public static PooledMutableBlockPos retain() { return new PooledMutableBlockPos(); }
                public void release() {}
            }
        }
    ''',
    'net.minecraft.util.EnumFacing': '''
        package net.minecraft.util;
        public enum EnumFacing { NORTH, EAST, SOUTH, WEST, UP, DOWN; }
    ''',
    'net.minecraft.block.Block': '''
        package net.minecraft.block;
        import net.minecraft.block.material.Material;
        import net.minecraft.block.state.IBlockState;
        public class Block {
            public Material material;
            public IBlockState getDefaultState() { return null; }
        }
    ''',
    'net.minecraft.block.BlockDoor': '''
        package net.minecraft.block;
        public class BlockDoor extends Block {}
    ''',
    'net.minecraft.block.properties.IProperty': '''
        package net.minecraft.block.properties;
        public interface IProperty<T extends Comparable<T>> {}
    ''',
    'net.minecraft.block.properties.PropertyInteger': '''
        package net.minecraft.block.properties;
        public class PropertyInteger implements IProperty<Integer> {}
    ''',
    'net.minecraft.block.BlockLiquid': '''
        package net.minecraft.block;
        import net.minecraft.block.properties.PropertyInteger;
        public class BlockLiquid extends Block {
            public static final PropertyInteger LEVEL = new PropertyInteger();
        }
    ''',
    'net.minecraft.block.material.Material': '''
        package net.minecraft.block.material;
        public class Material {
            public static final Material LAVA = new Material();
            public static final Material PORTAL = new Material();
            public static final Material STRUCTURE_VOID = new Material();
            public boolean blocksMovement() { return false; }
        }
    ''',
    'net.minecraft.block.state.IBlockState': '''
        package net.minecraft.block.state;
        import net.minecraft.block.Block;
        import net.minecraft.block.material.Material;
        import net.minecraft.block.properties.IProperty;
        public interface IBlockState {
            Block getBlock();
            Material getMaterial();
            <T extends Comparable<T>> T getValue(IProperty<T> p);
        }
    ''',
    'net.minecraft.init.Blocks': '''
        package net.minecraft.init;
        import net.minecraft.block.Block;
        public final class Blocks {
            public static final Block STANDING_SIGN = new Block();
            public static final Block LADDER = new Block();
            public static final Block REEDS = new Block();
        }
    ''',
    'net.minecraft.world.WorldProvider': '''
        package net.minecraft.world;
        public class WorldProvider { public boolean doesWaterVaporize() { return false; } }
    ''',
    'net.minecraft.world.World': '''
        package net.minecraft.world;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.math.BlockPos;
        public class World {
            public WorldProvider provider = new WorldProvider();
            public IBlockState getBlockState(BlockPos p) { return null; }
        }
    ''',
}

HARNESS = r'''
import dev.froyln.liteoptimizer.render.FastWeatherRenderer;
import dev.froyln.liteoptimizer.world.starlight.StarlightCore;
import dev.froyln.liteoptimizer.world.worldgen.FastLiquidFlow;
import dev.froyln.liteoptimizer.world.worldgen.FastNoiseHelper;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.Random;
import net.minecraft.world.gen.NoiseGeneratorImproved;

public final class Pack9Check {
    private static final int[] DX = {-1, 1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, -1, 1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, -1, 1};

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    static final class TestGrid implements StarlightCore.LightGrid {
        final int yMin, yMax;
        final int xMin, xMax, zMin, zMax;
        final boolean hasSky;
        final int[][][] opacity = new int[80][64][80]; // mapped to y in [0..63]
        final int[][][] emission = new int[80][64][80];
        final int[][][] light = new int[80][64][80];
        final int[][] heightMap = new int[80][80];
        final boolean[][] loaded = new boolean[5][5];

        TestGrid(boolean hasSky) {
            this.hasSky = hasSky;
            this.xMin = 16; this.xMax = 63;
            this.zMin = 16; this.zMax = 63;
            this.yMin = 0; this.yMax = 63;
            for (int cx = 0; cx < 5; cx++) Arrays.fill(loaded[cx], true);
            recomputeHeightMap();
        }

        void setBlock(int x, int y, int z, int op, int em) {
            opacity[x][y][z] = op;
            emission[x][y][z] = em;
            recomputeHeightMapCol(x, z);
        }

        void recomputeHeightMap() {
            for (int x = 0; x < 80; x++)
                for (int z = 0; z < 80; z++)
                    recomputeHeightMapCol(x, z);
        }

        void recomputeHeightMapCol(int x, int z) {
            int h = 0;
            for (int y = 63; y >= 0; y--) {
                if (opacity[x][y][z] != 0) { h = y + 1; break; }
            }
            heightMap[x][z] = h;
        }

        void fillVanillaSky() {
            for (int x = 0; x < 80; x++) {
                for (int z = 0; z < 80; z++) {
                    Arrays.fill(light[x][z], 0); // wrong layout helper below
                }
            }
            for (int x = 0; x < 80; x++) {
                for (int y = 0; y < 64; y++) {
                    for (int z = 0; z < 80; z++) {
                        light[x][y][z] = (hasSky && y >= heightMap[x][z]) ? 15 : 0;
                    }
                }
            }
        }

        void clearLight() {
            for (int x = 0; x < 80; x++)
                for (int y = 0; y < 64; y++)
                    Arrays.fill(light[x][y], 0);
        }

        int[][][] solveBruteForce(boolean sky) {
            int[][][] exp = new int[80][64][80];
            for (int x = 0; x < 80; x++)
                for (int y = 0; y < 64; y++)
                    for (int z = 0; z < 80; z++)
                        exp[x][y][z] = isLoaded(x, z) ? getBaseLight(x, y, z, sky) : 0;

            boolean changed = true;
            while (changed) {
                changed = false;
                for (int x = 0; x < 80; x++) {
                    for (int y = 0; y < 64; y++) {
                        for (int z = 0; z < 80; z++) {
                            if (!isLoaded(x, z)) continue;
                            int atten = getEffectiveOpacity(x, y, z);
                            if (atten >= 15) continue;
                            int best = exp[x][y][z];
                            for (int d = 0; d < 6; d++) {
                                int nx = x + DX[d], ny = y + DY[d], nz = z + DZ[d];
                                if (nx < 0 || nx >= 80 || ny < 0 || ny >= 64 || nz < 0 || nz >= 80) continue;
                                if (!isLoaded(nx, nz)) continue;
                                int cand = exp[nx][ny][nz] - atten;
                                if (cand > best) best = cand;
                            }
                            if (best > exp[x][y][z]) {
                                exp[x][y][z] = best;
                                changed = true;
                            }
                        }
                    }
                }
            }
            return exp;
        }

        void assertMatches(String label, boolean sky) {
            int[][][] expected = solveBruteForce(sky);
            for (int x = 0; x < 80; x++) {
                for (int y = 0; y < 64; y++) {
                    for (int z = 0; z < 80; z++) {
                        if (!isLoaded(x, z)) continue;
                        int got = light[x][y][z];
                        int exp = expected[x][y][z];
                        if (got != exp) {
                            throw new AssertionError(label + " mismatch at (" + x + "," + y + "," + z + ") got=" + got + " exp=" + exp);
                        }
                    }
                }
            }
        }

        @Override public boolean isLoaded(int gx, int gz) { return loaded[gx >> 4][gz >> 4]; }
        @Override public int getLight(int gx, int y, int gz) { return y >= 64 ? (hasSky ? 15 : 0) : light[gx][y][gz]; }
        @Override public void setLight(int gx, int y, int gz, int v) { if (y < 64) light[gx][y][gz] = v; }
        @Override public int getEffectiveOpacity(int gx, int y, int gz) {
            if (y >= 64) return 15;
            int op = opacity[gx][y][gz];
            if (op >= 15 && emission[gx][y][gz] > 0) return 1;
            return op < 1 ? 1 : op;
        }
        @Override public int getBaseLight(int gx, int y, int gz, boolean sky) {
            if (y >= 64) return 0;
            if (sky) return (hasSky && y >= heightMap[gx][gz]) ? 15 : 0;
            return emission[gx][y][gz];
        }
    }

    private static void testStarlight() {
        StarlightCore core = new StarlightCore();

        // 1. Single torch place & break across chunk border (x=31/32, z=31/32)
        TestGrid g = new TestGrid(true);
        g.setBlock(31, 10, 31, 0, 14);
        core.queueSeed(31, 10, 31);
        core.propagate(g, false);
        g.assertMatches("single torch place", false);

        g.setBlock(31, 10, 31, 0, 0);
        core.queueSeed(31, 10, 31);
        core.propagate(g, false);
        g.assertMatches("single torch break", false);

        // 2. Dual overlapping torches: break one, other restores shared aura
        g.setBlock(30, 10, 30, 0, 14);
        core.queueSeed(30, 10, 30);
        g.setBlock(34, 10, 30, 0, 14);
        core.queueSeed(34, 10, 30);
        core.propagate(g, false);
        g.assertMatches("dual torches place", false);

        g.setBlock(30, 10, 30, 0, 0);
        core.queueSeed(30, 10, 30);
        core.propagate(g, false);
        g.assertMatches("dual torches break one", false);

        // 3. Wall place & wall break + translucent water/leaves + opaque emitter glowstone
        for (int y = 5; y <= 15; y++) {
            for (int z = 25; z <= 35; z++) {
                g.setBlock(32, y, z, 15, 0);
                core.queueSeed(32, y, z);
            }
        }
        core.propagate(g, false);
        g.assertMatches("wall block light", false);

        g.setBlock(32, 10, 30, 0, 0); // window
        core.queueSeed(32, 10, 30);
        core.propagate(g, false);
        g.assertMatches("wall window open", false);

        g.setBlock(31, 10, 30, 3, 0); // water
        g.setBlock(33, 10, 30, 1, 0); // leaves
        g.setBlock(36, 12, 30, 15, 15); // glowstone (opaque emitter)
        core.queueSeed(31, 10, 30);
        core.queueSeed(33, 10, 30);
        core.queueSeed(36, 12, 30);
        core.propagate(g, false);
        g.assertMatches("translucent + glowstone", false);

        // 4. Skylight overhang, roof close, roof open, 3x3 chunk borders
        TestGrid sky = new TestGrid(true);
        for (int x = 20; x <= 44; x++) {
            for (int z = 20; z <= 44; z++) {
                sky.setBlock(x, 20, z, 15, 0); // solid roof at y=20 spanning chunks 1..2
            }
        }
        int[][][] initSky = sky.solveBruteForce(true);
        for (int x = 0; x < 80; x++)
            for (int y = 0; y < 64; y++)
                System.arraycopy(initSky[x][y], 0, sky.light[x][y], 0, 80);

        // Open hole in roof across chunk boundary (x=31..32, z=31..32)
        for (int x = 31; x <= 32; x++) {
            for (int z = 31; z <= 32; z++) {
                int oldH = sky.heightMap[x][z];
                sky.setBlock(x, 20, z, 0, 0);
                for (int y = sky.heightMap[x][z]; y < oldH; y++) {
                    core.queueSeed(x, y, z);
                }
            }
        }
        core.propagate(sky, true);
        sky.assertMatches("skylight open hole", true);

        // Place glowstone inside hole (opaque emitter passes skylight with attenuation 1)
        sky.setBlock(31, 20, 31, 15, 15);
        for (int y = 0; y <= 20; y++) core.queueSeed(31, y, 31);
        core.propagate(sky, true);
        sky.assertMatches("skylight glowstone in hole", true);

        // Close entire hole
        for (int x = 31; x <= 32; x++) {
            for (int z = 31; z <= 32; z++) {
                int oldH = sky.heightMap[x][z];
                sky.setBlock(x, 20, z, 15, 0);
                for (int y = oldH; y < sky.heightMap[x][z]; y++) {
                    core.queueSeed(x, y, z);
                }
            }
        }
        core.propagate(sky, true);
        sky.assertMatches("skylight close hole", true);

        // 5. Nether (hasSkyLight == false)
        TestGrid nether = new TestGrid(false);
        nether.setBlock(32, 12, 32, 15, 15);
        core.queueSeed(32, 12, 32);
        core.propagate(nether, false);
        nether.assertMatches("nether block light", false);
        core.queueSeed(32, 12, 32);
        core.propagate(nether, true);
        nether.assertMatches("nether no sky light", true);

        // 6. hasNonDefaultLight truth table
        byte[] bZero = new byte[2048];
        byte[] sZero = new byte[2048];
        byte[] sFull = new byte[2048];
        Arrays.fill(sFull, (byte) 0xFF);
        check(!StarlightCore.hasNonDefaultLight(bZero, sZero), "all zero must be default");
        check(!StarlightCore.hasNonDefaultLight(bZero, sFull), "zero block + full sky must be default");
        check(!StarlightCore.hasNonDefaultLight(bZero, null), "zero block + null sky must be default");
        byte[] bLit = new byte[2048];
        bLit[123] = 0x05;
        check(StarlightCore.hasNonDefaultLight(bLit, sZero), "lit block must be non-default");
        byte[] sBleed = sZero.clone();
        sBleed[77] = 0x0E;
        check(StarlightCore.hasNonDefaultLight(bZero, sBleed), "bleeding sky must be non-default");
        byte[] sMixed = sFull.clone();
        sMixed[5] = (byte) 0x0F;
        check(StarlightCore.hasNonDefaultLight(bZero, sMixed), "mixed 0/15 sky byte must be non-default");

        // 7. Nibble round-trip
        byte[] nib = new byte[2048];
        for (int y = 0; y < 16; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    StarlightCore.setNibble(nib, x, y, z, (x * 3 + y * 5 + z * 7) & 15);
        for (int y = 0; y < 16; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    check(StarlightCore.getNibble(nib, x, y, z) == ((x * 3 + y * 5 + z * 7) & 15), "nibble mismatch");

        System.out.println("PASS: StarlightCore brute-force parity + hasNonDefaultLight + nibbles");
    }

    private static void testWeather() {
        check(FastWeatherRenderer.classifyColumn(false, false, 0.8f) == FastWeatherRenderer.COL_NONE, "dry biome");
        check(FastWeatherRenderer.classifyColumn(true, false, 0.8f) == FastWeatherRenderer.COL_RAIN, "warm rain");
        check(FastWeatherRenderer.classifyColumn(true, false, 0.15f) == FastWeatherRenderer.COL_RAIN, "0.15 rain boundary");
        check(FastWeatherRenderer.classifyColumn(true, true, 0.14f) == FastWeatherRenderer.COL_SNOW, "cold snow");
        check(FastWeatherRenderer.classifyColumn(false, true, 0.0f) == FastWeatherRenderer.COL_SNOW, "snow-only");
        check(FastWeatherRenderer.countBatches(0, 0) == 0, "0 batches");
        check(FastWeatherRenderer.countBatches(5, 0) == 1, "1 rain batch");
        check(FastWeatherRenderer.countBatches(0, 5) == 1, "1 snow batch");
        check(FastWeatherRenderer.countBatches(200, 200) == 2, "2 batches max");
        System.out.println("PASS: FastWeatherRenderer classifyColumn & batching");
    }

    private static void testNoise() throws Exception {
        Field permField = NoiseGeneratorImproved.class.getDeclaredField("permutations");
        permField.setAccessible(true);
        int cases = 0;
        long[] seeds = {1L, 42L, 123456789L, -987654321L};
        for (long seed : seeds) {
            NoiseGeneratorImproved ng = new NoiseGeneratorImproved(new Random(seed));
            int[] perm = (int[]) permField.get(ng);
            // 2D cases
            int[][] sizes2d = {{16, 1, 16}, {5, 1, 5}, {1, 1, 1}, {9, 1, 7}};
            for (int[] sz : sizes2d) {
                double[] a = new double[sz[0] * sz[1] * sz[2]];
                double[] b = new double[a.length];
                for (int i = 0; i < a.length; i++) a[i] = b[i] = i * 0.125D;
                ng.populateNoiseArray(a, -12.34D, 5.67D, 89.01D, sz[0], sz[1], sz[2], 0.0625D, 1.0D, 0.0625D, 0.55D);
                FastNoiseHelper.populateNoiseArray(perm, ng.xCoord, ng.yCoord, ng.zCoord, b, -12.34D, 5.67D, 89.01D, sz[0], sz[1], sz[2], 0.0625D, 1.0D, 0.0625D, 0.55D);
                for (int i = 0; i < a.length; i++) {
                    check(Double.doubleToRawLongBits(a[i]) == Double.doubleToRawLongBits(b[i]),
                            "2D noise bit mismatch seed=" + seed + " i=" + i + " vanilla=" + a[i] + " fast=" + b[i]);
                }
                cases++;
            }
            // 3D cases including yScale < 1 (hits lastY cache) and yScale >= 1 (misses cache)
            double[] yScales = {0.125D, 0.5D, 1.37D};
            for (double ys : yScales) {
                int xs = 5, yz = 17, zs = 5;
                double[] a = new double[xs * yz * zs];
                double[] b = new double[a.length];
                ng.populateNoiseArray(a, -3.7D, 11.2D, 4.9D, xs, yz, zs, 0.25D, ys, 0.25D, 1.25D);
                FastNoiseHelper.populateNoiseArray(perm, ng.xCoord, ng.yCoord, ng.zCoord, b, -3.7D, 11.2D, 4.9D, xs, yz, zs, 0.25D, ys, 0.25D, 1.25D);
                for (int i = 0; i < a.length; i++) {
                    check(Double.doubleToRawLongBits(a[i]) == Double.doubleToRawLongBits(b[i]),
                            "3D noise bit mismatch seed=" + seed + " ys=" + ys + " i=" + i + " vanilla=" + a[i] + " fast=" + b[i]);
                }
                cases++;
            }
        }
        System.out.println("PASS: FastNoiseHelper bit-for-bit parity (" + cases + " 2D/3D cases)");
    }

    private static final int[] LDX = {0, 1, 0, -1};
    private static final int[] LDZ = {-1, 0, 1, 0};

    private static int vanillaDfs(FastLiquidFlow.FlowGrid g, int x, int z, int dist, int skipDir, int maxSlope) {
        int best = 1000;
        for (int d = 0; d < 4; d++) {
            if (d == skipDir) continue;
            int nx = x + LDX[d], nz = z + LDZ[d];
            if (!g.isImpassable(nx, nz)) {
                if (!g.isDownBlocked(nx, nz)) {
                    return dist;
                }
                if (dist < maxSlope) {
                    int opp = (d + 2) & 3;
                    int r = vanillaDfs(g, nx, nz, dist + 1, opp, maxSlope);
                    if (r < best) best = r;
                }
            }
        }
        return best;
    }

    private static int vanillaFlowMask(FastLiquidFlow.FlowGrid g, int maxSlope) {
        int best = 1000;
        int mask = 0;
        for (int d = 0; d < 4; d++) {
            int nx = LDX[d], nz = LDZ[d];
            if (!g.isImpassable(nx, nz)) {
                int dist = g.isDownBlocked(nx, nz) ? vanillaDfs(g, nx, nz, 1, (d + 2) & 3, maxSlope) : 0;
                if (dist < best) {
                    best = dist;
                    mask = 1 << d;
                } else if (dist == best) {
                    mask |= 1 << d;
                }
            }
        }
        return mask;
    }

    private static void testLiquidFlow() {
        Random rng = new Random(20261226L);
        long vanillaProbes = 0;
        long fastProbes = 0;
        int grids = 250;
        for (int gi = 0; gi < grids; gi++) {
            final boolean[][] blocked = new boolean[13][13];
            final boolean[][] downBlocked = new boolean[13][13];
            double blockP = (gi % 3 == 0) ? 0.15 : 0.30;
            double dropP = (gi % 5 == 0) ? 0.0 : (gi % 4 == 0 ? 0.06 : 0.18);
            for (int x = 0; x < 13; x++) {
                for (int z = 0; z < 13; z++) {
                    blocked[x][z] = rng.nextDouble() < blockP;
                    downBlocked[x][z] = rng.nextDouble() >= dropP;
                }
            }
            blocked[6][6] = false;
            downBlocked[6][6] = true;

            final long[] counter = new long[1];
            FastLiquidFlow.FlowGrid grid = new FastLiquidFlow.FlowGrid() {
                @Override public boolean isImpassable(int dx, int dz) { counter[0]++; return blocked[dx + 6][dz + 6]; }
                @Override public boolean isDownBlocked(int dx, int dz) { counter[0]++; return downBlocked[dx + 6][dz + 6]; }
            };
            for (int maxSlope : new int[]{4, 2}) {
                counter[0] = 0;
                int exp = vanillaFlowMask(grid, maxSlope);
                vanillaProbes += counter[0];

                counter[0] = 0;
                int got = FastLiquidFlow.findFlowMask(grid, maxSlope);
                fastProbes += counter[0];
                check(got == exp, "liquid mask mismatch grid=" + gi + " slope=" + maxSlope + " got=" + got + " exp=" + exp);
            }
        }
        check(fastProbes < vanillaProbes, "expected fewer probes: fast=" + fastProbes + " vanilla=" + vanillaProbes);
        System.out.println("PASS: FastLiquidFlow exhaustive parity (" + (grids * 2) + " cases, probes " + fastProbes + " vs vanilla " + vanillaProbes + ")");
    }

    public static void main(String[] args) throws Exception {
        testStarlight();
        testWeather();
        testNoise();
        testLiquidFlow();
    }
}
'''


def check_wiring_and_locales():
    opt_text = (JAVA / 'dev/froyln/liteoptimizer/config/Option.java').read_text(encoding='utf-8')
    entries = re.findall(r'^\s+[A-Z0-9_]+\("([^"]+)",\s*(?:[A-Z]+|null),\s*(true|false),', opt_text, re.MULTILINE)
    assert len(entries) >= 73, f'Expected at least 73 Option entries, found {len(entries)}'
    false_opts = [k for k, v in entries if v == 'false']
    assert not false_opts, f'Options still defaulting false: {false_opts}'
    keys = {k for k, _ in entries}
    for req in ('starlight', 'fast_weather', 'fast_worldgen_fluids'):
        assert req in keys, f'Missing Option key: {req}'

    mj = json.loads((RESOURCES / 'mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    all_mixins = set(mj['mixins']) | set(mj['client'])
    for m in (
        'world.starlight.WorldStarlightMixin',
        'world.starlight.ChunkStarlightMixin',
        'world.starlight.SPacketChunkDataStarlightMixin',
        'world.fast_worldgen_fluids.NoiseGeneratorImprovedMixin',
        'world.fast_worldgen_fluids.BlockDynamicLiquidMixin',
    ):
        assert m in mj['mixins'], f'Missing common mixin: {m}'
    assert 'render.fast_weather.EntityRendererWeatherMixin' in mj['client'], 'Missing fast_weather client mixin'
    assert 'render.fast_weather.EntityRendererWeatherMixin' in all_mixins

    mp = (JAVA / 'dev/froyln/liteoptimizer/config/MixinPlugin.java').read_text(encoding='utf-8')
    assert 'nessiesson/newlight/LiteModNewLight.class' in mp, 'Missing mod-newlight class guard'
    assert 'mixins.newlight.json' in mp, 'Missing mixins.newlight.json guard'
    assert '"starlight".equals(key)' in mp or '"starlight".equals(option.key)' in mp or 'Option.STARLIGHT' in mp, 'Missing starlight check in MixinPlugin'

    ui = (JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text(encoding='utf-8')
    for tok in ('Option.STARLIGHT', 'Option.FAST_WEATHER', 'Option.FAST_WORLDGEN_FLUIDS'):
        assert tok in ui, f'Missing UI toggle: {tok}'

    for lang in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
        text = (RESOURCES / 'assets/sodium/lang' / lang).read_text(encoding='utf-8')
        for key in ('starlight', 'fast_weather', 'fast_worldgen_fluids'):
            assert f'liteoptimizer.options.{key}.name=' in text, f'Missing {key}.name in {lang}'
            assert f'liteoptimizer.options.{key}.tooltip=' in text, f'Missing {key}.tooltip in {lang}'

    # Ensure no anonymous/inner classes or method refs inside any Pack 9 @Mixin
    for p in (
        'dev/froyln/liteoptimizer/mixin/world/starlight',
        'dev/froyln/liteoptimizer/mixin/render/fast_weather',
        'dev/froyln/liteoptimizer/mixin/world/fast_worldgen_fluids',
    ):
        for f in (JAVA / p).glob('*.java'):
            src = f.read_text(encoding='utf-8')
            assert 'new ' not in src or not re.search(r'new\s+[A-Z]\w*\s*\([^)]*\)\s*\{', src), f'Anonymous class in {f}'
            assert '::' not in src, f'Method reference in {f}'
            assert not re.search(r'\bclass\s+\w+', src.split('public abstract class', 1)[-1]), f'Inner class in {f}'
    print('PASS: Pack 9 wiring, 73/73 true options, locales, mod-newlight guard, mixin hygiene')


def main():
    assert DEOBFED_JAR.exists(), f'Missing {DEOBFED_JAR}; run ./gradlew assemble --offline first'
    check_wiring_and_locales()
    with tempfile.TemporaryDirectory() as tmp:
        tdir = Path(tmp)
        src_files = []
        for name, code in STUBS.items():
            p = tdir / (name.replace('.', '/') + '.java')
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(code, encoding='utf-8')
            src_files.append(str(p))

        for rel in (
            'dev/froyln/liteoptimizer/world/starlight/StarlightCore.java',
            'dev/froyln/liteoptimizer/render/FastWeatherRenderer.java',
            'dev/froyln/liteoptimizer/world/worldgen/FastNoiseHelper.java',
            'dev/froyln/liteoptimizer/world/worldgen/FastLiquidFlow.java',
        ):
            src_files.append(str(JAVA / rel))

        harness = tdir / 'Pack9Check.java'
        harness.write_text(HARNESS, encoding='utf-8')
        src_files.append(str(harness))

        out = tdir / 'classes'
        out.mkdir()
        cp = str(DEOBFED_JAR)
        subprocess.run(['javac', '-source', '8', '-target', '8', '-cp', cp, '-d', str(out)] + src_files, check=True)
        subprocess.run(['java', '-cp', f'{out}{os.pathsep}{DEOBFED_JAR}', 'Pack9Check'], check=True)


if __name__ == '__main__':
    main()
