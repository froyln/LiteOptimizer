#!/usr/bin/env python3
"""Exercise the two World fluid HEAD hooks with Java 8, without binding Mixins or launching Minecraft."""
import importlib
from pathlib import Path
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
ROOT = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer'
MC = 'net/minecraft/'
ASM = 'org/spongepowered/asm/mixin/'
STUBS = {
    MC + 'block/material/Material.java': '''package net.minecraft.block.material;
        public enum Material { WATER, LAVA, AIR }''',
    MC + 'entity/Entity.java': '''package net.minecraft.entity;
        public class Entity { public double motionX; }''',
    MC + 'util/math/AxisAlignedBB.java': '''package net.minecraft.util.math;
        public class AxisAlignedBB {
            public final double minX, minY, minZ, maxX, maxY, maxZ;
            public AxisAlignedBB(double x0, double y0, double z0, double x1, double y1, double z1) {
                minX=x0; minY=y0; minZ=z0; maxX=x1; maxY=y1; maxZ=z1;
            }
        }''',
    MC + 'util/math/MathHelper.java': '''package net.minecraft.util.math;
        public class MathHelper {
            public static int floor(double x) { return (int)Math.floor(x); }
            public static int ceil(double x) { return (int)Math.ceil(x); }
        }''',
    MC + 'world/World.java': 'package net.minecraft.world; public abstract class World {}',
    MC + 'world/WorldType.java': '''package net.minecraft.world;
        public enum WorldType { DEFAULT, DEBUG_ALL_BLOCK_STATES }''',
    MC + 'world/chunk/IChunkProvider.java': '''package net.minecraft.world.chunk;
        public interface IChunkProvider { Chunk getLoadedChunk(int x, int z); }''',
    MC + 'world/chunk/Chunk.java': '''package net.minecraft.world.chunk;
        import net.minecraft.block.material.Material;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
        public class Chunk {
            public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
            public boolean unloadQueued = true;
            public final ExtendedBlockStorage[] sections = new ExtendedBlockStorage[16];
            public final Material[] materialAtY = new Material[256];
            public int inspections;
            public ExtendedBlockStorage[] getBlockStorageArray() { inspections++; return sections; }
        }''',
    MC + 'world/chunk/storage/ExtendedBlockStorage.java': '''package net.minecraft.world.chunk.storage;
        import dev.froyln.liteoptimizer.world.IFluidCountedStorage;
        public class ExtendedBlockStorage implements IFluidCountedStorage {
            final int water, lava;
            public ExtendedBlockStorage(int water, int lava) { this.water=water; this.lava=lava; }
            public int liteoptimizer$waterCount() { return water; }
            public int liteoptimizer$lavaCount() { return lava; }
        }''',
    MC + 'client/multiplayer/ChunkProviderClient.java': '''package net.minecraft.client.multiplayer;
        import java.util.*;
        import net.minecraft.world.chunk.*;
        public class ChunkProviderClient implements IChunkProvider {
            public final Map<Integer, Chunk> chunks = new HashMap<>();
            public final List<String> calls = new ArrayList<>();
            public Chunk getLoadedChunk(int x, int z) { calls.add("get:" + x); return chunks.get(x); }
        }''',
    ASM + 'Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?> value(); }',
    ASM + 'Shadow.java': 'package org.spongepowered.asm.mixin; public @interface Shadow {}',
    ASM + 'Final.java': 'package org.spongepowered.asm.mixin; public @interface Final {}',
    ASM + 'injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); }',
    ASM + 'injection/Inject.java': '''package org.spongepowered.asm.mixin.injection;
        import java.lang.annotation.*;
        @Retention(RetentionPolicy.RUNTIME)
        public @interface Inject { String method(); At at(); boolean cancellable(); }''',
    ASM + 'injection/callback/CallbackInfoReturnable.java': '''package org.spongepowered.asm.mixin.injection.callback;
        public class CallbackInfoReturnable<T> {
            private T result;
            public void setReturnValue(T value) { result = value; }
            public T getReturnValue() { return result; }
        }''',
}

