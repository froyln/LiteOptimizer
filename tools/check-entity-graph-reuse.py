#!/usr/bin/env python3
"""ChunkGraphCuller may reuse its entity search; compare it with one that always searches again."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

STUBS = {
    'net/minecraft/util/EnumFacing.java': '''package net.minecraft.util;
public enum EnumFacing { DOWN(0,-1,0), UP(0,1,0), NORTH(0,0,-1), SOUTH(0,0,1), WEST(-1,0,0), EAST(1,0,0);
    final int x, y, z; EnumFacing(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    public int getXOffset() { return x; } public int getYOffset() { return y; } public int getZOffset() { return z; }
    public EnumFacing getOpposite() { return values()[ordinal() ^ 1]; }
    public static EnumFacing getFacingFromVector(float x, float y, float z) {
        return Math.abs(x) > Math.abs(z) ? (x > 0 ? EAST : WEST) : (z > 0 ? SOUTH : NORTH); } }''',
    'net/minecraft/util/math/MathHelper.java': '''package net.minecraft.util.math;
public class MathHelper { public static int floor(double d) { return (int) Math.floor(d); }
    public static float sin(float f) { return (float) Math.sin(f); } public static float cos(float f) { return (float) Math.cos(f); } }''',
    'net/minecraft/util/math/Vec3d.java': '''package net.minecraft.util.math;
public class Vec3d { public final double x, y, z; public Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; } }''',
    'net/minecraft/util/math/BlockPos.java': '''package net.minecraft.util.math;
public class BlockPos { final int x, y, z;
    public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    public BlockPos(double x, double y, double z) { this(MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z)); }
    public int getX() { return x; } public int getY() { return y; } public int getZ() { return z; }
    public long toLong() { return (x * 31L + y) * 31L + z; }
    public BlockPos add(int a, int b, int c) { return new BlockPos(x + a, y + b, z + c); }
    public static Iterable<MutableBlockPos> getAllInBoxMutable(BlockPos a, BlockPos b) { return java.util.Collections.emptyList(); }
    public static class MutableBlockPos extends BlockPos { public MutableBlockPos() { super(0, 0, 0); } } }''',
    'net/minecraft/block/state/IBlockState.java': 'package net.minecraft.block.state; public interface IBlockState { boolean isOpaqueCube(); }',
    'net/minecraft/world/chunk/Chunk.java': '''package net.minecraft.world.chunk;
public class Chunk { public net.minecraft.block.state.IBlockState getBlockState(net.minecraft.util.math.BlockPos p) { return () -> false; } }''',
    'net/minecraft/world/World.java': '''package net.minecraft.world;
public class World { public net.minecraft.world.chunk.Chunk getChunk(net.minecraft.util.math.BlockPos p) { return new net.minecraft.world.chunk.Chunk(); }
    public net.minecraft.block.state.IBlockState getBlockState(net.minecraft.util.math.BlockPos p) { return () -> false; } }''',
    'net/minecraft/client/renderer/ActiveRenderInfo.java': 'package net.minecraft.client.renderer; public class ActiveRenderInfo {}',
    'net/minecraft/client/renderer/chunk/VisGraph.java': '''package net.minecraft.client.renderer.chunk; import java.util.*; import net.minecraft.util.*;
public class VisGraph { public static EnumSet<EnumFacing> exits = EnumSet.allOf(EnumFacing.class);
    public void setOpaqueCube(net.minecraft.util.math.BlockPos p) {}
    public Set<EnumFacing> getVisibleFacings(net.minecraft.util.math.BlockPos p) { return EnumSet.copyOf(exits); } }''',
    'net/minecraft/client/renderer/chunk/SetVisibility.java': '''package net.minecraft.client.renderer.chunk; import net.minecraft.util.EnumFacing;
public class SetVisibility { public final long bits; public SetVisibility(long bits) { this.bits = bits; }
    public boolean isVisible(EnumFacing a, EnumFacing b) { return (bits >> (Math.min(a.ordinal(), b.ordinal()) * 6 + Math.max(a.ordinal(), b.ordinal())) & 1) != 0; } }''',
    'net/minecraft/entity/Entity.java': '''package net.minecraft.entity;
public class Entity { public double posX, posY, posZ; public int chunkCoordX, chunkCoordY, chunkCoordZ;
    public float rotationYaw, prevRotationYaw, rotationPitch, prevRotationPitch; }''',
    'net/minecraft/client/Minecraft.java': '''package net.minecraft.client;
public class Minecraft { static final Minecraft MC = new Minecraft(); public static Minecraft getMinecraft() { return MC; }
    public boolean renderChunksMany = true; public final net.minecraft.entity.Entity view = new net.minecraft.entity.Entity();
    public static class Settings { public int thirdPersonView; } public final Settings gameSettings = new Settings();
    public net.minecraft.entity.Entity getRenderViewEntity() { return view; } public float getRenderPartialTicks() { return 1; } }''',
    'dev/froyln/liteoptimizer/config/Option.java': 'package dev.froyln.liteoptimizer.config; public enum Option { OCCLUSION_CULLING, CAMERA_VISGRAPH_CACHE }',
    'dev/froyln/liteoptimizer/config/Config.java': '''package dev.froyln.liteoptimizer.config;
public class Config { public static boolean isActive(Option o) { return o == Option.OCCLUSION_CULLING; } }''',
    'me/jellysquid/mods/sodium/client/render/chunk/data/ChunkRenderData.java': '''package me.jellysquid.mods.sodium.client.render.chunk.data;
public class ChunkRenderData { public static final ChunkRenderData EMPTY = new ChunkRenderData();
    public net.minecraft.client.renderer.chunk.SetVisibility getOcclusionData() { return new net.minecraft.client.renderer.chunk.SetVisibility(-1L); } }''',
    'me/jellysquid/mods/sodium/client/util/math/FrustumExtended.java': '''package me.jellysquid.mods.sodium.client.util.math;
public interface FrustumExtended { boolean fastAabbTest(float a, float b, float c, float d, float e, float f); }''',
    'me/jellysquid/mods/sodium/client/util/math/ChunkSectionPos.java': '''package me.jellysquid.mods.sodium.client.util.math;
public class ChunkSectionPos { public static long asLong(int x, int y, int z) { return (x & 4194303L) << 42 | y & 1048575L | (z & 4194303L) << 20; } }''',
    'Check.java': '''
import java.lang.reflect.Field;
import java.util.*;
import me.jellysquid.mods.sodium.client.render.chunk.cull.graph.ChunkGraphCuller;
import me.jellysquid.mods.sodium.client.util.math.FrustumExtended;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.*;
import net.minecraft.entity.Entity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.*;
import net.minecraft.world.World;
public class Check {
    static Field field(String name) throws Exception { Field f = ChunkGraphCuller.class.getDeclaredField(name); f.setAccessible(true); return f; }
    public static void main(String[] args) throws Exception {
        Field root = field("entityGraphRoot"), searched = field("entityGraphFrame"), valid = field("entityGraphValid");
        int reused = 0, hidden = 0, frame = 0;
        for (int seed = 0; seed < 12; seed++) {
            Random r = new Random(seed);
            ChunkGraphCuller tested = new ChunkGraphCuller(new World(), 4), reference = new ChunkGraphCuller(new World(), 4);
            boolean[][][] loaded = new boolean[15][16][15];
            for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++) for (int y = 0; y < 16; y++) {
                loaded[x + 7][y][z + 7] = true;
                SetVisibility v = new SetVisibility(r.nextLong() & r.nextLong());
                for (ChunkGraphCuller c : new ChunkGraphCuller[] {tested, reference}) {
                    c.onSectionLoaded(x, y, z, 1);
                    c.onSectionStateChanged(x, y, z, v);
                }
            }
            Entity e = Minecraft.getMinecraft().view;
            e.posX = e.posZ = 8; e.posY = 70;
            for (int step = 0; step < 600; step++) {
                e.rotationYaw = e.prevRotationYaw = r.nextInt(360);
                if (r.nextInt(3) == 0) { e.posX += r.nextDouble() * 6 - 3; e.posY += r.nextDouble() * 6 - 3; e.posZ += r.nextDouble() * 6 - 3; }
                e.posX = Math.max(-40, Math.min(40, e.posX)); e.posZ = Math.max(-40, Math.min(40, e.posZ));
                if (r.nextInt(40) == 0) e.posY = r.nextInt(300) - 20;
                e.chunkCoordX = MathHelper.floor(e.posX) >> 4; e.chunkCoordY = MathHelper.floor(e.posY) >> 4; e.chunkCoordZ = MathHelper.floor(e.posZ) >> 4;
                if (r.nextInt(8) == 0) {
                    int x = r.nextInt(15) - 7, y = r.nextInt(16), z = r.nextInt(15) - 7, kind = r.nextInt(3);
                    SetVisibility v = new SetVisibility(r.nextLong() & r.nextLong());
                    for (ChunkGraphCuller c : new ChunkGraphCuller[] {tested, reference}) {
                        if (kind == 0) c.onSectionUnloaded(x, y, z);
                        else if (kind == 1) c.onSectionLoaded(x, y, z, 1);
                        else c.onSectionStateChanged(x, y, z, v);
                    }
                }
                VisGraph.exits = EnumSet.noneOf(EnumFacing.class);
                int exits = r.nextInt(5);
                if (exits == 1) VisGraph.exits.add(EnumFacing.values()[r.nextInt(6)]);
                if (exits > 1) VisGraph.exits.addAll(EnumSet.allOf(EnumFacing.class));
                Minecraft.getMinecraft().renderChunksMany = r.nextInt(30) != 0;
                boolean spectator = r.nextInt(10) == 0;
                int cut = r.nextInt(3);
                FrustumExtended frustum = (a, b, c, d, f, g) -> cut == 0 ? a > -20 : cut == 1 ? c < 20 : true;
                Vec3d camera = new Vec3d(e.posX, e.posY + 1.6, e.posZ);
                root.set(reference, null);
                frame++;
                List<Integer> a = new ArrayList<>(tested.computeVisible(camera, frustum, frame, spectator));
                List<Integer> b = new ArrayList<>(reference.computeVisible(camera, frustum, frame, spectator));
                if (!a.equals(b)) throw new AssertionError("terrain list differs, seed " + seed + " step " + step);
                for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) for (int y = 0; y < 16; y++) {
                    boolean want = reference.isEntitySectionVisible(x, y, z);
                    if (tested.isEntitySectionVisible(x, y, z) != want || tested.isSectionVisible(x, y, z) != reference.isSectionVisible(x, y, z))
                        throw new AssertionError("section " + x + "," + y + "," + z + " differs, seed " + seed + " step " + step);
                    if (!want) hidden++;
                }
                if (valid.getBoolean(tested) && searched.getInt(tested) != frame) reused++;
            }
        }
        if (reused < 1000 || hidden < 1000) throw new AssertionError("weak check: reused " + reused + ", hidden " + hidden);
        System.out.println("entity graph reuse matches a full search (" + reused + " of 7200 frames reused)");
    }
}''',
}

if __name__ == '__main__':
    dependencies = import_module('check-dependencies')
    java, javac = dependencies.jdk_commands()
    fastutil = str(dependencies.binary_jar('it.unimi.dsi/fastutil/7.1.0'))
    sodium = Path(__file__).resolve().parent.parent / 'src/main/java/me/jellysquid/mods/sodium'
    cull = sodium / 'client/render/chunk/cull'
    with tempfile.TemporaryDirectory(prefix='lite-entity-graph-') as temp:
        for name, code in STUBS.items():
            path = Path(temp) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(code)
        sources = [str(Path(temp) / name) for name in STUBS] + [str(p) for p in (
            cull / 'ChunkCuller.java', cull / 'graph/ChunkGraphCuller.java', cull / 'graph/ChunkGraphNode.java',
            cull / 'graph/ChunkGraphIterationQueue.java', sodium / 'common/util/DirectionUtil.java')]
        subprocess.run([javac, '-nowarn', '-cp', fastutil, '-d', temp, *sources], check=True)
        raise SystemExit(subprocess.run([java, '-cp', temp + ':' + fastutil, 'Check']).returncode)
