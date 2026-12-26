#!/usr/bin/env python3
"""Verify Pack 8: occlusion culling DDA/cache, HUD batcher, parallel model baking + concurrent
BakedQuadDedup, high-entity tick fast paths, fast redstone O(V) solver + weak power bitmask,
and Option/Mixin/UI/locale wiring (70/70 Option entries defaulting true)."""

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
    'dev.froyln.liteoptimizer.config.Config': '''
        package dev.froyln.liteoptimizer.config;
        import org.apache.logging.log4j.Logger;
        public final class Config {
            public static final Logger LOG = new Logger();
        }
    ''',
    'org.apache.logging.log4j.Logger': '''
        package org.apache.logging.log4j;
        public final class Logger {
            public int infoCount;
            public String lastMsg;
            public void info(String msg, Object... args) { infoCount++; lastMsg = msg; }
        }
    ''',
    'org.lwjgl.opengl.GL11': '''
        package org.lwjgl.opengl;
        public final class GL11 { public static final int GL_QUADS = 7; }
    ''',
    'net.minecraft.client.renderer.vertex.VertexFormat': '''
        package net.minecraft.client.renderer.vertex;
        public class VertexFormat {}
    ''',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': '''
        package net.minecraft.client.renderer.vertex;
        public final class DefaultVertexFormats {
            public static final VertexFormat POSITION_TEX = new VertexFormat();
        }
    ''',
    'net.minecraft.client.renderer.BufferBuilder': '''
        package net.minecraft.client.renderer;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        public class BufferBuilder {
            public int beginCount;
            public int finishCount;
            public int vertexCount;
            public BufferBuilder(int size) {}
            public void begin(int mode, VertexFormat fmt) { beginCount++; }
            public BufferBuilder pos(double x, double y, double z) { return this; }
            public BufferBuilder tex(double u, double v) { return this; }
            public void endVertex() { vertexCount++; }
            public void finishDrawing() { finishCount++; }
        }
    ''',
    'net.minecraft.client.renderer.WorldVertexBufferUploader': '''
        package net.minecraft.client.renderer;
        public class WorldVertexBufferUploader {
            public int drawCount;
            public void draw(BufferBuilder buf) { drawCount++; }
        }
    ''',
    'net.minecraft.util.EnumFacing': '''
        package net.minecraft.util;
        public enum EnumFacing {
            DOWN(-1), UP(-1), NORTH(2), SOUTH(0), WEST(1), EAST(3);
            private final int hIdx;
            EnumFacing(int hIdx) { this.hIdx = hIdx; }
            public int getHorizontalIndex() { return hIdx; }
            public Axis getAxis() { return hIdx >= 0 ? Axis.X : Axis.Y; }
            public EnumFacing rotateY() {
                switch (this) {
                    case NORTH: return EAST;
                    case EAST: return SOUTH;
                    case SOUTH: return WEST;
                    case WEST: return NORTH;
                    default: throw new IllegalStateException();
                }
            }
            public EnumFacing rotateYCCW() {
                switch (this) {
                    case NORTH: return WEST;
                    case WEST: return SOUTH;
                    case SOUTH: return EAST;
                    case EAST: return NORTH;
                    default: throw new IllegalStateException();
                }
            }
            public enum Axis {
                X, Y, Z;
                public boolean isHorizontal() { return this != Y; }
            }
        }
    ''',
    'net.minecraft.client.renderer.texture.TextureAtlasSprite': '''
        package net.minecraft.client.renderer.texture;
        public class TextureAtlasSprite {}
    ''',
    'net.minecraft.client.renderer.block.model.BakedQuad': '''
        package net.minecraft.client.renderer.block.model;
        import net.minecraft.client.renderer.texture.TextureAtlasSprite;
        import net.minecraft.util.EnumFacing;
        public class BakedQuad {
            private final int[] vertexData;
            private final int tintIndex;
            private final EnumFacing face;
            private final TextureAtlasSprite sprite;
            public BakedQuad(int[] vertexData, int tintIndex, EnumFacing face, TextureAtlasSprite sprite) {
                this.vertexData = vertexData;
                this.tintIndex = tintIndex;
                this.face = face;
                this.sprite = sprite;
            }
            public int[] getVertexData() { return vertexData; }
            public int getTintIndex() { return tintIndex; }
            public EnumFacing getFace() { return face; }
            public TextureAtlasSprite getSprite() { return sprite; }
        }
    ''',
    'net.minecraft.block.properties.IProperty': '''
        package net.minecraft.block.properties;
        public interface IProperty<T extends Comparable<T>> {}
    ''',
    'net.minecraft.block.state.IBlockState': '''
        package net.minecraft.block.state;
        import net.minecraft.block.Block;
        import net.minecraft.block.properties.IProperty;
        public interface IBlockState {
            boolean isOpaqueCube();
            boolean isFullCube();
            boolean isNormalCube();
            Block getBlock();
            <T extends Comparable<T>> T getValue(IProperty<T> p);
            <T extends Comparable<T>, V extends T> IBlockState withProperty(IProperty<T> p, V v);
        }
    ''',
    'net.minecraft.block.properties.PropertyInteger': '''
        package net.minecraft.block.properties;
        public class PropertyInteger implements IProperty<Integer> {}
    ''',
    'net.minecraft.block.Block': '''
        package net.minecraft.block;
        public class Block {}
    ''',
    'net.minecraft.block.BlockRedstoneWire': '''
        package net.minecraft.block;
        import net.minecraft.block.properties.PropertyInteger;
        public class BlockRedstoneWire extends Block {
            public static final PropertyInteger POWER = new PropertyInteger();
        }
    ''',
    'net.minecraft.util.math.BlockPos': '''
        package net.minecraft.util.math;
        public class BlockPos {
            public int x, y, z;
            public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
            public static class MutableBlockPos extends BlockPos {
                public MutableBlockPos() { super(0, 0, 0); }
                public MutableBlockPos setPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; return this; }
            }
        }
    ''',
    'net.minecraft.world.IBlockAccess': '''
        package net.minecraft.world;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.math.BlockPos;
        public interface IBlockAccess {
            IBlockState getBlockState(BlockPos pos);
        }
    ''',
    'net.minecraft.world.World': '''
        package net.minecraft.world;
        import net.minecraft.block.Block;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.math.BlockPos;
        public class World implements IBlockAccess {
            public boolean isRemote;
            @Override public IBlockState getBlockState(BlockPos pos) { return null; }
            public int getRedstonePowerFromNeighbors(BlockPos pos) { return 0; }
            public boolean setBlockState(BlockPos pos, IBlockState state, int flags) { return true; }
            public void notifyNeighborsOfStateChange(BlockPos pos, Block block, boolean updateObservers) {}
        }
    ''',
    'net.minecraft.world.chunk.storage.ExtendedBlockStorage': '''
        package net.minecraft.world.chunk.storage;
        import net.minecraft.block.state.IBlockState;
        public class ExtendedBlockStorage {
            public boolean isEmpty() { return true; }
            public IBlockState get(int x, int y, int z) { return null; }
        }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        package net.minecraft.world.chunk;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
        public class Chunk {
            public ExtendedBlockStorage[] getBlockStorageArray() { return new ExtendedBlockStorage[16]; }
        }
    ''',
    'net.minecraft.client.multiplayer.ChunkProviderClient': '''
        package net.minecraft.client.multiplayer;
        import net.minecraft.world.chunk.Chunk;
        public class ChunkProviderClient {
            public Chunk getLoadedChunk(int x, int z) { return null; }
        }
    ''',
    'net.minecraft.client.multiplayer.WorldClient': '''
        package net.minecraft.client.multiplayer;
        public class WorldClient {
            public ChunkProviderClient getChunkProvider() { return null; }
        }
    ''',
}


TEST_DRIVER = r'''
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