HARNESS = r'''
import java.lang.reflect.*;
import java.util.*;
import dev.froyln.liteoptimizer.mixin.world.entity_fluid_checks.WorldMixin;
import net.minecraft.block.material.Material;
import static net.minecraft.block.material.Material.*;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.*;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.*;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

public class FluidBoundaryCheck {
    static final String ACCEL = "handleMaterialAcceleration", SCAN = "isMaterialInBB";
    static final class Server implements IChunkProvider {
        final Map<Integer, Chunk> chunks = new HashMap<>();
        final List<String> calls = new ArrayList<>();
        public Chunk getLoadedChunk(int x, int z) {
            calls.add("get:" + x);
            Chunk chunk = chunks.get(x);
            if (chunk != null) chunk.unloadQueued = false;
            return chunk;
        }
        boolean exists(int x) { calls.add("exists:" + x); return chunks.containsKey(x); }
        Chunk provide(int x) {
            calls.add("provide:" + x);
            Chunk chunk = chunks.computeIfAbsent(x, k -> new Chunk());
            chunk.unloadQueued = false;
            return chunk;
        }
    }

    // Execute the production injection selected by its target, then a small vanilla model.
    // Only the selected fixtures are modeled: z in chunk 0, full liquid surfaces, +X flow.
    static final class Fixture extends WorldMixin {
        final Server server;
        final ChunkProviderClient client;
        final Map<Integer, Chunk> chunks;
        final List<String> calls;
        final WorldType type;
        final Material debugFluid;
        final Entity entity = new Entity();
        Boolean cancelled;
        String hookCalls;

        Fixture(boolean remote, Material debugFluid) throws Exception {
            this(remote, remote, debugFluid);
        }
        Fixture(boolean remote, boolean vanillaClientProvider, Material debugFluid) throws Exception {
            this.debugFluid = debugFluid;
            type = debugFluid == null ? WorldType.DEFAULT : WorldType.DEBUG_ALL_BLOCK_STATES;
            server = vanillaClientProvider ? null : new Server();
            client = vanillaClientProvider ? new ChunkProviderClient() : null;
            chunkProvider = vanillaClientProvider ? client : server;
            chunks = vanillaClientProvider ? client.chunks : server.chunks;
            calls = vanillaClientProvider ? client.calls : server.calls;
            chunks.put(-1, new Chunk());
            try { WorldMixin.class.getDeclaredField("isRemote").setBoolean(this, remote); }
            catch (NoSuchFieldException ignored) { /* The original mixin has no side shadow. */ }
        }
        public WorldType getWorldType() { return type; }
        boolean run(String target, AxisAlignedBB box, Material material) throws Exception {
            boolean acceleration = target.equals(ACCEL);
            CallbackInfoReturnable<Boolean> result = new CallbackInfoReturnable<>();
            Method hook = null;
            for (Method method : WorldMixin.class.getDeclaredMethods()) {
                Inject inject = method.getAnnotation(Inject.class);
                if (inject == null || !Arrays.asList(inject.method()).contains(target)) continue;
                eq(null, hook);
                eq("HEAD", inject.at().value());
                eq(true, inject.cancellable());
                hook = method;
            }
            if (hook == null) throw new AssertionError("missing hook: " + target);
            hook.setAccessible(true);
            if (acceleration) hook.invoke(this, box, material, entity, result);
            else hook.invoke(this, box, material, result);
            cancelled = result.getReturnValue();
            hookCalls = String.join(",", calls);
            return cancelled != null ? cancelled : vanilla(acceleration, box, material);
        }
        boolean vanilla(boolean acceleration, AxisAlignedBB box, Material material) {
            int x0 = MathHelper.floor(box.minX), x1 = MathHelper.ceil(box.maxX);
            int y0 = MathHelper.floor(box.minY), y1 = MathHelper.ceil(box.maxY);
            if (acceleration) {
                if (y1 < 0 || y0 >= 256) return false;
                if (server != null) {
                    for (int cx = x0 >> 4; cx <= x1 >> 4; cx++) if (!server.exists(cx)) return false;
                }
            }
            boolean hit = false;
            for (int x = x0; x < x1; x++) {
                for (int y = y0; y < y1; y++) {
                    Material found = AIR;
                    if (y >= 0 && y < 256) {
                        Chunk chunk = server != null ? server.provide(x >> 4) : client.getLoadedChunk(x >> 4, 0);
                        if (chunk != null) {
                            Material state = debugFluid != null ? (y == 70 ? debugFluid : null) : chunk.materialAtY[y];
                            if (state != null) found = state;
                        }
                    }
                    if (found == material) {
                        if (!acceleration) return true;
                        hit = true;
                    }
                }
            }
            if (hit) entity.motionX += 0.014;
            return hit;
        }
    }

    // Keep both rounded X bounds in chunk -1: vanilla's acceleration gate includes ceil(maxX).
    static AxisAlignedBB box(double y0, double y1) { return new AxisAlignedBB(-1.75, y0, 0, -1.25, y1, 1); }
    static final AxisAlignedBB CROSS = new AxisAlignedBB(-0.75, 12, 0, 0.25, 13, 1);
    static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError("expected <" + expected + ">, got <" + actual + ">");
    }
    static void check(Fixture f, String target, AxisAlignedBB bb, Material material, boolean value,
                      Boolean cancelled, String probe, String total, boolean queued, double velocity,
                      int chunkCount, int inspections) throws Exception {
        boolean actual = f.run(target, bb, material);
        String observed = actual + "|" + f.cancelled + "|" + f.hookCalls + "|" + String.join(",", f.calls)
                + "|" + f.chunks.get(-1).unloadQueued + "|" + f.entity.motionX + "|" + f.chunks.size()
                + "|" + f.chunks.get(-1).inspections;
        eq(value + "|" + cancelled + "|" + probe + "|" + total + "|" + queued + "|" + velocity
                + "|" + chunkCount + "|" + inspections, observed);
    }
    interface Test { void run() throws Exception; }
    static int test(String name, Test test) {
        try { test.run(); System.out.println("PASS " + name); return 0; }
        catch (Throwable failure) { System.out.println("FAIL " + name + ": " + failure); return 1; }
    }
    public static void main(String[] args) {
        eq("1.8", System.getProperty("java.specification.version"));
        int total = 0, failures = 0;
        for (String target : Arrays.asList(ACCEL, SCAN)) {
            boolean acceleration = target.equals(ACCEL);
            for (double[] height : new double[][] {{-2,-1}, {-0.5,0}, {256,257}, {12,12}}) {
                total++;
                failures += test(target + " rejects " + Arrays.toString(height), () -> check(new Fixture(false, null),
                        target, box(height[0], height[1]), WATER, false, false, "", "", true, 0.0, 1, 0));
            }
            for (Material fluid : Arrays.asList(WATER, LAVA)) {
                total++;
                failures += test(target + " debug " + fluid, () -> check(new Fixture(false, fluid), target,
                        box(70,71), fluid, true, null, "", acceleration ? "exists:-1,provide:-1" : "provide:-1",
                        false, acceleration ? 0.014 : 0.0, 1, 0));
            }
            total++;
            failures += test(target + " debug client", () -> check(new Fixture(true, WATER), target,
                    box(70,71), WATER, true, null, "", "get:-1", true, acceleration ? 0.014 : 0.0, 1, 0));
            total++;
            failures += test(target + " server missing later chunk", () -> check(new Fixture(false, null), target,
                    CROSS, WATER, false, null, "", acceleration ? "exists:-1,exists:0" : "provide:-1,provide:0",
                    acceleration, 0.0, acceleration ? 1 : 2, 0));
            total++;
            failures += test(target + " unknown remote provider falls through", () -> check(new Fixture(true, false, null),
                    target, box(16,17), LAVA, false, null, "", acceleration ? "exists:-1,provide:-1" : "provide:-1",
                    false, 0.0, 1, 0));
            total++;
            failures += test(target + " client missing later chunk", () -> check(new Fixture(true, null), target,
                    CROSS, WATER, false, null, "get:-1,get:0", "get:-1,get:0,get:-1,get:0", true, 0.0, 1, 1));
            for (int y : new int[] {0,255}) {
                total++;
                failures += test(target + " preserves boundary fluid y=" + y, () -> {
                    Fixture f = new Fixture(true, null);
                    f.chunks.get(-1).sections[y >> 4] = new ExtendedBlockStorage(0,1);
                    f.chunks.get(-1).materialAtY[y] = LAVA;
                    AxisAlignedBB bb = y == 0 ? box(-0.5,0.5) : box(255.5,256.5);
                    check(f, target, bb, LAVA, true, null, "get:-1", "get:-1,get:-1",
                            true, acceleration ? 0.014 : 0.0, 1, 1);
                });
            }
            total++;
            failures += test(target + " preserves empty client fast path", () -> check(new Fixture(true, null),
                    target, box(16,17), LAVA, false, false, "get:-1", "get:-1", true, 0.0, 1, 1));
        }
        System.out.println((total - failures) + "/" + total + " entity fluid boundary checks passed");
        if (failures != 0) System.exit(1);
    }
}
'''


def main():
    java, javac = importlib.import_module('check-dependencies').jdk_commands()
    with tempfile.TemporaryDirectory(prefix='entity-fluid-boundaries-') as tmp:
        sources = [ROOT / 'world/IFluidCountedStorage.java',
                   ROOT / 'mixin/world/entity_fluid_checks/WorldMixin.java']
        for name, source in {**STUBS, 'FluidBoundaryCheck.java': HARNESS}.items():
            path = Path(tmp) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(source, encoding='utf-8')
            sources.append(path)
        subprocess.run([javac, '-proc:none', '-d', tmp, *sources], check=True, cwd=tmp, timeout=30)
        result = subprocess.run([java, '-cp', tmp, 'FluidBoundaryCheck'], cwd=tmp, timeout=30,
                                text=True, capture_output=True)
        sys.stdout.write(result.stdout)
        sys.stderr.write(result.stderr)
        return result.returncode or (1 if result.stderr else 0)


if __name__ == '__main__':
    raise SystemExit(main())
