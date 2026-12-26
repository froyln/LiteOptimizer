#!/usr/bin/env python3
"""Warmed-up JVM benchmark comparing:
  1. Vanilla World.checkLightFor-style BFS (per-voxel position object + virtual facing/chunk lookup)
  2. mod-newlight-style virtual-lookup BFS (pooled long queues, virtual IChunk/EnumFacing/chunk-map
     lookup per neighbor, plus the cost of forcing ExtendedBlockStorage.isEmpty() == false globally)
  3. StarlightCore (16-level descending buckets, 29-bit packed int entries, direct byte[] nibbles,
     honest ExtendedBlockStorage.isEmpty())
"""

import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'

BENCH_JAVA = r'''
import dev.froyln.liteoptimizer.world.starlight.StarlightBatchQueue;
import dev.froyln.liteoptimizer.world.starlight.StarlightCore;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;

public final class StarlightBench {
    enum Facing {
        WEST(-1, 0, 0), EAST(1, 0, 0), DOWN(0, -1, 0), UP(0, 1, 0), NORTH(0, 0, -1), SOUTH(0, 0, 1);
        final int dx, dy, dz;
        Facing(int dx, int dy, int dz) { this.dx = dx; this.dy = dy; this.dz = dz; }
        static final Facing[] VALUES = values();
    }

    static final class Pos {
        final int x, y, z;
        Pos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    }

    static final class ChunkData {
        final int cx, cz;
        final byte[][] blockLight = new byte[16][2048];
        final byte[][] skyLight = new byte[16][2048];
        final byte[][] opacity = new byte[16][4096];
        final byte[][] emission = new byte[16][4096];
        final int[] heightMap = new int[256];
        final boolean[] actuallyEmpty = new boolean[16];

        ChunkData(int cx, int cz) {
            this.cx = cx;
            this.cz = cz;
            Arrays.fill(actuallyEmpty, true);
        }

        int getOpacity(int lx, int y, int lz) {
            return opacity[y >> 4][((y & 15) << 8) | (lz << 4) | lx] & 0xFF;
        }
        int getEmission(int lx, int y, int lz) {
            return emission[y >> 4][((y & 15) << 8) | (lz << 4) | lx] & 0xFF;
        }
        int getLight(boolean sky, int lx, int y, int lz) {
            return StarlightCore.getNibble((sky ? skyLight : blockLight)[y >> 4], lx, y & 15, lz);
        }
        void setLight(boolean sky, int lx, int y, int lz, int v) {
            StarlightCore.setNibble((sky ? skyLight : blockLight)[y >> 4], lx, y & 15, lz, v);
        }
        void setBlock(int lx, int y, int lz, int op, int em) {
            int sy = y >> 4;
            int idx = ((y & 15) << 8) | (lz << 4) | lx;
            opacity[sy][idx] = (byte) op;
            emission[sy][idx] = (byte) em;
            if (op != 0 || em != 0) actuallyEmpty[sy] = false;
            int col = (lz << 4) | lx;
            int h = 0;
            for (int yy = 255; yy >= 0; yy--) {
                if (getOpacity(lx, yy, lz) != 0) { h = yy + 1; break; }
            }
            heightMap[col] = h;
        }
        void resetLight() {
            for (int sy = 0; sy < 16; sy++) {
                Arrays.fill(blockLight[sy], (byte) 0);
                Arrays.fill(skyLight[sy], (byte) 0);
            }
        }
    }

    static final class WorldState {
        final ChunkData[][] grid = new ChunkData[5][5];
        final HashMap<Long, ChunkData> map = new HashMap<Long, ChunkData>();

        WorldState() {
            for (int cx = 0; cx < 5; cx++) {
                for (int cz = 0; cz < 5; cz++) {
                    ChunkData c = new ChunkData(cx, cz);
                    grid[cx][cz] = c;
                    map.put(chunkKey(cx, cz), c);
                }
            }
            // Floor at y=60, roof slab at y=80 across center 3x3 chunks
            for (int x = 16; x < 64; x++) {
                for (int z = 16; z < 64; z++) {
                    setBlock(x, 60, z, 15, 0);
                    setBlock(x, 80, z, 15, 0);
                }
            }
            // Populate initial skylight
            for (int cx = 0; cx < 5; cx++) {
                for (int cz = 0; cz < 5; cz++) {
                    ChunkData c = grid[cx][cz];
                    for (int lx = 0; lx < 16; lx++) {
                        for (int lz = 0; lz < 16; lz++) {
                            int h = c.heightMap[(lz << 4) | lx];
                            for (int y = h; y < 256; y++) c.setLight(true, lx, y, lz, 15);
                        }
                    }
                }
            }
        }

        static long chunkKey(int cx, int cz) { return (((long) cx) << 32) | (cz & 0xFFFFFFFFL); }

        ChunkData getChunkMap(int x, int z) { return map.get(chunkKey(x >> 4, z >> 4)); }

        void setBlock(int x, int y, int z, int op, int em) {
            grid[x >> 4][z >> 4].setBlock(x & 15, y, z & 15, op, em);
        }

        void resetLight() {
            for (int cx = 0; cx < 5; cx++)
                for (int cz = 0; cz < 5; cz++) {
                    ChunkData c = grid[cx][cz];
                    c.resetLight();
                    for (int lx = 0; lx < 16; lx++)
                        for (int lz = 0; lz < 16; lz++) {
                            int h = c.heightMap[(lz << 4) | lx];
                            for (int y = h; y < 256; y++) c.setLight(true, lx, y, lz, 15);
                        }
                }
        }

        int effOp(int x, int y, int z) {
            ChunkData c = grid[x >> 4][z >> 4];
            int op = c.getOpacity(x & 15, y, z & 15);
            if (op >= 15 && c.getEmission(x & 15, y, z & 15) > 0) return 1;
            return op < 1 ? 1 : op;
        }
        int baseLight(boolean sky, int x, int y, int z) {
            ChunkData c = grid[x >> 4][z >> 4];
            if (sky) return y >= c.heightMap[((z & 15) << 4) | (x & 15)] ? 15 : 0;
            return c.getEmission(x & 15, y, z & 15);
        }
        int getLight(boolean sky, int x, int y, int z) {
            return grid[x >> 4][z >> 4].getLight(sky, x & 15, y, z & 15);
        }
        void setLight(boolean sky, int x, int y, int z, int v) {
            grid[x >> 4][z >> 4].setLight(sky, x & 15, y, z & 15, v);
        }
    }

    // 1. Vanilla-style BFS with BlockPos allocations and HashMap chunk lookup per voxel
    static int vanillaUpdate(WorldState w, boolean sky, int sx, int sy, int sz) {
        int checksum = 0;
        ArrayDeque<Pos> dark = new ArrayDeque<Pos>();
        ArrayDeque<Pos> bright = new ArrayDeque<Pos>();
        int oldV = w.getLight(sky, sx, sy, sz);
        int raw = w.baseLight(sky, sx, sy, sz);
        int selfAtten = w.effOp(sx, sy, sz);
        if (selfAtten < 15) {
            for (Facing f : Facing.VALUES) {
                int nx = sx + f.dx, ny = sy + f.dy, nz = sz + f.dz;
                if (nx < 0 || nx >= 80 || ny < 0 || ny >= 256 || nz < 0 || nz >= 80) continue;
                ChunkData c = w.getChunkMap(nx, nz);
                int cand = c.getLight(sky, nx & 15, ny, nz & 15) - selfAtten;
                if (cand > raw) raw = cand;
            }
        }
        if (raw < oldV) {
            dark.add(new Pos(sx, sy, sz));
            w.setLight(sky, sx, sy, sz, 0);
        } else if (raw > oldV) {
            w.setLight(sky, sx, sy, sz, raw);
            bright.add(new Pos(sx, sy, sz));
        }
        while (!dark.isEmpty()) {
            Pos p = dark.poll();
            int curOld = oldV;
            for (Facing f : Facing.VALUES) {
                int nx = p.x + f.dx, ny = p.y + f.dy, nz = p.z + f.dz;
                if (nx < 0 || nx >= 80 || ny < 0 || ny >= 256 || nz < 0 || nz >= 80) continue;
                ChunkData c = w.getChunkMap(nx, nz);
                int nv = c.getLight(sky, nx & 15, ny, nz & 15);
                if (nv == 0) continue;
                if (nv < curOld) {
                    c.setLight(sky, nx & 15, ny, nz & 15, 0);
                    dark.add(new Pos(nx, ny, nz));
                    checksum += nv;
                } else {
                    bright.add(new Pos(nx, ny, nz));
                }
            }
            if (curOld > 1) curOld--; // approximate vanilla depth bound
        }
        while (!bright.isEmpty()) {
            Pos p = bright.poll();
            ChunkData cp = w.getChunkMap(p.x, p.z);
            int lv = cp.getLight(sky, p.x & 15, p.y, p.z & 15);
            if (lv <= 1) continue;
            for (Facing f : Facing.VALUES) {
                int nx = p.x + f.dx, ny = p.y + f.dy, nz = p.z + f.dz;
                if (nx < 0 || nx >= 80 || ny < 0 || ny >= 256 || nz < 0 || nz >= 80) continue;
                ChunkData c = w.getChunkMap(nx, nz);
                int att = c.getOpacity(nx & 15, ny, nz & 15);
                if (att < 1) att = 1;
                if (att >= 15) continue;
                int next = lv - att;
                int cur = c.getLight(sky, nx & 15, ny, nz & 15);
                if (next > cur) {
                    c.setLight(sky, nx & 15, ny, nz & 15, next);
                    bright.add(new Pos(nx, ny, nz));
                    checksum += next;
                }
            }
        }
        return checksum;
    }

    // 2. mod-newlight-style: pooled primitive long queues, but virtual EnumFacing + HashMap chunk lookup per neighbor
    static final class NewLightModel {
        long[] darkQ = new long[4096];
        long[] brightQ = new long[4096];
        int darkHead, darkTail, brightHead, brightTail;

        private void pushDark(long v) {
            if (darkTail == darkQ.length) darkQ = Arrays.copyOf(darkQ, darkQ.length << 1);
            darkQ[darkTail++] = v;
        }
        private void pushBright(long v) {
            if (brightTail == brightQ.length) brightQ = Arrays.copyOf(brightQ, brightQ.length << 1);
            brightQ[brightTail++] = v;
        }
        static long pack(int x, int y, int z, int v) {
            return ((long) (x & 0x3FFFFF) << 38) | ((long) (z & 0x3FFFFF) << 16) | ((long) (y & 0xFF) << 8) | (v & 0xF);
        }

        int update(WorldState w, boolean sky, int sx, int sy, int sz) {
            darkHead = darkTail = brightHead = brightTail = 0;
            int checksum = 0;
            ChunkData sc = w.getChunkMap(sx, sz);
            int oldV = sc.getLight(sky, sx & 15, sy, sz & 15);
            int newV = w.baseLight(sky, sx, sy, sz);
            int selfAtt = w.effOp(sx, sy, sz);
            if (selfAtt < 15) {
                for (Facing f : Facing.VALUES) {
                    int nx = sx + f.dx, ny = sy + f.dy, nz = sz + f.dz;
                    if (nx < 0 || nx >= 80 || ny < 0 || ny >= 256 || nz < 0 || nz >= 80) continue;
                    ChunkData nc = w.getChunkMap(nx, nz);
                    int cand = nc.getLight(sky, nx & 15, ny, nz & 15) - selfAtt;
                    if (cand > newV) newV = cand;
                }
            }
            if (newV < oldV) {
                sc.setLight(sky, sx & 15, sy, sz & 15, 0);
                pushDark(pack(sx, sy, sz, oldV));
                if (newV > 0) pushBright(pack(sx, sy, sz, newV));
            } else if (newV > oldV) {
                sc.setLight(sky, sx & 15, sy, sz & 15, newV);
                pushBright(pack(sx, sy, sz, newV));
            }
            while (darkHead < darkTail) {
                long e = darkQ[darkHead++];
                int x = (int) ((e >>> 38) & 0x3FFFFF);
                int z = (int) ((e >>> 16) & 0x3FFFFF);
                int y = (int) ((e >>> 8) & 0xFF);
                int oldL = (int) (e & 0xF);
                ChunkData selfC = w.getChunkMap(x, z);
                int selfBase = w.baseLight(sky, x, y, z);
                if (selfBase > 0) {
                    selfC.setLight(sky, x & 15, y, z & 15, selfBase);
                    pushBright(pack(x, y, z, selfBase));
                }
                for (Facing f : Facing.VALUES) {
                    int nx = x + f.dx, ny = y + f.dy, nz = z + f.dz;
                    if (nx < 0 || nx >= 80 || ny < 0 || ny >= 256 || nz < 0 || nz >= 80) continue;
                    ChunkData nc = w.getChunkMap(nx, nz);
                    int nv = nc.getLight(sky, nx & 15, ny, nz & 15);
                    if (nv == 0) continue;
                    if (nv < oldL) {
                        nc.setLight(sky, nx & 15, ny, nz & 15, 0);
                        pushDark(pack(nx, ny, nz, nv));
                        checksum += nv;
                    } else if (nv > 1) {
                        pushBright(pack(nx, ny, nz, nv));
                    }
                }
            }
            while (brightHead < brightTail) {
                long e = brightQ[brightHead++];
                int x = (int) ((e >>> 38) & 0x3FFFFF);
                int z = (int) ((e >>> 16) & 0x3FFFFF);
                int y = (int) ((e >>> 8) & 0xFF);
                int lv = (int) (e & 0xF);
                ChunkData selfC = w.getChunkMap(x, z);
                if (selfC.getLight(sky, x & 15, y, z & 15) != lv) continue;
                for (Facing f : Facing.VALUES) {
                    int nx = x + f.dx, ny = y + f.dy, nz = z + f.dz;
                    if (nx < 0 || nx >= 80 || ny < 0 || ny >= 256 || nz < 0 || nz >= 80) continue;
                    ChunkData nc = w.getChunkMap(nx, nz);
                    int op = nc.getOpacity(nx & 15, ny, nz & 15);
                    if (op >= 15 && nc.getEmission(nx & 15, ny, nz & 15) > 0) op = 1;
                    if (op < 1) op = 1;
                    if (op >= 15) continue;
                    int next = lv - op;
                    if (next > nc.getLight(sky, nx & 15, ny, nz & 15)) {
                        nc.setLight(sky, nx & 15, ny, nz & 15, next);
                        if (next > 1) pushBright(pack(nx, ny, nz, next));
                        checksum += next;
                    }
                }
            }
            return checksum;
        }
    }

    // 3. StarlightCore backed by direct cached 5x5 ChunkData + byte[] nibble references
    static final class StarlightAdapter implements StarlightCore.LightGrid {
        final StarlightCore core = new StarlightCore();
        final ChunkData[] chunks = new ChunkData[25];
        final byte[][] lightData = new byte[25 * 16][];
        final byte[][] opData = new byte[25 * 16][];
        final byte[][] emData = new byte[25 * 16][];

        void bind(WorldState w, boolean sky) {
            for (int cx = 0; cx < 5; cx++) {
                for (int cz = 0; cz < 5; cz++) {
                    int ci = cx * 5 + cz;
                    ChunkData c = w.grid[cx][cz];
                    chunks[ci] = c;
                    int base = ci << 4;
                    for (int sy = 0; sy < 16; sy++) {
                        lightData[base | sy] = (sky ? c.skyLight : c.blockLight)[sy];
                        opData[base | sy] = c.opacity[sy];
                        emData[base | sy] = c.emission[sy];
                    }
                }
            }
        }

        @Override public boolean isLoaded(int gx, int gz) { return true; }
        @Override public int getLight(int gx, int y, int gz) {
            int slot = (((gx >> 4) * 5 + (gz >> 4)) << 4) | (y >> 4);
            return StarlightCore.getNibble(lightData[slot], gx & 15, y & 15, gz & 15);
        }
        @Override public void setLight(int gx, int y, int gz, int v) {
            int slot = (((gx >> 4) * 5 + (gz >> 4)) << 4) | (y >> 4);
            StarlightCore.setNibble(lightData[slot], gx & 15, y & 15, gz & 15, v);
        }
        @Override public int getEffectiveOpacity(int gx, int y, int gz) {
            int slot = (((gx >> 4) * 5 + (gz >> 4)) << 4) | (y >> 4);
            int idx = ((y & 15) << 8) | ((gz & 15) << 4) | (gx & 15);
            int op = opData[slot][idx] & 0xFF;
            if (op >= 15 && (emData[slot][idx] & 0xFF) > 0) return 1;
            return op < 1 ? 1 : op;
        }
        @Override public int getBaseLight(int gx, int y, int gz, boolean sky) {
            int ci = (gx >> 4) * 5 + (gz >> 4);
            if (sky) return y >= chunks[ci].heightMap[((gz & 15) << 4) | (gx & 15)] ? 15 : 0;
            int slot = (ci << 4) | (y >> 4);
            return emData[slot][((y & 15) << 8) | ((gz & 15) << 4) | (gx & 15)] & 0xFF;
        }
    }

    static double median(double[] arr) {
        double[] copy = arr.clone();
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    static double min(double[] arr) {
        double m = arr[0];
        for (double v : arr) if (v < m) m = v;
        return m;
    }

    static long runTorchStorm(WorldState w, int mode, NewLightModel nl, StarlightAdapter sl) {
        long cs = 0;
        int[][] pts = {{31, 61, 31}, {32, 61, 32}, {35, 61, 30}, {28, 61, 36}, {40, 61, 40}, {33, 61, 45}};
        if (mode == 2) sl.bind(w, false);
        for (int round = 0; round < 6; round++) {
            for (int[] p : pts) {
                w.setBlock(p[0], p[1], p[2], 0, 14);
                if (mode == 0) cs += vanillaUpdate(w, false, p[0], p[1], p[2]);
                else if (mode == 1) cs += nl.update(w, false, p[0], p[1], p[2]);
                else { sl.core.queueSeed(p[0], p[1], p[2]); sl.core.propagate(sl, false); }
            }
            for (int[] p : pts) {
                w.setBlock(p[0], p[1], p[2], 0, 0);
                if (mode == 0) cs += vanillaUpdate(w, false, p[0], p[1], p[2]);
                else if (mode == 1) cs += nl.update(w, false, p[0], p[1], p[2]);
                else { sl.core.queueSeed(p[0], p[1], p[2]); sl.core.propagate(sl, false); }
            }
        }
        return cs + w.getLight(false, 31, 61, 31);
    }

    static long runSkyColumns(WorldState w, int mode, NewLightModel nl, StarlightAdapter sl) {
        long cs = 0;
        if (mode == 2) sl.bind(w, true);
        for (int i = 0; i < 4; i++) {
            int bx = 30 + i * 2;
            int bz = 30 + i * 2;
            w.setBlock(bx, 80, bz, 0, 0);
            if (mode == 0) {
                for (int y = 61; y <= 80; y++) cs += vanillaUpdate(w, true, bx, y, bz);
            } else if (mode == 1) {
                for (int y = 61; y <= 80; y++) cs += nl.update(w, true, bx, y, bz);
            } else {
                for (int y = 61; y <= 80; y++) sl.core.queueSeed(bx, y, bz);
                sl.core.propagate(sl, true);
            }
            w.setBlock(bx, 80, bz, 15, 0);
            if (mode == 0) {
                for (int y = 61; y <= 80; y++) cs += vanillaUpdate(w, true, bx, y, bz);
            } else if (mode == 1) {
                for (int y = 61; y <= 80; y++) cs += nl.update(w, true, bx, y, bz);
            } else {
                for (int y = 61; y <= 80; y++) sl.core.queueSeed(bx, y, bz);
                sl.core.propagate(sl, true);
            }
        }
        return cs + w.getLight(true, 31, 70, 31);
    }

    static long runBurst64(WorldState w, int mode, NewLightModel nl, StarlightAdapter sl) {
        long cs = 0;
        if (mode >= 2) sl.bind(w, false);
        StarlightBatchQueue bq = new StarlightBatchQueue();
        for (int i = 0; i < 64; i++) {
            int x = 28 + (i & 7);
            int z = 28 + ((i >> 3) & 7);
            w.setBlock(x, 61, z, 0, 14);
        }
        for (int i = 0; i < 64; i++) {
            int x = 28 + (i & 7);
            int z = 28 + ((i >> 3) & 7);
            if (mode == 0) cs += vanillaUpdate(w, false, x, 61, z);
            else if (mode == 1) cs += nl.update(w, false, x, 61, z);
            else if (mode == 2) { sl.core.queueSeed(x, 61, z); sl.core.propagate(sl, false); }
            else bq.enqueue(false, x, 61, z);
        }
        if (mode == 3) {
            bq.drain(new StarlightBatchQueue.ClusterConsumer() {
                @Override public void accept(boolean sky, int cx, int cz, int[] bx, int[] by, int[] bz, int count) {
                    for (int i = 0; i < count; i++) sl.core.queueSeed(bx[i], by[i], bz[i]);
                    sl.core.propagate(sl, sky);
                }
            });
        }
        for (int i = 0; i < 64; i++) {
            int x = 28 + (i & 7);
            int z = 28 + ((i >> 3) & 7);
            w.setBlock(x, 61, z, 0, 0);
        }
        for (int i = 0; i < 64; i++) {
            int x = 28 + (i & 7);
            int z = 28 + ((i >> 3) & 7);
            if (mode == 0) cs += vanillaUpdate(w, false, x, 61, z);
            else if (mode == 1) cs += nl.update(w, false, x, 61, z);
            else if (mode == 2) { sl.core.queueSeed(x, 61, z); sl.core.propagate(sl, false); }
            else bq.enqueue(false, x, 61, z);
        }
        if (mode == 3) {
            bq.drain(new StarlightBatchQueue.ClusterConsumer() {
                @Override public void accept(boolean sky, int cx, int cz, int[] bx, int[] by, int[] bz, int count) {
                    for (int i = 0; i < count; i++) sl.core.queueSeed(bx[i], by[i], bz[i]);
                    sl.core.propagate(sl, sky);
                }
            });
        }
        return cs + w.getLight(false, 31, 61, 31);
    }

    static long scanEmptySections(WorldState w, boolean forceNotEmpty) {
        long sum = 0;
        for (int iter = 0; iter < 4000; iter++) {
            for (int cx = 0; cx < 5; cx++) {
                for (int cz = 0; cz < 5; cz++) {
                    ChunkData c = w.grid[cx][cz];
                    for (int sy = 0; sy < 16; sy++) {
                        if (!forceNotEmpty && c.actuallyEmpty[sy]) continue;
                        byte[] op = c.opacity[sy];
                        for (int i = 0; i < 4096; i += 4) sum += op[i];
                    }
                }
            }
        }
        return sum;
    }

    public static void main(String[] args) {
        WorldState w = new WorldState();
        NewLightModel nl = new NewLightModel();
        StarlightAdapter sl = new StarlightAdapter();
        long sink = 0;

        // Warmup
        for (int i = 0; i < 5; i++) {
            for (int m = 0; m < 3; m++) {
                w.resetLight();
                sink += runTorchStorm(w, m, nl, sl);
                w.resetLight();
                sink += runSkyColumns(w, m, nl, sl);
            }
            for (int m = 0; m < 4; m++) {
                w.resetLight();
                sink += runBurst64(w, m, nl, sl);
            }
        }

        int reps = 9;
        double[][] torchMs = new double[3][reps];
        double[][] skyMs = new double[3][reps];
        double[][] burstMs = new double[4][reps];
        String[] names = {"vanilla-style", "newlight-style", "StarlightCore", "Starlight v2"};

        for (int r = 0; r < reps; r++) {
            for (int m = 0; m < 3; m++) {
                w.resetLight();
                long t0 = System.nanoTime();
                sink += runTorchStorm(w, m, nl, sl);
                torchMs[m][r] = (System.nanoTime() - t0) / 1e6;

                w.resetLight();
                long t1 = System.nanoTime();
                sink += runSkyColumns(w, m, nl, sl);
                skyMs[m][r] = (System.nanoTime() - t1) / 1e6;
            }
            for (int m = 0; m < 4; m++) {
                w.resetLight();
                long t2 = System.nanoTime();
                sink += runBurst64(w, m, nl, sl);
                burstMs[m][r] = (System.nanoTime() - t2) / 1e6;
            }
        }

        System.out.println("=== Torch place/break storm (72 updates across 3x3 chunk borders) ===");
        for (int m = 0; m < 3; m++) {
            System.out.printf("  %-15s median=%6.2f ms  min=%6.2f ms%n", names[m], median(torchMs[m]), min(torchMs[m]));
        }
        System.out.printf("  StarlightCore speedup: %.2fx vs vanilla-style, %.2fx vs newlight-style%n",
                median(torchMs[0]) / median(torchMs[2]), median(torchMs[1]) / median(torchMs[2]));

        System.out.println("=== Skylight roof open/close columns (8 batched columns, 160 voxels) ===");
        for (int m = 0; m < 3; m++) {
            System.out.printf("  %-15s median=%6.2f ms  min=%6.2f ms%n", names[m], median(skyMs[m]), min(skyMs[m]));
        }
        System.out.printf("  StarlightCore speedup: %.2fx vs vanilla-style, %.2fx vs newlight-style%n",
                median(skyMs[0]) / median(skyMs[2]), median(skyMs[1]) / median(skyMs[2]));

        System.out.println("=== 64-block TNT/piston light burst (64 place + 64 break) ===");
        for (int m = 0; m < 4; m++) {
            System.out.printf("  %-15s median=%6.2f ms  min=%6.2f ms%n", names[m], median(burstMs[m]), min(burstMs[m]));
        }
        System.out.printf("  Starlight v2 speedup: %.2fx vs vanilla-style, %.2fx vs newlight-style, %.2fx vs sync Starlight%n",
                median(burstMs[0]) / median(burstMs[3]),
                median(burstMs[1]) / median(burstMs[3]),
                median(burstMs[2]) / median(burstMs[3]));

        // Empty-section scan benchmark (honest isEmpty() vs mod-newlight forced false)
        double[] emptyHonest = new double[5];
        double[] emptyForced = new double[5];
        for (int i = 0; i < 3; i++) {
            sink += scanEmptySections(w, false);
            sink += scanEmptySections(w, true);
        }
        for (int i = 0; i < 5; i++) {
            long t0 = System.nanoTime();
            sink += scanEmptySections(w, false);
            emptyHonest[i] = (System.nanoTime() - t0) / 1e6;
            long t1 = System.nanoTime();
            sink += scanEmptySections(w, true);
            emptyForced[i] = (System.nanoTime() - t1) / 1e6;
        }
        System.out.println("=== Empty-section scan (4000x 5x5 chunks, 14/16 sections empty) ===");
        System.out.printf("  newlight forced false: median=%6.2f ms  min=%6.2f ms%n", median(emptyForced), min(emptyForced));
        System.out.printf("  Starlight honest true: median=%6.2f ms  min=%6.2f ms  (%.2fx faster)%n",
                median(emptyHonest), min(emptyHonest), median(emptyForced) / median(emptyHonest));
        System.out.println("(sink=" + sink + ")");
    }
}
'''


def main():
    with tempfile.TemporaryDirectory() as tmp:
        tdir = Path(tmp)
        bench = tdir / 'StarlightBench.java'
        bench.write_text(BENCH_JAVA, encoding='utf-8')
        out = tdir / 'classes'
        out.mkdir()
        starlight = str(JAVA / 'dev/froyln/liteoptimizer/world/starlight/StarlightCore.java')
        batch_queue = str(JAVA / 'dev/froyln/liteoptimizer/world/starlight/StarlightBatchQueue.java')
        subprocess.run(['javac', '-source', '8', '-target', '8', '-d', str(out), starlight, batch_queue, str(bench)], check=True)
        subprocess.run(['java', '-cp', str(out), 'StarlightBench'], check=True)


if __name__ == '__main__':
    main()