import dev.froyln.liteoptimizer.boot.ParallelModelBaker;
import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.memory.BakedQuadDedup;
import dev.froyln.liteoptimizer.render.HudSpriteBatcher;
import dev.froyln.liteoptimizer.render.occlusion.SectionOpacityCache;
import dev.froyln.liteoptimizer.render.occlusion.VoxelRayTracer;
import dev.froyln.liteoptimizer.world.FastRedstoneHandler;
import dev.froyln.liteoptimizer.world.FastRedstoneSolver;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;

public class Pack8Check {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        testOcclusion();
        testHudBatcher();
        testParallelBakeAndDedup();
        testFastRedstone();
        testWeakPowerMaskParity();
        System.out.println("PASS Pack 8 unit suites: occlusion DDA/cache, HUD batcher, parallel bake & concurrent dedup, fast redstone O(V) & weak power parity");
    }

    private static void testOcclusion() {
        SectionOpacityCache cache = new SectionOpacityCache();
        // Open space: uncached sections fail open
        check(VoxelRayTracer.isBoxVisible(0.5, 65.5, 0.5, 10, 64, 0, 11, 66, 1, cache), "open uncached must be visible");

        // Build a solid stone wall at x = 5, y in [60..70], z in [-5..5]
        long[] sec = new long[64];
        for (int y = 60; y <= 70; y++) {
            for (int z = 0; z <= 10; z++) {
                int idx = ((y & 15) << 8) | ((z & 15) << 4) | 5;
                sec[idx >>> 6] |= (1L << (idx & 63));
            }
        }
        cache.putRawForTest(0, 4, 0, sec);
        cache.putRawForTest(0, 3, 0, sec);
        check(cache.isOpaque(5, 65, 5), "wall voxel opaque");
        check(!cache.isOpaque(4, 65, 5), "adjacent air voxel not opaque");
        check(!cache.isOpaque(5, -1, 5), "negative Y not opaque");
        check(!cache.isOpaque(5, 256, 5), "Y>=256 not opaque");

        // Behind wall => occluded
        check(!VoxelRayTracer.isBoxVisible(0.5, 65.5, 5.5, 10.0, 64.5, 5.0, 11.0, 66.0, 6.0, cache), "entity behind wall must be occluded");

        // Camera close to box (<= 2 blocks) => always visible
        check(VoxelRayTracer.isBoxVisible(4.5, 65.5, 5.5, 5.2, 64.5, 5.0, 6.0, 66.0, 6.0, cache), "close target must be visible");

        // Camera inside solid voxel => fail open
        check(VoxelRayTracer.isBoxVisible(5.5, 65.5, 5.5, 12.0, 64.5, 5.0, 13.0, 66.0, 6.0, cache), "camera inside solid must fail open");

        // Peeking corner: poke a hole at y = 66, z = 5? Test smaller wall allowing corner ray at z=11
        long[] smallWall = new long[64];
        for (int y = 64; y <= 66; y++) {
            int idx = ((y & 15) << 8) | (5 << 4) | 5;
            smallWall[idx >>> 6] |= (1L << (idx & 63));
        }
        cache.putRawForTest(0, 4, 0, smallWall);
        check(VoxelRayTracer.isBoxVisible(0.5, 65.5, 5.5, 10.0, 64.5, 4.5, 11.0, 66.5, 6.5, cache), "corner peek must be visible");

        // Glass / non-opaque absent from mask => visible
        cache.invalidateBlockRange(5, 64, 5, 5, 66, 5);
        check(cache.size() == 1, "invalidate removes only overlapping section");
        check(VoxelRayTracer.isBoxVisible(0.5, 65.5, 5.5, 10.0, 64.5, 5.0, 11.0, 66.0, 6.0, cache), "invalidated section fails open");
    }

    private static void testHudBatcher() {
        final List<String> ops = new ArrayList<String>();
        final int[] counts = new int[3]; // begins, quads, flushes
        HudSpriteBatcher.BatchState state = new HudSpriteBatcher.BatchState(new HudSpriteBatcher.QuadSink() {
            @Override public void begin() { counts[0]++; ops.add("BEGIN"); }
            @Override public void quad(float x, float y, int tx, int ty, int w, int h, float z) {
                counts[1]++;
                ops.add(x + "," + y + "," + tx + "," + ty + "," + w + "," + h + "," + z);
            }
            @Override public void flush() { counts[2]++; ops.add("FLUSH"); }
        });

        // Empty batch causes zero GL begins/flushes
        state.beginBatch();
        state.endBatch();
        check(counts[0] == 0 && counts[1] == 0 && counts[2] == 0, "empty batch must skip GL draw");

        // Multiple sprites in nested batch coalesce into 1 begin + 1 flush
        state.beginBatch();
        state.emit(10, 20, 16, 0, 9, 9, -90.0f);
        state.beginBatch();
        state.emit(18, 20, 52, 0, 9, 9, -90.0f);
        state.endBatch();
        check(state.isBatching() && counts[2] == 0, "nested endBatch must not flush yet");
        state.emit(26, 20, 61, 0, 9, 9, -90.0f);
        state.endBatch();
        check(!state.isBatching() && counts[0] == 1 && counts[1] == 3 && counts[2] == 1, "expected 1 begin, 3 quads, 1 flush");
        check(Math.abs(HudSpriteBatcher.UV_SCALE - (1.0f / 256.0f)) < 1e-7f, "UV scale must be 1/256");

        // resetIfNeeded recovers cleanly after aborted span
        state.beginBatch();
        state.emit(0, 0, 0, 0, 182, 22, 0.0f);
        state.resetIfNeeded();
        check(!state.isBatching() && state.getDepth() == 0 && state.getQuadCount() == 0 && counts[2] == 2, "resetIfNeeded must flush and clear depth");
    }

    private static void testParallelBakeAndDedup() throws Exception {
        final TextureAtlasSprite sprite = new TextureAtlasSprite();
        final int threads = 6;
        final int perThread = 400;
        final ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            final List<BakedQuad> out = Collections.synchronizedList(new ArrayList<BakedQuad>());
            Integer result = BakedQuadDedup.duringBake(new java.util.function.Supplier<Integer>() {
                @Override public Integer get() {
                    ParallelModelBaker.runIndexed(threads * perThread, threads, pool, new ParallelModelBaker.IndexedTask() {
                        @Override public void run(int i) {
                            int pattern = i % 10;
                            BakedQuad q = new BakedQuad(new int[] { pattern, 1, 2, 3 }, pattern % 2, EnumFacing.NORTH, sprite);
                            out.add(BakedQuadDedup.intern(q));
                        }
                    });
                    return Integer.valueOf(out.size());
                }
            });
            check(result.intValue() == threads * perThread, "all quads processed");
            Set<BakedQuad> identity = Collections.newSetFromMap(new IdentityHashMap<BakedQuad, Boolean>());
            identity.addAll(out);
            check(identity.size() == 10, "expected exactly 10 canonical BakedQuad instances, got " + identity.size());
            check(Config.LOG.infoCount == 1, "expected 1 dedup summary log");
        } finally {
            pool.shutdownNow();
        }

        // RejectedExecutionException fallback runs all indices inline
        final boolean[] seen = new boolean[40];
        Executor rejecting = new Executor() {
            @Override public void execute(Runnable r) { throw new RejectedExecutionException("full"); }
        };
        ParallelModelBaker.runIndexed(40, 4, rejecting, new ParallelModelBaker.IndexedTask() {
            @Override public void run(int i) { seen[i] = true; }
        });
        for (int i = 0; i < seen.length; i++) {
            check(seen[i], "rejected fallback missed index " + i);
        }

        // Worker exception propagation
        ExecutorService errPool = Executors.newFixedThreadPool(2);
        try {
            boolean threw = false;
            try {
                ParallelModelBaker.runIndexed(20, 2, errPool, new ParallelModelBaker.IndexedTask() {
                    @Override public void run(int i) {
                        if (i == 13) throw new IllegalStateException("boom");
                    }
                });
            } catch (IllegalStateException expected) {
                threw = "boom".equals(expected.getMessage());
            }
            check(threw, "worker exception must propagate");
        } finally {
            errPool.shutdownNow();
        }
    }

    private static final class MockWorld implements FastRedstoneSolver.WireWorld {
        final Map<Long, Integer> wires = new HashMap<Long, Integer>();
        final Set<Long> normalCubes = new HashSet<Long>();
        final Map<Long, Integer> extPower = new HashMap<Long, Integer>();
        int writeCount;
        int notifyCount;
        Runnable onNotifyHook;

        void setWire(int x, int y, int z, int p) { wires.put(FastRedstoneSolver.packPos(x, y, z), Integer.valueOf(p)); }
        void removeWire(int x, int y, int z) { wires.remove(FastRedstoneSolver.packPos(x, y, z)); }
        int wire(int x, int y, int z) { Integer v = wires.get(FastRedstoneSolver.packPos(x, y, z)); return v == null ? 0 : v.intValue(); }
        void setCube(int x, int y, int z) { normalCubes.add(FastRedstoneSolver.packPos(x, y, z)); }
        void clearCube(int x, int y, int z) { normalCubes.remove(FastRedstoneSolver.packPos(x, y, z)); }
        void setExt(int x, int y, int z, int p) {
            long k = FastRedstoneSolver.packPos(x, y, z);
            if (p <= 0) extPower.remove(k); else extPower.put(k, Integer.valueOf(p));
        }
        void resetCounts() { writeCount = 0; notifyCount = 0; }

        @Override public boolean isWire(int x, int y, int z) { return wires.containsKey(FastRedstoneSolver.packPos(x, y, z)); }
        @Override public int getWirePower(int x, int y, int z) { return wire(x, y, z); }
        @Override public boolean isNormalCube(int x, int y, int z) { return normalCubes.contains(FastRedstoneSolver.packPos(x, y, z)); }
        @Override public int getExternalPower(int x, int y, int z) {
            Integer v = extPower.get(FastRedstoneSolver.packPos(x, y, z));
            return v == null ? 0 : v.intValue();
        }
        @Override public void setWirePower(int x, int y, int z, int p) {
            writeCount++;
            wires.put(FastRedstoneSolver.packPos(x, y, z), Integer.valueOf(p));
        }
        @Override public void notifyNeighbors(int x, int y, int z) {
            notifyCount++;
            if (onNotifyHook != null) {
                Runnable r = onNotifyHook;
                onNotifyHook = null;
                r.run();
            }
        }
    }

    private static void testFastRedstone() {
        // 1. 16-block line ON and OFF: each changed wire written EXACTLY ONCE
        MockWorld w = new MockWorld();
        for (int x = 0; x < 16; x++) {
            w.setCube(x, 0, 0);
            w.setWire(x, 1, 0, 0);
        }
        w.setExt(0, 1, 0, 15);
        w.resetCounts();
        int p0 = FastRedstoneSolver.solve(w, 0, 1, 0, -1);
        check(p0 == 15, "seed power should be 15");
        check(w.writeCount == 15, "15-wire ON must perform exactly 15 writes, got " + w.writeCount);
        for (int x = 0; x < 16; x++) {
            check(w.wire(x, 1, 0) == Math.max(0, 15 - x), "line ON mismatch at x=" + x + ": " + w.wire(x, 1, 0));
        }

        // O(1) unchanged fast path
        w.resetCounts();
        check(FastRedstoneSolver.solve(w, 0, 1, 0, -1) == 15, "unchanged fast path return");
        check(w.writeCount == 0 && w.notifyCount == 0, "unchanged fast path must do 0 writes & 0 notifies");

        // Line OFF
        w.setExt(0, 1, 0, 0);
        w.resetCounts();
        FastRedstoneSolver.solve(w, 0, 1, 0, -1);
        check(w.writeCount == 15, "15-wire OFF must perform exactly 15 writes, got " + w.writeCount);
        for (int x = 0; x < 16; x++) {
            check(w.wire(x, 1, 0) == 0, "line OFF mismatch at x=" + x);
        }

        // 2. Backup power-10 source at x=15 when power-15 source at x=0 turns off
        w.setExt(0, 1, 0, 15);
        w.setExt(15, 1, 0, 10);
        FastRedstoneSolver.solve(w, 0, 1, 0, -1);
        FastRedstoneSolver.solve(w, 15, 1, 0, -1);
        w.setExt(0, 1, 0, 0);
        FastRedstoneSolver.solve(w, 0, 1, 0, -1);
        for (int x = 0; x < 16; x++) {
            int expected = Math.max(0, 10 - (15 - x));
            check(w.wire(x, 1, 0) == expected, "backup source mismatch at x=" + x + ": " + w.wire(x, 1, 0) + " vs " + expected);
        }

        // 3. Glowstone one-way vertical diode: conducts UP, blocks DOWN
        MockWorld g = new MockWorld();
        g.setCube(0, 0, 0);
        g.setWire(0, 1, 0, 0);
        // (1, 1, 0) is glowstone (NOT in normalCubes!)
        g.setWire(1, 2, 0, 0);
        g.setExt(0, 1, 0, 15);
        FastRedstoneSolver.solve(g, 0, 1, 0, -1);
        check(g.wire(1, 2, 0) == 14, "glowstone must conduct UP, got " + g.wire(1, 2, 0));
        // Now flip: power top wire only -> must NOT conduct down through glowstone
        g.setExt(0, 1, 0, 0);
        FastRedstoneSolver.solve(g, 0, 1, 0, -1);
        check(g.wire(0, 1, 0) == 0 && g.wire(1, 2, 0) == 0, "glowstone reset failed");
        g.setExt(1, 2, 0, 15);
        FastRedstoneSolver.solve(g, 1, 2, 0, -1);
        check(g.wire(0, 1, 0) == 0, "glowstone must block DOWN conduction, got " + g.wire(0, 1, 0));
        // Replace glowstone with normal cube -> now DOES conduct down
        g.setCube(1, 1, 0);
        FastRedstoneSolver.solve(g, 0, 1, 0, -1);
        check(g.wire(0, 1, 0) == 14, "normal cube must conduct DOWN, got " + g.wire(0, 1, 0));

        // 4. Wire removal splits a line
        MockWorld r = new MockWorld();
        for (int x = 0; x < 6; x++) {
            r.setCube(x, 0, 0);
            r.setWire(x, 1, 0, 15 - x);
        }
        r.setExt(0, 1, 0, 15);
        r.removeWire(2, 1, 0);
        FastRedstoneSolver.solve(r, 2, 1, 0, 13);
        check(r.wire(0, 1, 0) == 15 && r.wire(1, 1, 0) == 14, "upstream side intact after break");
        check(r.wire(3, 1, 0) == 0 && r.wire(4, 1, 0) == 0 && r.wire(5, 1, 0) == 0, "downstream side depowered after break");

        // 5. Solid block placed above lower wire cuts upward connection
        MockWorld cut = new MockWorld();
        cut.setCube(0, 0, 0);
        cut.setWire(0, 1, 0, 15);
        cut.setCube(1, 1, 0);
        cut.setWire(1, 2, 0, 14);
        cut.setExt(0, 1, 0, 15);
        cut.setCube(0, 2, 0);
        FastRedstoneSolver.solve(cut, 1, 2, 0, -1);
        check(cut.wire(1, 2, 0) == 0, "solid block above lower wire must cut upward feed");

        // 6. Reentrant update inside Phase 3 notifyNeighbors
        final MockWorld re = new MockWorld();
        for (int x = 0; x < 4; x++) {
            re.setCube(x, 0, 0);
            re.setWire(x, 1, 0, 0);
        }
        re.setCube(0, 0, 5);
        re.setWire(0, 1, 5, 0);
        re.setCube(1, 0, 5);
        re.setWire(1, 1, 5, 0);
        re.setExt(0, 1, 0, 15);
        re.onNotifyHook = new Runnable() {
            @Override public void run() {
                re.setExt(0, 1, 5, 8);
                FastRedstoneSolver.solve(re, 0, 1, 5, -1);
            }
        };
        FastRedstoneSolver.solve(re, 0, 1, 0, -1);
        check(re.wire(3, 1, 0) == 12 && re.wire(1, 1, 5) == 7, "reentrant solve must isolate both networks");
    }

    private static void testWeakPowerMaskParity() {
        EnumFacing[] horizontals = { EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.NORTH, EnumFacing.EAST };
        for (int mask = 0; mask < 16; mask++) {
            EnumSet<EnumFacing> set = EnumSet.noneOf(EnumFacing.class);
            for (EnumFacing d : horizontals) {
                if ((mask & (1 << d.getHorizontalIndex())) != 0) {
                    set.add(d);
                }
            }
            for (EnumFacing side : horizontals) {
                boolean vanilla = set.isEmpty()
                    || (set.contains(side) && !set.contains(side.rotateYCCW()) && !set.contains(side.rotateY()));
                boolean fast = FastRedstoneHandler.matchesWeakPowerMask(
                    mask, side.getHorizontalIndex(), side.rotateYCCW().getHorizontalIndex(), side.rotateY().getHorizontalIndex());
                check(vanilla == fast, "weak power mismatch mask=" + mask + " side=" + side);
            }
        }
    }
}
'''


def check_wiring_and_locales():
    opt_text = (JAVA / 'dev/froyln/liteoptimizer/config/Option.java').read_text(encoding='utf-8')
    entries = re.findall(r'^\s+[A-Z0-9_]+\("([^"]+)",\s*(?:[A-Z]+|null),\s*(true|false),', opt_text, re.MULTILINE)
    assert len(entries) >= 70, f'Expected at least 70 Option entries, found {len(entries)}'
    false_opts = [k for k, v in entries if v == 'false']
    assert not false_opts, f'Options still defaulting false: {false_opts}'

    mj = json.loads((RESOURCES / 'mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    expected_common = [
        'world.high_entity_tick.ClassInheritanceMultiMapAccessMixin',
        'world.high_entity_tick.WorldEntityQueryMixin',
        'world.high_entity_tick.ChunkEntitySliceMixin',
        'world.high_entity_tick.EntityTrackerEntryFastMixin',
        'world.high_entity_tick.EntityItemFastMixin',
        'world.high_entity_tick.EntityXPOrbFastMixin',
        'world.fast_redstone.BlockRedstoneWireMixin',
    ]
    expected_client = [
        'render.occlusion_culling.RenderGlobalOcclusionMixin',
        'render.occlusion_culling.RenderManagerOcclusionMixin',
        'render.occlusion_culling.TileEntityOcclusionMixin',
        'render.hud_batching.GuiSpriteBatchMixin',
        'render.hud_batching.GuiIngameBatchMixin',
        'render.hud_batching.GuiBossOverlayBatchMixin',
        'boot.parallel_model_bake.ModelBakeryBakeMixin',
    ]
    for m in expected_common:
        assert m in mj['mixins'], f'Missing common mixin: {m}'
    for m in expected_client:
        assert m in mj['client'], f'Missing client mixin: {m}'

    pages = (JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text(encoding='utf-8')
    for enum_name, key in (
        ('OCCLUSION_CULLING', 'occlusion_culling'),
        ('HUD_BATCHING', 'hud_batching'),
        ('PARALLEL_MODEL_BAKE', 'parallel_model_bake'),
        ('HIGH_ENTITY_TICK', 'high_entity_tick'),
        ('FAST_REDSTONE', 'fast_redstone'),
    ):
        assert f'Option.{enum_name}' in pages, f'Missing UI toggle for {enum_name}'
        for locale in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
            txt = (RESOURCES / 'assets/sodium/lang' / locale).read_text(encoding='utf-8')
            assert f'liteoptimizer.options.{key}.name=' in txt, f'Missing {key}.name in {locale}'
            assert f'liteoptimizer.options.{key}.tooltip=' in txt, f'Missing {key}.tooltip in {locale}'
    print(f'PASS Pack 8 wiring & locales: {len(entries)}/{len(entries)} Option defaults true, 14 mixins, 5 UI toggles, 3 locales')


def main():
    check_wiring_and_locales()
    fastutil = find_fastutil_jar()
    java_home = os.environ.get('JAVA_HOME', '/usr/lib/jvm/java-8-openjdk')
    javac = str(Path(java_home) / 'bin/javac')
    java_bin = str(Path(java_home) / 'bin/java')
    if not Path(javac).exists():
        javac, java_bin = 'javac', 'java'

    sources = [
        JAVA / 'dev/froyln/liteoptimizer/render/occlusion/VoxelRayTracer.java',
        JAVA / 'dev/froyln/liteoptimizer/render/occlusion/SectionOpacityCache.java',
        JAVA / 'dev/froyln/liteoptimizer/render/HudSpriteBatcher.java',
        JAVA / 'dev/froyln/liteoptimizer/boot/BootScheduler.java',
        JAVA / 'dev/froyln/liteoptimizer/boot/ParallelModelBaker.java',
        JAVA / 'dev/froyln/liteoptimizer/memory/BakedQuadDedup.java',
        JAVA / 'dev/froyln/liteoptimizer/world/IRedstoneWireAccess.java',
        JAVA / 'dev/froyln/liteoptimizer/world/FastRedstoneSolver.java',
        JAVA / 'dev/froyln/liteoptimizer/world/FastRedstoneHandler.java',
    ]

    with tempfile.TemporaryDirectory() as td:
        tmp = Path(td)
        src_dir = tmp / 'src'
        out_dir = tmp / 'out'
        out_dir.mkdir()
        stub_files = []
        for fqcn, body in STUBS.items():
            p = src_dir / (fqcn.replace('.', '/') + '.java')
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(body, encoding='utf-8')
            stub_files.append(str(p))
        driver = src_dir / 'Pack8Check.java'
        driver.write_text(TEST_DRIVER, encoding='utf-8')

        cmd = [javac, '-cp', fastutil, '-d', str(out_dir)] + stub_files + [str(s) for s in sources] + [str(driver)]
        res = subprocess.run(cmd, capture_output=True, text=True)
        if res.returncode != 0:
            raise RuntimeError(f'javac failed:\n{res.stdout}\n{res.stderr}')

        run_cp = f'{out_dir}{os.pathsep}{fastutil}'
        res = subprocess.run([java_bin, '-ea', '-cp', run_cp, 'Pack8Check'], capture_output=True, text=True)
        if res.returncode != 0:
            raise RuntimeError(f'Pack8Check failed:\n{res.stdout}\n{res.stderr}')
        print(res.stdout.strip())


if __name__ == '__main__':
    main()
