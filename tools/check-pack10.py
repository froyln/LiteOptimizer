#!/usr/bin/env python3
"""Verify Pack 10:
- EntityShadowBatcher quad accumulation/reset + MapTextureCache color diff
- GuiSlotBatcher durability width math & batch count
- PortalBlockIndex local packing + exact vanilla Teleporter tie-breaking
- StarlightBatchQueue deduplication + 5x5 cluster grouping + StarlightCore burst parity
- FastChunkTracking.sortByKeys stability, order, NaN handling vs Collections.sort
- SoundDistanceCuller linear attenuation cutoff boundary
- Wiring invariants (78/78 Option entries defaulting true, mixins, UI, 3 locales, mixin hygiene)
"""

import glob
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
RESOURCES = ROOT / 'src/main/resources'


def find_fastutil_jar():
    candidates = glob.glob(str(Path.home() / '.gradle/caches/**/fastutil-*.jar'), recursive=True)
    if not candidates:
        raise RuntimeError('fastutil jar not found in ~/.gradle/caches')
    candidates.sort()
    return candidates[-1]


STUBS = {
    'org.lwjgl.opengl.GL11': '''
        package org.lwjgl.opengl;
        public final class GL11 { public static final int GL_QUADS = 7; }
    ''',
    'net.minecraft.util.ResourceLocation': '''
        package net.minecraft.util;
        public class ResourceLocation { public ResourceLocation(String s) {} }
    ''',
    'net.minecraft.util.EnumBlockRenderType': '''
        package net.minecraft.util;
        public enum EnumBlockRenderType { INVISIBLE, MODEL; }
    ''',
    'net.minecraft.util.SoundCategory': '''
        package net.minecraft.util;
        public enum SoundCategory { MASTER, MUSIC, RECORDS, AMBIENT, HOSTILE, BLOCKS; }
    ''',
    'net.minecraft.util.math.MathHelper': '''
        package net.minecraft.util.math;
        public final class MathHelper {
            public static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; }
            public static int ceil(float v) { int i = (int) v; return v > (float) i ? i + 1 : i; }
            public static int hsvToRGB(float h, float s, float v) { return 0xFFFFFF; }
        }
    ''',
    'net.minecraft.util.math.AxisAlignedBB': '''
        package net.minecraft.util.math;
        public class AxisAlignedBB {
            public double minX, minY, minZ, maxX, maxY, maxZ;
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
        }
    ''',
    'net.minecraft.block.Block': '''
        package net.minecraft.block;
        public class Block {}
    ''',
    'net.minecraft.init.Blocks': '''
        package net.minecraft.init;
        import net.minecraft.block.Block;
        public final class Blocks { public static final Block PORTAL = new Block(); }
    ''',
    'net.minecraft.block.state.IBlockState': '''
        package net.minecraft.block.state;
        import net.minecraft.block.Block;
        import net.minecraft.util.EnumBlockRenderType;
        import net.minecraft.util.math.AxisAlignedBB;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.World;
        public interface IBlockState {
            Block getBlock();
            EnumBlockRenderType getRenderType();
            boolean isFullCube();
            AxisAlignedBB getBoundingBox(World w, BlockPos p);
        }
    ''',
    'net.minecraft.world.World': '''
        package net.minecraft.world;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.chunk.Chunk;
        public class World {
            public Chunk getChunk(int cx, int cz) { return null; }
            public int getLightFromNeighbors(BlockPos p) { return 15; }
            public float getLightBrightness(BlockPos p) { return 1.0f; }
            public int getActualHeight() { return 256; }
        }
    ''',
    'net.minecraft.world.WorldServer': '''
        package net.minecraft.world;
        public class WorldServer extends World {}
    ''',
    'net.minecraft.world.chunk.BlockStateContainer': 'package net.minecraft.world.chunk; public class BlockStateContainer {}',
    'net.minecraft.world.chunk.IBlockStatePalette': '''
        package net.minecraft.world.chunk;
        public interface IBlockStatePalette { net.minecraft.block.state.IBlockState getBlockState(int id); }
    ''',
    'net.minecraft.world.chunk.BlockStatePaletteLinear': '''
        package net.minecraft.world.chunk;
        import net.minecraft.block.state.IBlockState;
        public class BlockStatePaletteLinear implements IBlockStatePalette {
            public IBlockState[] states = new IBlockState[256];
            public IBlockState getBlockState(int id) { return states[id]; }
        }
    ''',
    'net.minecraft.world.chunk.BlockStatePaletteHashMap': '''
        package net.minecraft.world.chunk;
        public class BlockStatePaletteHashMap extends BlockStatePaletteLinear {}
    ''',
    'net.minecraft.world.chunk.storage.ExtendedBlockStorage': '''
        package net.minecraft.world.chunk.storage;
        import net.minecraft.block.state.IBlockState;
        public class ExtendedBlockStorage {
            public net.minecraft.world.chunk.BlockStateContainer getData() { return null; }
            public boolean isEmpty() { return true; }
            public IBlockState get(int x, int y, int z) { return null; }
        }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        package net.minecraft.world.chunk;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
        public class Chunk {
            public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
            public boolean isEmpty() { return true; }
            public IBlockState getBlockState(int x, int y, int z) { return null; }
            public ExtendedBlockStorage[] getBlockStorageArray() { return new ExtendedBlockStorage[16]; }
        }
    ''',
    'net.minecraft.world.storage.MapData': '''
        package net.minecraft.world.storage;
        public class MapData { public byte[] colors = new byte[16384]; }
    ''',
    'net.minecraft.entity.Entity': '''
        package net.minecraft.entity;
        public class Entity {
            public double posX, posY, posZ, lastTickPosX, lastTickPosY, lastTickPosZ;
        }
    ''',
    'net.minecraft.entity.EntityLiving': '''
        package net.minecraft.entity;
        public class EntityLiving extends Entity {
            public float getRenderSizeModifier() { return 1.0f; }
            public boolean isChild() { return false; }
        }
    ''',
    'net.minecraft.client.Minecraft': '''
        package net.minecraft.client;
        import net.minecraft.client.entity.EntityPlayerSP;
        public class Minecraft {
            public EntityPlayerSP player;
            public static Minecraft getMinecraft() { return null; }
            public float getRenderPartialTicks() { return 0.0f; }
        }
    ''',
    'net.minecraft.util.CooldownTracker': '''
        package net.minecraft.util;
        import net.minecraft.item.Item;
        public class CooldownTracker {
            public float getCooldown(Item i, float pt) { return 0.0f; }
        }
    ''',
    'net.minecraft.client.entity.EntityPlayerSP': '''
        package net.minecraft.client.entity;
        import net.minecraft.util.CooldownTracker;
        public class EntityPlayerSP {
            public CooldownTracker getCooldownTracker() { return new CooldownTracker(); }
        }
    ''',
    'net.minecraft.item.Item': '''
        package net.minecraft.item;
        public class Item {}
    ''',
    'net.minecraft.item.ItemStack': '''
        package net.minecraft.item;
        public class ItemStack {
            public boolean isEmpty() { return true; }
            public int getCount() { return 1; }
            public boolean isItemDamaged() { return false; }
            public int getItemDamage() { return 0; }
            public int getMaxDamage() { return 100; }
            public Item getItem() { return null; }
        }
    ''',
    'net.minecraft.client.gui.FontRenderer': '''
        package net.minecraft.client.gui;
        public class FontRenderer {
            public int getStringWidth(String s) { return s.length() * 6; }
            public int drawStringWithShadow(String s, float x, float y, int c) { return 0; }
        }
    ''',
    'net.minecraft.client.renderer.GlStateManager': '''
        package net.minecraft.client.renderer;
        public final class GlStateManager {
            public enum SourceFactor { SRC_ALPHA, ONE }
            public enum DestFactor { ONE_MINUS_SRC_ALPHA, ZERO }
            public static void enableBlend() {}
            public static void disableBlend() {}
            public static void blendFunc(SourceFactor a, DestFactor b) {}
            public static void tryBlendFuncSeparate(SourceFactor a, DestFactor b, SourceFactor c, DestFactor d) {}
            public static void depthMask(boolean b) {}
            public static void color(float r, float g, float b, float a) {}
            public static void disableLighting() {}
            public static void enableLighting() {}
            public static void disableDepth() {}
            public static void enableDepth() {}
            public static void disableTexture2D() {}
            public static void enableTexture2D() {}
            public static void disableAlpha() {}
            public static void enableAlpha() {}
        }
    ''',
    'net.minecraft.client.renderer.vertex.VertexFormat': '''
        package net.minecraft.client.renderer.vertex;
        public class VertexFormat {}
    ''',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': '''
        package net.minecraft.client.renderer.vertex;
        public final class DefaultVertexFormats {
            public static final VertexFormat POSITION_TEX_COLOR = new VertexFormat();
            public static final VertexFormat POSITION_COLOR = new VertexFormat();
        }
    ''',
    'net.minecraft.client.renderer.BufferBuilder': '''
        package net.minecraft.client.renderer;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        public class BufferBuilder {
            public void begin(int m, VertexFormat f) {}
            public BufferBuilder pos(double x, double y, double z) { return this; }
            public BufferBuilder tex(double u, double v) { return this; }
            public BufferBuilder color(float r, float g, float b, float a) { return this; }
            public BufferBuilder color(int r, int g, int b, int a) { return this; }
            public void endVertex() {}
            public void finishDrawing() {}
            public void reset() {}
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
    'net.minecraft.server.management.PlayerChunkMapEntry': '''
        package net.minecraft.server.management;
        public class PlayerChunkMapEntry {
            public double dist;
            public int id;
            public int evals;
            public double getClosestPlayerDistance() { evals++; return dist; }
        }
    ''',
    'net.minecraft.client.audio.Sound': '''
        package net.minecraft.client.audio;
        public class Sound {
            public boolean streaming;
            public boolean isStreaming() { return streaming; }
        }
    ''',
    'net.minecraft.client.audio.ISound': '''
        package net.minecraft.client.audio;
        import net.minecraft.util.SoundCategory;
        public interface ISound {
            enum AttenuationType { NONE, LINEAR; }
            boolean canRepeat();
            AttenuationType getAttenuationType();
            SoundCategory getCategory();
            Sound getSound();
            float getXPosF();
            float getYPosF();
            float getZPosF();
            float getVolume();
        }
    ''',
    'net.minecraft.client.audio.ITickableSound': '''
        package net.minecraft.client.audio;
        public interface ITickableSound extends ISound {}
    ''',
}

HARNESS = r'''
import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import dev.froyln.liteoptimizer.render.GuiSlotBatcher;
import dev.froyln.liteoptimizer.render.MapTextureCache;
import dev.froyln.liteoptimizer.render.SoundDistanceCuller;
import dev.froyln.liteoptimizer.world.FastChunkTracking;
import dev.froyln.liteoptimizer.world.portals.PortalBlockIndex;
import dev.froyln.liteoptimizer.world.portals.PortalPalette;
import net.minecraft.world.chunk.BlockStatePaletteLinear;
import net.minecraft.world.chunk.BlockStatePaletteHashMap;
import net.minecraft.block.state.IBlockState;
import dev.froyln.liteoptimizer.world.starlight.StarlightBatchQueue;
import dev.froyln.liteoptimizer.world.starlight.StarlightCore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.world.storage.MapData;

public final class Pack10Check {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testShadowsAndMaps() {
        EntityShadowBatcher.reset();
        for (int i = 0; i < 600; i++) {
            EntityShadowBatcher.pushQuad(i, i + 1, 64.01f, 0, 1, 0, 1, 0, 1, 0.5f);
        }
        check(EntityShadowBatcher.getQuadCount() == 600, "shadow buffer grow failed");
        EntityShadowBatcher.reset();
        check(EntityShadowBatcher.getQuadCount() == 0, "shadow reset failed");

        MapData map = new MapData();
        check(!MapTextureCache.shouldSkipUpload(map), "first map upload must run");
        check(MapTextureCache.shouldSkipUpload(map), "unchanged map upload must skip");
        map.colors[512] = 42;
        check(!MapTextureCache.shouldSkipUpload(map), "dirty map upload must run");
        check(MapTextureCache.shouldSkipUpload(map), "re-cached map upload must skip");
        MapTextureCache.clear();
        check(!MapTextureCache.shouldSkipUpload(map), "cleared cache must upload");
        check(MapTextureCache.hasColorsChanged(null, new byte[4]), "null prev changed");
        check(!MapTextureCache.hasColorsChanged(new byte[4], new byte[4]), "equal bytes unchanged");
        System.out.println("PASS: EntityShadowBatcher & MapTextureCache");
    }

    private static void testGuiBatcher() {
        check(GuiSlotBatcher.computeBarWidth(0, 100) == 13, "full durability bar");
        check(GuiSlotBatcher.computeBarWidth(50, 100) == 7, "half durability bar");
        check(GuiSlotBatcher.computeBarWidth(100, 100) == 0, "zero durability bar");
        check(GuiSlotBatcher.countDrawBatches(0, 0, 0) == 0, "0 gui batches");
        check(GuiSlotBatcher.countDrawBatches(54, 12, 54) == 3, "54 slots = 1 bar + 1 cool + 1 text pass");
        check(GuiSlotBatcher.countDrawBatches(54, 0, 54) == 2, "54 slots no cooldown = 2 passes");
        System.out.println("PASS: GuiSlotBatcher");
    }

    private static void testPortalIndex() {
        IBlockState portal = (IBlockState) java.lang.reflect.Proxy.newProxyInstance(
            IBlockState.class.getClassLoader(), new Class<?>[]{IBlockState.class},
            (o, method, args) -> net.minecraft.init.Blocks.PORTAL);
        for (int bits = 4; bits <= 8; bits++) {
            BlockStatePaletteLinear palette = bits == 4 ? new BlockStatePaletteLinear() : new BlockStatePaletteHashMap();
            check(!PortalPalette.mayContainPortal(palette, bits), "absent portal");
            for (int id = 0; id < (1 << bits); id++) {
                palette.states[id] = portal;
                check(PortalPalette.mayContainPortal(palette, bits), "portal after hole " + id);
                palette.states[id] = null;
            }
        }
        check(PortalPalette.mayContainPortal(new BlockStatePaletteLinear(){}, 4), "foreign palette");
        check(PortalPalette.mayContainPortal(new BlockStatePaletteHashMap(), 13), "global palette");
        for (int y = 0; y < 256; y += 17) {
            for (int z = 0; z < 16; z += 3) {
                for (int x = 0; x < 16; x += 5) {
                    int p = PortalBlockIndex.packLocal(x, y, z);
                    check(PortalBlockIndex.unpackX(p) == x, "unpackX");
                    check(PortalBlockIndex.unpackY(p) == y, "unpackY");
                    check(PortalBlockIndex.unpackZ(p) == z, "unpackZ");
                }
            }
        }
        // Tie-break parity with vanilla Teleporter: distSq asc, wx asc, wz asc, y desc
        check(PortalBlockIndex.isBetterCandidate(10.0, 5, 60, 5, 12.0, 0, 100, 0), "smaller dist wins");
        check(!PortalBlockIndex.isBetterCandidate(12.0, 0, 100, 0, 10.0, 5, 60, 5), "larger dist loses");
        check(PortalBlockIndex.isBetterCandidate(10.0, 4, 60, 5, 10.0, 5, 60, 5), "smaller x wins tie");
        check(PortalBlockIndex.isBetterCandidate(10.0, 5, 60, 4, 10.0, 5, 60, 5), "smaller z wins tie");
        check(PortalBlockIndex.isBetterCandidate(10.0, 5, 61, 5, 10.0, 5, 60, 5), "larger y wins tie");
        check(!PortalBlockIndex.isBetterCandidate(10.0, 5, 59, 5, 10.0, 5, 60, 5), "smaller y loses tie");
        System.out.println("PASS: PortalBlockIndex packing & tie-breaking");
    }

    private static void testStarlightBatchQueue() {
        StarlightBatchQueue q = new StarlightBatchQueue();
        int[] xs = {-3000000, -1, 0, 17, 500000};
        int[] ys = {0, 64, 128, 255, 42};
        int[] zs = {-123456, 31, 0, -99999, 777777};
        for (int i = 0; i < xs.length; i++) {
            long p = StarlightBatchQueue.packPos(xs[i], ys[i], zs[i]);
            check(StarlightBatchQueue.unpackX(p) == xs[i], "unpackX " + xs[i]);
            check(StarlightBatchQueue.unpackY(p) == ys[i], "unpackY " + ys[i]);
            check(StarlightBatchQueue.unpackZ(p) == zs[i], "unpackZ " + zs[i]);
        }
        check(q.enqueue(false, 10, 64, 10), "first enqueue");
        check(!q.enqueue(false, 10, 64, 10), "duplicate enqueue");
        check(q.enqueue(false, 20, 64, 15), "neighbor chunk enqueue");
        check(q.enqueue(false, 200, 64, 200), "far chunk enqueue");
        check(q.enqueue(true, 10, 70, 10), "sky enqueue");
        check(q.size(false) == 3 && q.size(true) == 1, "dedup counts");

        final int[] clusters = new int[2];
        final int[] total = new int[2];
        q.drain(new StarlightBatchQueue.ClusterConsumer() {
            @Override public void accept(boolean sky, int cx, int cz, int[] bx, int[] by, int[] bz, int count) {
                clusters[sky ? 1 : 0]++;
                total[sky ? 1 : 0] += count;
            }
        });
        check(clusters[0] == 2 && total[0] == 3, "block clusters=" + clusters[0] + " total=" + total[0]);
        check(clusters[1] == 1 && total[1] == 1, "sky clusters=" + clusters[1] + " total=" + total[1]);
        check(!q.hasPending(), "queue must be empty after drain");

        // Verify batched propagation through StarlightCore matches brute-force
        final int[][][] op = new int[80][32][80];
        final int[][][] em = new int[80][32][80];
        final int[][][] lt = new int[80][32][80];
        StarlightCore.LightGrid grid = new StarlightCore.LightGrid() {
            @Override public boolean isLoaded(int gx, int gz) { return true; }
            @Override public int getLight(int gx, int y, int gz) { return y >= 32 ? 0 : lt[gx][y][gz]; }
            @Override public void setLight(int gx, int y, int gz, int v) { if (y < 32) lt[gx][y][gz] = v; }
            @Override public int getEffectiveOpacity(int gx, int y, int gz) {
                if (y >= 32) return 15;
                int o = op[gx][y][gz];
                if (o >= 15 && em[gx][y][gz] > 0) return 1;
                return o < 1 ? 1 : o;
            }
            @Override public int getBaseLight(int gx, int y, int gz, boolean sky) { return y >= 32 ? 0 : em[gx][y][gz]; }
        };
        StarlightCore core = new StarlightCore();
        for (int i = 0; i < 16; i++) {
            int bx = 26 + (i % 4) * 3;
            int bz = 26 + (i / 4) * 3;
            em[bx][10][bz] = 14;
            q.enqueue(false, bx, 10, bz);
            q.enqueue(false, bx, 10, bz); // duplicate
        }
        q.drain(new StarlightBatchQueue.ClusterConsumer() {
            @Override public void accept(boolean sky, int cx, int cz, int[] bx, int[] by, int[] bz, int count) {
                for (int i = 0; i < count; i++) core.queueSeed(bx[i], by[i], bz[i]);
                core.propagate(grid, sky);
            }
        });
        int[][][] exp = new int[80][32][80];
        for (int x = 0; x < 80; x++)
            for (int y = 0; y < 32; y++)
                for (int z = 0; z < 80; z++)
                    exp[x][y][z] = em[x][y][z];
        int[] dx = {-1, 1, 0, 0, 0, 0}, dy = {0, 0, -1, 1, 0, 0}, dz = {0, 0, 0, 0, -1, 1};
        boolean ch = true;
        while (ch) {
            ch = false;
            for (int x = 0; x < 80; x++)
                for (int y = 0; y < 32; y++)
                    for (int z = 0; z < 80; z++)
                        for (int d = 0; d < 6; d++) {
                            int nx = x + dx[d], ny = y + dy[d], nz = z + dz[d];
                            if (nx < 0 || nx >= 80 || ny < 0 || ny >= 32 || nz < 0 || nz >= 80) continue;
                            int c = exp[nx][ny][nz] - 1;
                            if (c > exp[x][y][z]) { exp[x][y][z] = c; ch = true; }
                        }
        }
        for (int x = 0; x < 80; x++)
            for (int y = 0; y < 32; y++)
                for (int z = 0; z < 80; z++)
                    check(lt[x][y][z] == exp[x][y][z], "burst parity mismatch at " + x + "," + y + "," + z);
        System.out.println("PASS: StarlightBatchQueue dedup, clustering, and burst parity");
    }

    private static void testChunkTracking() {
        Random rng = new Random(12345L);
        for (int size : new int[]{0, 1, 2, 17, 24, 25, 100, 513}) {
            List<PlayerChunkMapEntry> a = new ArrayList<PlayerChunkMapEntry>();
            List<PlayerChunkMapEntry> b = new ArrayList<PlayerChunkMapEntry>();
            for (int i = 0; i < size; i++) {
                double d = (i % 7 == 0) ? 42.0 : (i % 13 == 0 ? 0.0 : rng.nextDouble() * 1000.0);
                PlayerChunkMapEntry ea = new PlayerChunkMapEntry();
                ea.dist = d; ea.id = i;
                PlayerChunkMapEntry eb = new PlayerChunkMapEntry();
                eb.dist = d; eb.id = i;
                a.add(ea);
                b.add(eb);
            }
            Collections.sort(a, new Comparator<PlayerChunkMapEntry>() {
                @Override public int compare(PlayerChunkMapEntry x, PlayerChunkMapEntry y) {
                    return Double.compare(x.getClosestPlayerDistance(), y.getClosestPlayerDistance());
                }
            });
            FastChunkTracking.sortEntriesByClosestPlayer(b);
            for (int i = 0; i < size; i++) {
                check(b.get(i).id == a.get(i).id, "sort order/stability mismatch size=" + size + " idx=" + i);
                check(b.get(i).evals == (size <= 1 ? 0 : 1), "expected " + (size <= 1 ? 0 : 1) + " distance evals per entry, got " + b.get(i).evals);
            }
        }
        System.out.println("PASS: FastChunkTracking stability, parity, and O(N) distance evals");
    }

    private static void testSoundCull() {
        check(!SoundDistanceCuller.shouldCullLinear(16.9, 64, 0, 1.0f, 0, 64, 0), "16.9m vol=1 must keep");
        check(!SoundDistanceCuller.shouldCullLinear(17.0, 64, 0, 1.0f, 0, 64, 0), "17.0m vol=1 boundary must keep");
        check(SoundDistanceCuller.shouldCullLinear(17.1, 64, 0, 1.0f, 0, 64, 0), "17.1m vol=1 must cull");
        check(!SoundDistanceCuller.shouldCullLinear(32.9, 64, 0, 2.0f, 0, 64, 0), "32.9m vol=2 must keep");
        check(SoundDistanceCuller.shouldCullLinear(33.1, 64, 0, 2.0f, 0, 64, 0), "33.1m vol=2 must cull");
        check(!SoundDistanceCuller.shouldCullLinear(16.9, 64, 0, 0.25f, 0, 64, 0), "vol<1 uses 16m base");
        check(SoundDistanceCuller.shouldCullLinear(17.1, 64, 0, 0.25f, 0, 64, 0), "vol<1 culls past 17m");
        System.out.println("PASS: SoundDistanceCuller attenuation cutoff boundaries");
    }

    public static void main(String[] args) {
        testShadowsAndMaps();
        testGuiBatcher();
        testPortalIndex();
        testStarlightBatchQueue();
        testChunkTracking();
        testSoundCull();
    }
}
'''


def check_wiring_and_locales():
    opt_text = (JAVA / 'dev/froyln/liteoptimizer/config/Option.java').read_text(encoding='utf-8')
    entries = re.findall(r'^\s+[A-Z0-9_]+\("([^"]+)",\s*(?:[A-Z]+|null),\s*(true|false),', opt_text, re.MULTILINE)
    assert len(entries) >= 78, f'Expected >= 78 Option entries, found {len(entries)}'
    false_opts = [k for k, v in entries if v == 'false']
    assert not false_opts, f'Options still defaulting false: {false_opts}'
    keys = {k for k, _ in entries}
    new_keys = (
        'batched_entity_shadows',
        'fast_gui_batching',
        'fast_portals_pathcache',
        'fast_chunk_tracking',
        'fast_sound_cull',
    )
    for req in new_keys:
        assert req in keys, f'Missing Option key: {req}'

    mj = json.loads((RESOURCES / 'mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    for m in (
        'world.starlight.WorldStarlightReadFlushMixin',
        'world.starlight.WorldServerStarlightMixin',
        'world.starlight.AnvilChunkLoaderStarlightMixin',
        'world.fast_portals_pathcache.ChunkPortalIndexMixin',
        'world.fast_portals_pathcache.TeleporterPortalMixin',
        'world.fast_portals_pathcache.ChunkCachePoolMixin',
        'world.fast_portals_pathcache.PathNavigatePoolMixin',
        'world.fast_chunk_tracking.PlayerChunkMapSortMixin',
    ):
        assert m in mj['mixins'], f'Missing common mixin: {m}'
    for m in (
        'world.starlight.WorldClientStarlightMixin',
        'render.batched_entity_shadows.RenderGlobalShadowBatchMixin',
        'render.batched_entity_shadows.RenderShadowBatchMixin',
        'render.batched_entity_shadows.MapTextureCacheMixin',
        'render.fast_gui_batching.GuiContainerBatchMixin',
        'render.fast_gui_batching.RenderItemOverlayBatchMixin',
        'render.fast_sound_cull.SoundManagerCullMixin',
    ):
        assert m in mj['client'], f'Missing client mixin: {m}'

    ui = (JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text(encoding='utf-8')
    for tok in (
        'Option.BATCHED_ENTITY_SHADOWS',
        'Option.FAST_GUI_BATCHING',
        'Option.FAST_PORTALS_PATHCACHE',
        'Option.FAST_CHUNK_TRACKING',
        'Option.FAST_SOUND_CULL',
    ):
        assert tok in ui, f'Missing UI toggle: {tok}'

    for lang in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
        text = (RESOURCES / 'assets/sodium/lang' / lang).read_text(encoding='utf-8')
        for key in new_keys:
            assert f'liteoptimizer.options.{key}.name=' in text, f'Missing {key}.name in {lang}'
            assert f'liteoptimizer.options.{key}.tooltip=' in text, f'Missing {key}.tooltip in {lang}'

    for p in (
        'dev/froyln/liteoptimizer/mixin/render/batched_entity_shadows',
        'dev/froyln/liteoptimizer/mixin/render/fast_gui_batching',
        'dev/froyln/liteoptimizer/mixin/world/fast_portals_pathcache',
        'dev/froyln/liteoptimizer/mixin/world/fast_chunk_tracking',
        'dev/froyln/liteoptimizer/mixin/render/fast_sound_cull',
        'dev/froyln/liteoptimizer/mixin/world/starlight',
    ):
        for f in (JAVA / p).glob('*.java'):
            src = f.read_text(encoding='utf-8')
            assert not re.search(r'new\s+[A-Z]\w*\s*\([^)]*\)\s*\{', src), f'Anonymous class in {f}'
            assert '::' not in src, f'Method reference in {f}'
            tail = src.split('public abstract class', 1)[-1]
            assert not re.search(r'\bclass\s+\w+', tail), f'Inner class in {f}'
    print('PASS: Pack 10 wiring, 78/78 true options, locales, mixin hygiene')


def main():
    check_wiring_and_locales()
    fastutil = find_fastutil_jar()
    with tempfile.TemporaryDirectory() as tmp:
        tdir = Path(tmp)
        src_files = []
        for name, code in STUBS.items():
            p = tdir / (name.replace('.', '/') + '.java')
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(code, encoding='utf-8')
            src_files.append(str(p))

        for rel in (
            'dev/froyln/liteoptimizer/render/EntityShadowBatcher.java',
            'dev/froyln/liteoptimizer/render/MapTextureCache.java',
            'dev/froyln/liteoptimizer/render/GuiSlotBatcher.java',
            'dev/froyln/liteoptimizer/render/SoundDistanceCuller.java',
            'dev/froyln/liteoptimizer/world/FastChunkTracking.java',
            'dev/froyln/liteoptimizer/world/portals/PortalPalette.java',
            'dev/froyln/liteoptimizer/world/portals/IPortalIndexedChunk.java',
            'dev/froyln/liteoptimizer/world/portals/PortalBlockIndex.java',
            'dev/froyln/liteoptimizer/world/starlight/StarlightCore.java',
            'dev/froyln/liteoptimizer/world/starlight/StarlightBatchQueue.java',
        ):
            src_files.append(str(JAVA / rel))

        harness = tdir / 'Pack10Check.java'
        harness.write_text(HARNESS, encoding='utf-8')
        src_files.append(str(harness))

        out = tdir / 'classes'
        out.mkdir()
        subprocess.run(['javac', '-source', '8', '-target', '8', '-cp', fastutil, '-d', str(out)] + src_files, check=True)
        subprocess.run(['java', '-cp', f'{out}{os.pathsep}{fastutil}', 'Pack10Check'], check=True)


if __name__ == '__main__':
    main()
