#!/usr/bin/env python3
"""Verify Pack 3 (World & AI Pack) on Java 8 without launching Minecraft."""
from importlib import import_module
import os
from pathlib import Path
import subprocess
import tempfile

dependencies = import_module('check-dependencies')
java, javac = dependencies.jdk_commands()
root = Path(__file__).resolve().parent.parent
src = root / 'src/main/java/dev/froyln/liteoptimizer'


def write_files(base, files):
    paths = []
    for rel, content in files.items():
        p = Path(base) / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(content, encoding='utf-8')
        paths.append(str(p))
    return paths


def check_fast_task_set():
    harness = {
        'FastTaskSetCheck.java': '''
import dev.froyln.liteoptimizer.ai.FastTaskSet;
import java.util.*;

public class FastTaskSetCheck {
    static class Entry {
        final String key;
        Entry(String key) { this.key = key; }
        @Override public boolean equals(Object o) { return o instanceof Entry && key.equals(((Entry) o).key); }
        @Override public int hashCode() { return key.hashCode(); }
        @Override public String toString() { return key; }
    }
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) {
        FastTaskSet fast = new FastTaskSet(4);
        LinkedHashSet<Object> ref = new LinkedHashSet<>();
        String[] ops = {"a", "b", "c", "b", "d", "e", "f", "g", "a", "h"};
        for (String k : ops) {
            Entry e = new Entry(k);
            check(fast.add(e) == ref.add(new Entry(k)), "add mismatch for " + k);
        }
        check(fast.size() == ref.size(), "size mismatch");
        check(fast.spliterator().hasCharacteristics(Spliterator.ORDERED | Spliterator.DISTINCT), "missing ordered set characteristics");
        check(Arrays.equals(fast.parallelStream().toArray(), ref.toArray()), "parallel stream order mismatch");
        check(new ArrayList<>(fast).equals(new ArrayList<>(ref)), "order mismatch");
        check(fast.contains(new Entry("d")) && !fast.contains(new Entry("z")), "contains mismatch");

        check(fast.remove(new Entry("c")) == ref.remove(new Entry("c")), "remove c");
        check(!fast.remove(new Entry("missing")), "remove missing");
        check(new ArrayList<>(fast).equals(new ArrayList<>(ref)), "order after remove c");

        Object fObj = null;
        for (int i = 0; i < fast.fastSize(); i++) {
            if (fast.getAt(i).toString().equals("f")) fObj = fast.getAt(i);
        }
        check(fast.removeIdentity(fObj) && ref.remove(new Entry("f")), "removeIdentity f");
        Entry replacement = new Entry("f");
        fast.add(replacement);
        check(!fast.removeIdentity(fObj) && fast.indexOfIdentity(replacement) >= 0, "stale removal deleted replacement");
        fast.removeIdentity(replacement);
        check(new ArrayList<>(fast).equals(new ArrayList<>(ref)), "order after removeIdentity f");

        Iterator<Object> fit = fast.iterator();
        Iterator<Object> rit = ref.iterator();
        while (fit.hasNext()) {
            Object fe = fit.next(), re = rit.next();
            check(fe.equals(re), "iter mismatch");
            if (fe.toString().equals("b") || fe.toString().equals("h")) {
                fit.remove();
                rit.remove();
            }
        }
        check(!rit.hasNext(), "ref iter extra");
        check(new ArrayList<>(fast).equals(new ArrayList<>(ref)), "order after iter remove");

        fast.clear();
        ref.clear();
        check(fast.isEmpty() && fast.size() == 0 && !fast.iterator().hasNext(), "clear mismatch");
        boolean negOob = false;
        try { fast.removeAt(-1); } catch (IndexOutOfBoundsException e) { negOob = true; }
        boolean hiOob = false;
        try { fast.removeAt(0); } catch (IndexOutOfBoundsException e) { hiOob = true; }
        check(negOob && hiOob, "removeAt bounds checks failed");

        // modCount fail-fast on external removal of an earlier entry
        fast.add(new Entry("x")); fast.add(new Entry("y")); fast.add(new Entry("z"));
        Iterator<Object> cmeNext = fast.iterator();
        check(cmeNext.next().toString().equals("x"), "expected x");
        check(cmeNext.next().toString().equals("y"), "expected y");
        fast.remove(new Entry("x"));
        boolean threwNext = false;
        try { cmeNext.next(); } catch (ConcurrentModificationException e) { threwNext = true; }
        check(threwNext, "next() must throw CME after external modification");

        fast.clear();
        fast.add(new Entry("x")); fast.add(new Entry("y")); fast.add(new Entry("z"));
        Iterator<Object> cmeRem = fast.iterator();
        check(cmeRem.next().toString().equals("x"), "expected x");
        check(cmeRem.next().toString().equals("y"), "expected y");
        fast.remove(new Entry("x"));
        boolean threwRem = false;
        try { cmeRem.remove(); } catch (ConcurrentModificationException e) { threwRem = true; }
        check(threwRem && fast.size() == 2 && fast.contains(new Entry("z")), "remove() must throw CME without deleting shifted neighbor");
        fast.clear();
        System.out.println("PASS FastTaskSet: LinkedHashSet semantics, order, identity removal, iterator removal, bounds check, CME, and clear");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='fast-task-set-') as tmp:
        sources = write_files(tmp, harness) + [str(src / 'ai/FastTaskSet.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'FastTaskSetCheck'], check=True)


def check_gamerules():
    stubs = {
        'org/spongepowered/asm/mixin/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value(); }',
        'org/spongepowered/asm/mixin/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); }',
        'org/spongepowered/asm/mixin/injection/Inject.java': 'package org.spongepowered.asm.mixin.injection; public @interface Inject { String[] method(); At[] at(); boolean cancellable() default false; }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfo.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfo {}',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfoReturnable<T> { public T value; public void setReturnValue(T v) { this.value = v; } }',
        'net/minecraft/world/GameRules.java': 'package net.minecraft.world; public class GameRules { public enum ValueType { BOOLEAN_VALUE, NUMERICAL_VALUE, FUNCTION, ANY_VALUE } }',
        'GameRulesCheck.java': '''
import dev.froyln.liteoptimizer.mixin.world.fast_gamerules.GameRulesMixin;
import java.lang.reflect.Method;
import net.minecraft.world.GameRules;
import org.spongepowered.asm.mixin.injection.callback.*;

public class GameRulesCheck {
    static class TestRules extends GameRulesMixin {}
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) throws Exception {
        TestRules r = new TestRules();
        Method onAdd = GameRulesMixin.class.getDeclaredMethod("liteoptimizer$onAddRule", String.class, String.class, GameRules.ValueType.class, CallbackInfo.class);
        Method onSet = GameRulesMixin.class.getDeclaredMethod("liteoptimizer$onSetRule", String.class, String.class, CallbackInfo.class);
        Method getBool = GameRulesMixin.class.getDeclaredMethod("liteoptimizer$getBooleanFast", String.class, CallbackInfoReturnable.class);
        Method getInt = GameRulesMixin.class.getDeclaredMethod("liteoptimizer$getIntFast", String.class, CallbackInfoReturnable.class);
        onAdd.setAccessible(true); onSet.setAccessible(true); getBool.setAccessible(true); getInt.setAccessible(true);

        String[] boolRules = {
            "doFireTick", "mobGriefing", "keepInventory", "doMobSpawning", "doMobLoot", "doTileDrops",
            "doEntityDrops", "commandBlockOutput", "naturalRegeneration", "doDaylightCycle", "logAdminCommands",
            "showDeathMessages", "sendCommandFeedback", "reducedDebugInfo", "spectatorsGenerateChunks",
            "disableElytraMovementCheck", "doWeatherCycle", "doLimitedCrafting", "announceAdvancements"
        };
        for (String k : boolRules) {
            onAdd.invoke(r, k, "true", GameRules.ValueType.BOOLEAN_VALUE, null);
            CallbackInfoReturnable<Boolean> cb = new CallbackInfoReturnable<>();
            getBool.invoke(r, k, cb);
            check(Boolean.TRUE.equals(cb.value), "expected true for " + k);
            CallbackInfoReturnable<Integer> ci = new CallbackInfoReturnable<>();
            getInt.invoke(r, k, ci);
            check(Integer.valueOf(1).equals(ci.value), "expected cross-type int 1 for true rule " + k);

            onSet.invoke(r, k, "false", null);
            getBool.invoke(r, k, cb);
            check(Boolean.FALSE.equals(cb.value), "expected false for " + k);
            getInt.invoke(r, k, ci);
            check(Integer.valueOf(0).equals(ci.value), "expected cross-type int 0 for false rule " + k);
        }

        String[] intRules = { "randomTickSpeed", "spawnRadius", "maxEntityCramming", "maxCommandChainLength" };
        for (String k : intRules) {
            onAdd.invoke(r, k, "42", GameRules.ValueType.NUMERICAL_VALUE, null);
            CallbackInfoReturnable<Integer> ci = new CallbackInfoReturnable<>();
            getInt.invoke(r, k, ci);
            check(Integer.valueOf(42).equals(ci.value), "expected 42 for " + k);
            onSet.invoke(r, k, "true", null);
            getInt.invoke(r, k, ci);
            check(Integer.valueOf(1).equals(ci.value), "expected NumberFormatException fallback 1 for " + k);
            CallbackInfoReturnable<Boolean> cb = new CallbackInfoReturnable<>();
            getBool.invoke(r, k, cb);
            check(Boolean.TRUE.equals(cb.value), "expected cross-type bool true for " + k);
        }

        onAdd.invoke(r, "customRule", "7", GameRules.ValueType.ANY_VALUE, null);
        onAdd.invoke(r, "customFlag", "true", GameRules.ValueType.BOOLEAN_VALUE, null);
        CallbackInfoReturnable<Integer> ci = new CallbackInfoReturnable<>();
        CallbackInfoReturnable<Boolean> cb = new CallbackInfoReturnable<>();
        getInt.invoke(r, "customRule", ci);
        check(Integer.valueOf(7).equals(ci.value), "custom int rule failed");
        getBool.invoke(r, "customFlag", cb);
        check(Boolean.TRUE.equals(cb.value), "custom bool rule failed");
        getInt.invoke(r, "missingRule", ci);
        getBool.invoke(r, "missingRule", cb);
        check(Integer.valueOf(0).equals(ci.value) && Boolean.FALSE.equals(cb.value), "missing rule defaults failed");

        // Null keys must fall through to vanilla TreeMap.get(null) (NPE)
        CallbackInfoReturnable<Boolean> nullCb = new CallbackInfoReturnable<>();
        CallbackInfoReturnable<Integer> nullCi = new CallbackInfoReturnable<>();
        getBool.invoke(r, null, nullCb);
        getInt.invoke(r, null, nullCi);
        check(nullCb.value == null && nullCi.value == null, "null key must not cancel to default");

        // Toggling vanilla bool rules must keep otherInts empty
        java.lang.reflect.Field otherIntsF = GameRulesMixin.class.getDeclaredField("liteoptimizer$otherInts");
        otherIntsF.setAccessible(true);
        java.util.HashMap<?, ?> otherInts = (java.util.HashMap<?, ?>) otherIntsF.get(r);
        TestRules br = new TestRules();
        java.util.HashMap<?, ?> brOtherInts = (java.util.HashMap<?, ?>) otherIntsF.get(br);
        onAdd.invoke(br, "doFireTick", "true", GameRules.ValueType.BOOLEAN_VALUE, null);
        check(brOtherInts.isEmpty(), "vanilla bool rule true must not populate otherInts");
        getInt.invoke(br, "doFireTick", ci);
        check(Integer.valueOf(1).equals(ci.value), "expected int 1 for doFireTick=true");
        onSet.invoke(br, "doFireTick", "false", null);
        check(brOtherInts.isEmpty(), "vanilla bool rule false must not populate otherInts");
        getInt.invoke(br, "doFireTick", ci);
        check(Integer.valueOf(0).equals(ci.value), "expected int 0 for doFireTick=false");
        onSet.invoke(br, "doFireTick", "42", null);
        getInt.invoke(br, "doFireTick", ci);
        getBool.invoke(br, "doFireTick", cb);
        check(Integer.valueOf(42).equals(ci.value) && Boolean.FALSE.equals(cb.value), "expected doFireTick=42 -> int 42, bool false");

        // HEAD hook with null ruleValue must reset cache before vanilla throws NPE
        Method onSetHead = GameRulesMixin.class.getDeclaredMethod("liteoptimizer$onSetRuleHead", String.class, String.class, CallbackInfo.class);
        onSetHead.setAccessible(true);
        onSet.invoke(br, "doFireTick", "true", null);
        onSetHead.invoke(br, "doFireTick", null, null);
        getBool.invoke(br, "doFireTick", cb);
        getInt.invoke(br, "doFireTick", ci);
        check(Boolean.FALSE.equals(cb.value) && Integer.valueOf(0).equals(ci.value) && brOtherInts.isEmpty(), "null setOrCreateGameRule HEAD must reset cache");
        check(otherInts != null, "otherInts accessible");
        System.out.println("PASS GameRulesMixin: 19 bool rules, 4 int rules, cross-types, null handling, empty otherInts, custom, and missing defaults verified");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='gamerules-check-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'mixin/world/fast_gamerules/GameRulesMixin.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'GameRulesCheck'], check=True)


def check_fast_explosions():
    stubs = {
        'com/google/common/collect/Sets.java': 'package com.google.common.collect; import java.util.*; public class Sets { public static <E> HashSet<E> newHashSet() { return new HashSet<E>(); } }',
        'net/minecraft/block/material/Material.java': 'package net.minecraft.block.material; public class Material { public static final Material AIR = new Material(); public static final Material ROCK = new Material(); public static final Material WATER = new Material(); }',
        'net/minecraft/block/Block.java': 'package net.minecraft.block; import net.minecraft.entity.Entity; public class Block { public final float resistance; public Block(float r) { this.resistance = r; } public float getExplosionResistance(Entity e) { return this.resistance; } }',
        'net/minecraft/block/state/IBlockState.java': 'package net.minecraft.block.state; import net.minecraft.block.Block; import net.minecraft.block.material.Material; public interface IBlockState { Material getMaterial(); Block getBlock(); }',
        'net/minecraft/init/Blocks.java': '''
package net.minecraft.init;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
public class Blocks {
    public static final IBlockState AIR_STATE = new IBlockState() {
        final Block b = new Block(0.0f);
        @Override public Material getMaterial() { return Material.AIR; }
        @Override public Block getBlock() { return b; }
    };
    public static final Block AIR = new Block(0.0f) { public IBlockState getDefaultState() { return AIR_STATE; } };
    public static IBlockState getAirDefault() { return AIR_STATE; }
}
''',
        'net/minecraft/util/math/MathHelper.java': 'package net.minecraft.util.math; public class MathHelper { public static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; } }',
        'net/minecraft/util/math/BlockPos.java': '''
package net.minecraft.util.math;
public class BlockPos {
    private final int x, y, z;
    public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
    public BlockPos(double x, double y, double z) { this(MathHelper.floor(x), MathHelper.floor(y), MathHelper.floor(z)); }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getZ() { return z; }
    @Override public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BlockPos)) return false;
        BlockPos p = (BlockPos) o;
        return x == p.x && y == p.y && z == p.z;
    }
    @Override public int hashCode() { return (y + z * 31) * 31 + x; }
    @Override public String toString() { return "(" + x + "," + y + "," + z + ")"; }
}
''',
        'net/minecraft/entity/Entity.java': '''
package net.minecraft.entity;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;
public class Entity {
    public int resistanceCalls, canDestroyCalls;
    public float getExplosionResistance(Explosion e, World w, BlockPos p, IBlockState s) {
        resistanceCalls++;
        return s.getBlock().getExplosionResistance(this);
    }
    public boolean canExplosionDestroyBlock(Explosion e, World w, BlockPos p, IBlockState s, float strength) {
        canDestroyCalls++;
        return true;
    }
}
''',
        'net/minecraft/world/Explosion.java': 'package net.minecraft.world; public class Explosion {}',
        'net/minecraft/world/chunk/Chunk.java': '''
package net.minecraft.world.chunk;
import net.minecraft.block.state.IBlockState;
import net.minecraft.world.World;
public class Chunk {
    private final World world;
    public Chunk(World w) { this.world = w; }
    public IBlockState getBlockState(int x, int y, int z) { return world.getBlockStateRaw(x, y, z); }
}
''',
        'net/minecraft/world/World.java': '''
package net.minecraft.world;
import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;
public class World {
    public Random rand;
    public int blockStateCalls, chunkCalls;
    static final IBlockState STONE = state(Material.ROCK, 6.0f);
    static final IBlockState BEDROCK = state(Material.ROCK, 6000000.0f);
    static final IBlockState WATER = state(Material.WATER, 100.0f);
    static final IBlockState NAN_BLOCK = state(Material.ROCK, Float.NaN);
    public boolean includeNanBlock;
    static IBlockState state(Material m, float r) {
        Block b = new Block(r);
        return new IBlockState() {
            @Override public Material getMaterial() { return m; }
            @Override public Block getBlock() { return b; }
        };
    }
    public World(long seed) { this.rand = new Random(seed); }
    public IBlockState getBlockStateRaw(int x, int y, int z) {
        blockStateCalls++;
        if (y < 0 || y >= 256) return Blocks.AIR_STATE;
        if (y == 0) return BEDROCK;
        if (includeNanBlock && x == 1 && y == 64 && z == 0) return NAN_BLOCK;
        if (x == 2 && z >= -2 && z <= 2) return STONE;
        if (z == 3 && x >= -3 && x <= 3) return WATER;
        if (((x * 31 + y * 17 + z) & 7) == 0) return STONE;
        return Blocks.AIR_STATE;
    }
    public IBlockState getBlockState(BlockPos pos) { return getBlockStateRaw(pos.getX(), pos.getY(), pos.getZ()); }
    public Chunk getChunk(int cx, int cz) { chunkCalls++; return new Chunk(this); }
}
''',
        'ExplosionCheck.java': '''
import dev.froyln.liteoptimizer.world.FastExplosionRays;
import java.util.*;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.*;

public class ExplosionCheck {
    static List<BlockPos> vanilla(Explosion ex, World w, Entity exploder, double x, double y, double z, float size) {
        Set<BlockPos> set = new HashSet<>();
        for (int j = 0; j < 16; ++j) {
            for (int k = 0; k < 16; ++k) {
                for (int l = 0; l < 16; ++l) {
                    if (j == 0 || j == 15 || k == 0 || k == 15 || l == 0 || l == 15) {
                        double d0 = (double) ((float) j / 15.0F * 2.0F - 1.0F);
                        double d1 = (double) ((float) k / 15.0F * 2.0F - 1.0F);
                        double d2 = (double) ((float) l / 15.0F * 2.0F - 1.0F);
                        double d3 = Math.sqrt(d0 * d0 + d1 * d1 + d2 * d2);
                        d0 /= d3; d1 /= d3; d2 /= d3;
                        float f = size * (0.7F + w.rand.nextFloat() * 0.6F);
                        double d4 = x, d6 = y, d8 = z;
                        for (; f > 0.0F; f -= 0.22500001F) {
                            BlockPos bp = new BlockPos(d4, d6, d8);
                            IBlockState bs = w.getBlockState(bp);
                            if (bs.getMaterial() != Material.AIR) {
                                float f2 = exploder != null
                                        ? exploder.getExplosionResistance(ex, w, bp, bs)
                                        : bs.getBlock().getExplosionResistance(null);
                                f -= (f2 + 0.3F) * 0.3F;
                            }
                            if (f > 0.0F && (exploder == null || exploder.canExplosionDestroyBlock(ex, w, bp, bs, f))) {
                                set.add(bp);
                            }
                            d4 += d0 * 0.30000001192092896D;
                            d6 += d1 * 0.30000001192092896D;
                            d8 += d2 * 0.30000001192092896D;
                        }
                    }
                }
            }
        }
        return new ArrayList<>(set);
    }
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    static void testCase(String name, double x, double y, double z, float size, boolean withExploder, boolean customFilter) {
        Explosion ex = new Explosion();
        World vw = new World(12345L);
        World fw = new World(12345L);
        Entity ve = !withExploder ? null : (customFilter ? new Entity() {
            @Override public boolean canExplosionDestroyBlock(Explosion e, World w, BlockPos p, IBlockState s, float strength) {
                super.canExplosionDestroyBlock(e, w, p, s, strength);
                return strength > 2.5F && (p.getX() & 1) == 0;
            }
        } : new Entity());
        Entity fe = !withExploder ? null : (customFilter ? new Entity() {
            @Override public boolean canExplosionDestroyBlock(Explosion e, World w, BlockPos p, IBlockState s, float strength) {
                super.canExplosionDestroyBlock(e, w, p, s, strength);
                return strength > 2.5F && (p.getX() & 1) == 0;
            }
        } : new Entity());
        List<BlockPos> expected = vanilla(ex, vw, ve, x, y, z, size);
        List<BlockPos> actual = new ArrayList<>();
        FastExplosionRays.collectAffectedBlocks(ex, fw, fe, x, y, z, size, actual);
        if (fe != null) check(fe.resistanceCalls == ve.resistanceCalls, name + ": resistance callback count mismatch");
        if (fe != null) check(fe.canDestroyCalls == ve.canDestroyCalls, name + ": destruction callback count mismatch");
        check(actual.equals(expected), name + ": block list/order mismatch (" + actual.size() + " vs " + expected.size() + ")");
        check(fw.rand.nextLong() == vw.rand.nextLong(), name + ": RNG state diverged");
        if (size >= 4.0F) {
            check(fw.blockStateCalls * 5 < vw.blockStateCalls, name + ": expected >5x fewer getBlockState calls (" + fw.blockStateCalls + " vs " + vw.blockStateCalls + ")");
        }
        System.out.println("PASS explosion " + name + ": " + actual.size() + " blocks identical; getBlockState " + vw.blockStateCalls + " -> " + fw.blockStateCalls);
    }
    public static void main(String[] args) {
        testCase("TNT-mid", 0.5, 64.5, 0.5, 4.0F, false, false);
        testCase("Wither-mid", 0.5, 64.5, 0.5, 7.0F, true, false);
        testCase("TNT-y255", 0.5, 255.2, 0.5, 4.0F, false, false);
        testCase("TNT-y0", 0.5, 0.5, 0.5, 4.0F, false, false);
        testCase("CustomFilter", 0.5, 64.5, 0.5, 4.0F, true, true);
        World nvw = new World(777L); nvw.includeNanBlock = true;
        World nfw = new World(777L); nfw.includeNanBlock = true;
        List<BlockPos> nanExp = vanilla(new Explosion(), nvw, null, 0.5, 64.5, 0.5, 4.0F);
        List<BlockPos> nanAct = new ArrayList<>();
        FastExplosionRays.collectAffectedBlocks(new Explosion(), nfw, null, 0.5, 64.5, 0.5, 4.0F, nanAct);
        check(!nanAct.contains(new BlockPos(1, 64, 0)), "NaN-resistance block must not be destroyed");
        check(nanAct.equals(nanExp), "NaN-resistance block mismatch vs vanilla");
        System.out.println("PASS explosion NaN-resistance: matches vanilla (" + nanAct.size() + " blocks)");
    }
}
''',
    }
    # Add Blocks.AIR.getDefaultState() cleanly
    stubs['net/minecraft/block/Block.java'] = (
        'package net.minecraft.block; import net.minecraft.block.state.IBlockState; import net.minecraft.entity.Entity; '
        'public class Block { public final float resistance; public Block(float r) { this.resistance = r; } '
        'public float getExplosionResistance(Entity e) { return this.resistance; } '
        'public IBlockState getDefaultState() { return null; } }'
    )
    with tempfile.TemporaryDirectory(prefix='explosion-check-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'world/FastExplosionRays.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'ExplosionCheck'], check=True)

    # Verify ExplosionMixin honors Kisde-Carpet tntRandomRange via CarpetCompat
    ex_mixin_stubs = dict(stubs)
    ex_mixin_stubs.update({
        'org/apache/logging/log4j/Logger.java': 'package org.apache.logging.log4j; public interface Logger { void warn(String msg, Throwable t); }',
        'org/apache/logging/log4j/LogManager.java': 'package org.apache.logging.log4j; public class LogManager { public static Logger getLogger(String n) { return (m, t) -> {}; } }',
        'org/spongepowered/asm/mixin/Final.java': 'package org.spongepowered.asm.mixin; public @interface Final {}',
        'org/spongepowered/asm/mixin/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value(); }',
        'org/spongepowered/asm/mixin/Shadow.java': 'package org.spongepowered.asm.mixin; public @interface Shadow {}',
        'org/spongepowered/asm/mixin/Unique.java': 'package org.spongepowered.asm.mixin; public @interface Unique {}',
        'org/spongepowered/asm/mixin/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); }',
        'org/spongepowered/asm/mixin/injection/Constant.java': 'package org.spongepowered.asm.mixin.injection; public @interface Constant { int intValue(); }',
        'org/spongepowered/asm/mixin/injection/Inject.java': 'package org.spongepowered.asm.mixin.injection; public @interface Inject { String[] method(); At[] at(); }',
        'org/spongepowered/asm/mixin/injection/ModifyConstant.java': 'package org.spongepowered.asm.mixin.injection; public @interface ModifyConstant { String[] method(); Constant constant(); }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfo.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfo {}',
        'dev/bulletcarpet/singleplayer/rules/SingleplayerCarpetSettings.java': '''
package dev.bulletcarpet.singleplayer.rules;
import net.minecraft.world.World;
public class SingleplayerCarpetSettings {
    public static boolean hopperNoItemCost = false;
    public static String hopperCounters = "off";
    public static double tntRandomRange = -1.0D;
    public static boolean activeForWorld = true;
    public static boolean isActiveForWorld(World w) { return activeForWorld; }
    public static boolean isActiveForServerWorld(World w) { return activeForWorld; }
}
''',
        'ExplosionMixinCheck.java': '''
import dev.bulletcarpet.singleplayer.rules.SingleplayerCarpetSettings;
import dev.froyln.liteoptimizer.mixin.world.fast_explosions.ExplosionMixin;
import java.lang.reflect.*;
import java.util.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public class ExplosionMixinCheck {
    static void set(Object o, String name, Object val) throws Exception {
        Field f = ExplosionMixin.class.getDeclaredField(name); f.setAccessible(true); f.set(o, val);
    }
    public static void main(String[] args) throws Exception {
        ExplosionMixin mixin = new ExplosionMixin() {};
        List<BlockPos> affected = new ArrayList<>();
        set(mixin, "world", new World(123L));
        set(mixin, "x", 0.5D);
        set(mixin, "y", 64.5D);
        set(mixin, "z", 0.5D);
        set(mixin, "size", 4.0F);
        set(mixin, "affectedBlockPositions", affected);
        Method collect = ExplosionMixin.class.getDeclaredMethod("liteoptimizer$collectAffectedBlocksFast", CallbackInfo.class);
        Method skip = ExplosionMixin.class.getDeclaredMethod("liteoptimizer$skipVanillaRayLoop", int.class);
        collect.setAccessible(true);
        skip.setAccessible(true);

        SingleplayerCarpetSettings.tntRandomRange = -1.0D;
        collect.invoke(mixin, new CallbackInfo());
        if (affected.isEmpty() || ((Integer) skip.invoke(mixin, 16)) != 0) {
            throw new AssertionError("expected fast rays when tntRandomRange < 0");
        }

        affected.clear();
        SingleplayerCarpetSettings.tntRandomRange = 0.5D;
        SingleplayerCarpetSettings.activeForWorld = true;
        collect.invoke(mixin, new CallbackInfo());
        if (!affected.isEmpty() || ((Integer) skip.invoke(mixin, 16)) != 16) {
            throw new AssertionError("expected vanilla fallback when tntRandomRange >= 0");
        }
        System.out.println("PASS ExplosionMixin: honors Kisde-Carpet tntRandomRange fallback");
    }
}
''',
    })
    with tempfile.TemporaryDirectory(prefix='explosion-mixin-check-') as tmp:
        mixin_copy = Path(tmp) / 'dev/froyln/liteoptimizer/mixin/world/fast_explosions/ExplosionMixin.java'
        mixin_copy.parent.mkdir(parents=True, exist_ok=True)
        mixin_copy.write_text(
            (src / 'mixin/world/fast_explosions/ExplosionMixin.java')
            .read_text(encoding='utf-8')
            .replace('(Explosion) (Object) this', 'null'),
            encoding='utf-8',
        )
        sources = write_files(tmp, ex_mixin_stubs) + [
            str(src / 'world/CarpetCompat.java'),
            str(src / 'world/FastExplosionRays.java'),
            str(mixin_copy),
        ]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'ExplosionMixinCheck'], check=True)


def check_hoppers():
    stubs = {
        'net/minecraft/util/EnumFacing.java': 'package net.minecraft.util; public enum EnumFacing { DOWN, UP, NORTH, SOUTH, WEST, EAST }',
        'net/minecraft/item/ItemStack.java': '''
package net.minecraft.item;
public class ItemStack {
    public static final ItemStack EMPTY = new ItemStack("", 0, 0, 64, null);
    final String item; final int meta, max; int count; final String nbt;
    public ItemStack(String item, int meta, int count, int max, String nbt) {
        this.item = item; this.meta = meta; this.count = count; this.max = max; this.nbt = nbt;
    }
    public boolean isEmpty() { return this == EMPTY || count <= 0; }
    public String getItem() { return item; }
    public int getMetadata() { return meta; }
    public int getCount() { return count; }
    public void setCount(int count) { this.count = count; }
    public ItemStack copy() { return new ItemStack(item, meta, count, max, nbt); }
    public int getMaxStackSize() { return max; }
    public static boolean areItemStackTagsEqual(ItemStack a, ItemStack b) {
        return a.nbt == null ? b.nbt == null : a.nbt.equals(b.nbt);
    }
}
''',
        'net/minecraft/inventory/IInventory.java': '''
package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
public interface IInventory {
    int getSizeInventory();
    ItemStack getStackInSlot(int slot);
    boolean isItemValidForSlot(int slot, ItemStack stack);
}
''',
        'net/minecraft/inventory/ISidedInventory.java': '''
package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
public interface ISidedInventory extends IInventory {
    int[] getSlotsForFace(EnumFacing side);
    boolean canInsertItem(int index, ItemStack stack, EnumFacing direction);
}
''',
        'HopperCheck.java': '''
import dev.froyln.liteoptimizer.world.HopperTransferHelper;
import java.util.*;
import net.minecraft.inventory.*;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

public class HopperCheck {
    static class SimpleInv implements IInventory {
        final ItemStack[] slots;
        SimpleInv(int n) { slots = new ItemStack[n]; Arrays.fill(slots, ItemStack.EMPTY); }
        @Override public int getSizeInventory() { return slots.length; }
        @Override public ItemStack getStackInSlot(int s) { return slots[s]; }
        @Override public boolean isItemValidForSlot(int s, ItemStack st) { return true; }
    }
    static class SidedInv extends SimpleInv implements ISidedInventory {
        final int[] order;
        final boolean[] allowInsert;
        SidedInv(int n, int[] order, boolean[] allow) { super(n); this.order = order; this.allowInsert = allow; }
        @Override public int[] getSlotsForFace(EnumFacing side) { return order; }
        @Override public boolean canInsertItem(int idx, ItemStack st, EnumFacing dir) { return allowInsert[idx]; }
    }
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) {
        ItemStack stone = new ItemStack("stone", 0, 1, 64, null);
        ItemStack stoneNbt = new ItemStack("stone", 0, 1, 64, "tagA");
        ItemStack dirt = new ItemStack("dirt", 0, 1, 64, null);
        SimpleInv chest = new SimpleInv(54);
        Arrays.fill(chest.slots, new ItemStack("stone", 0, 64, 64, null));
        check(HopperTransferHelper.findFirstInsertSlot(chest, stone, EnumFacing.UP) == -1, "full chest must return -1");
        chest.slots[27] = new ItemStack("stone", 0, 63, 64, "tagB");
        check(HopperTransferHelper.findFirstInsertSlot(chest, stoneNbt, EnumFacing.UP) == -1, "NBT mismatch must reject");
        chest.slots[27] = new ItemStack("stone", 1, 10, 64, null);
        check(HopperTransferHelper.findFirstInsertSlot(chest, stone, EnumFacing.UP) == -1, "meta mismatch must reject");
        chest.slots[27] = new ItemStack("stone", 0, 63, 64, null);
        check(HopperTransferHelper.findFirstInsertSlot(chest, stone, EnumFacing.UP) == 27, "partial merge must pick 27");
        check(HopperTransferHelper.findFirstInsertSlot(chest, dirt, EnumFacing.UP) == -1, "item mismatch must reject");
        chest.slots[40] = ItemStack.EMPTY;
        check(HopperTransferHelper.findFirstInsertSlot(chest, dirt, EnumFacing.UP) == 40, "empty slot must pick 40");

        SidedInv furnace = new SidedInv(3, new int[] { 2, 1, 0 }, new boolean[] { true, false, false });
        check(HopperTransferHelper.findFirstInsertSlot(furnace, stone, EnumFacing.NORTH) == 0, "sided order/canInsertItem failed");
        check(HopperTransferHelper.findFirstInsertSlot(new SidedInv(3, new int[] { 1, 2 }, new boolean[] { true, false, false }), stone, EnumFacing.NORTH) == -1, "no allowed sided slots must return -1");

        SimpleInv singleOnly = new SimpleInv(1) {
            @Override public boolean isItemValidForSlot(int s, ItemStack st) { return st.getCount() == 1; }
        };
        ItemStack stack64 = new ItemStack("stone", 0, 64, 64, null);
        check(HopperTransferHelper.findFirstInsertSlot(singleOnly, stack64, EnumFacing.UP) == 0, "single-item probe must accept slot 0");
        SimpleInv bulkOnly = new SimpleInv(1) {
            @Override public boolean isItemValidForSlot(int s, ItemStack st) { return st.getCount() > 1; }
        };
        check(HopperTransferHelper.findFirstInsertSlot(bulkOnly, stack64, null) == -1, "bulk-only slot accepted one item");
        SidedInv ordered = new SidedInv(2, new int[]{1, 0}, new boolean[]{true, true}) {
            @Override public boolean canInsertItem(int idx, ItemStack st, EnumFacing dir) {
                return idx == 1 ? st.getCount() > 1 : st.getCount() == 1;
            }
        };
        check(HopperTransferHelper.findFirstInsertSlot(ordered, stack64, EnumFacing.NORTH) == 0, "bulk-only sided slot selected");
        check(stack64.getCount() == 64, "source stack count must remain 64");
        System.out.println("PASS HopperTransferHelper: double chest, partial merge, NBT/meta mismatch, single-item probe, and ISidedInventory verified");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='hopper-check-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'world/HopperTransferHelper.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'HopperCheck'], check=True)

    # Also verify TileEntityHopperMixin skips insertStack when decrStackSize returns EMPTY
    mixin_stubs = {
        'org/apache/logging/log4j/Logger.java': 'package org.apache.logging.log4j; public interface Logger { void warn(String msg, Throwable t); }',
        'org/apache/logging/log4j/LogManager.java': 'package org.apache.logging.log4j; public class LogManager { public static Logger getLogger(String n) { return (m, t) -> {}; } }',
        'dev/bulletcarpet/singleplayer/rules/SingleplayerCarpetSettings.java': '''
package dev.bulletcarpet.singleplayer.rules;
import net.minecraft.world.World;
public class SingleplayerCarpetSettings {
    public static boolean hopperNoItemCost = false;
    public static String hopperCounters = "off";
    public static double tntRandomRange = -1.0D;
    public static boolean activeForWorld = true;
    public static boolean activeForServerWorld = true;
    public static boolean isActiveForWorld(World w) { return activeForWorld; }
    public static boolean isActiveForServerWorld(World w) { return activeForServerWorld; }
}
''',
        'org/spongepowered/asm/mixin/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value(); int priority() default 1000; }',
        'org/spongepowered/asm/mixin/Shadow.java': 'package org.spongepowered.asm.mixin; public @interface Shadow {}',
        'org/spongepowered/asm/mixin/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); String target() default ""; }',
        'org/spongepowered/asm/mixin/injection/Inject.java': 'package org.spongepowered.asm.mixin.injection; public @interface Inject { String[] method(); At[] at(); boolean cancellable() default false; }',
        'org/spongepowered/asm/mixin/injection/Redirect.java': 'package org.spongepowered.asm.mixin.injection; public @interface Redirect { String[] method(); At at(); }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfoReturnable<T> { public T value; public void setReturnValue(T v) { this.value = v; } }',
        'net/minecraft/util/EnumFacing.java': 'package net.minecraft.util; public enum EnumFacing { DOWN, UP, NORTH, SOUTH, WEST, EAST; public EnumFacing getOpposite() { return this; } }',
        'net/minecraft/util/NonNullList.java': 'package net.minecraft.util; import java.util.*; public class NonNullList<E> extends ArrayList<E> {}',
        'net/minecraft/world/World.java': 'package net.minecraft.world; public class World {}',
        'net/minecraft/entity/item/EntityItem.java': 'package net.minecraft.entity.item; public class EntityItem {}',
        'net/minecraft/block/BlockHopper.java': 'package net.minecraft.block; import net.minecraft.util.EnumFacing; public class BlockHopper { public static EnumFacing getFacing(int m) { return EnumFacing.DOWN; } }',
        'net/minecraft/item/ItemStack.java': '''
package net.minecraft.item;
public class ItemStack {
    public static final ItemStack EMPTY = new ItemStack("", 0, 0, 64, null);
    final String item; final int meta, max; int count; final String nbt;
    public ItemStack(String item, int meta, int count, int max, String nbt) {
        this.item = item; this.meta = meta; this.count = count; this.max = max; this.nbt = nbt;
    }
    public boolean isEmpty() { return this == EMPTY || count <= 0; }
    public String getItem() { return item; }
    public int getMetadata() { return meta; }
    public int getCount() { return count; }
    public void setCount(int count) { this.count = count; }
    public ItemStack copy() { return new ItemStack(item, meta, count, max, nbt); }
    public int getMaxStackSize() { return max; }
    public static boolean areItemStackTagsEqual(ItemStack a, ItemStack b) {
        return a.nbt == null ? b.nbt == null : a.nbt.equals(b.nbt);
    }
}
''',
        'net/minecraft/inventory/IInventory.java': '''
package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
public interface IInventory {
    int getSizeInventory();
    ItemStack getStackInSlot(int slot);
    ItemStack decrStackSize(int slot, int count);
    void setInventorySlotContents(int slot, ItemStack stack);
    boolean isItemValidForSlot(int slot, ItemStack stack);
    boolean isEmpty();
    void markDirty();
}
''',
        'net/minecraft/inventory/ISidedInventory.java': '''
package net.minecraft.inventory;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
public interface ISidedInventory extends IInventory {
    int[] getSlotsForFace(EnumFacing side);
    boolean canInsertItem(int index, ItemStack stack, EnumFacing direction);
}
''',
        'net/minecraft/tileentity/TileEntityLockableLoot.java': 'package net.minecraft.tileentity; import net.minecraft.world.World; public abstract class TileEntityLockableLoot { protected World world; public int getBlockMetadata() { return 0; } }',
        'net/minecraft/tileentity/IHopper.java': '''
package net.minecraft.tileentity;
import net.minecraft.inventory.IInventory;
import net.minecraft.world.World;
public interface IHopper extends IInventory {
    World getWorld();
    double getXPos(); double getYPos(); double getZPos();
}
''',
        'net/minecraft/tileentity/TileEntityHopper.java': 'package net.minecraft.tileentity; public class TileEntityHopper {}',
        'HopperEmptyExtractCheck.java': '''
import dev.froyln.liteoptimizer.mixin.world.fast_hoppers.TileEntityHopperMixin;
import java.lang.reflect.*;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.IHopper;
import net.minecraft.util.EnumFacing;
import net.minecraft.world.World;

public class HopperEmptyExtractCheck {
    static class MemInv implements IInventory {
        ItemStack slot;
        boolean refuseExtract;
        int dirtyCalls;
        MemInv(ItemStack s, boolean refuse) { slot = s; refuseExtract = refuse; }
        @Override public int getSizeInventory() { return 1; }
        @Override public ItemStack getStackInSlot(int i) { return slot; }
        @Override public ItemStack decrStackSize(int i, int c) { return refuseExtract ? ItemStack.EMPTY : new ItemStack(slot.getItem(), 0, 1, 64, null); }
        @Override public void setInventorySlotContents(int i, ItemStack s) { slot = s; }
        @Override public boolean isItemValidForSlot(int i, ItemStack s) { return true; }
        @Override public boolean isEmpty() { return slot.isEmpty(); }
        @Override public void markDirty() { dirtyCalls++; }
    }
    static class MemHopper extends MemInv implements IHopper {
        MemHopper() { super(ItemStack.EMPTY, false); }
        @Override public World getWorld() { return null; }
        @Override public double getXPos() { return 0; }
        @Override public double getYPos() { return 0; }
        @Override public double getZPos() { return 0; }
    }
    public static void main(String[] args) throws Exception {
        Method pull = TileEntityHopperMixin.class.getDeclaredMethod("liteoptimizer$tryPullSlot", IHopper.class, IInventory.class, int.class, EnumFacing.class);
        pull.setAccessible(true);
        Field insertCount = TileEntityHopperMixin.class.getDeclaredField("insertCalls");
        insertCount.setAccessible(true);
        MemInv src = new MemInv(new ItemStack("stone", 0, 1, 64, null), true);
        boolean res = (Boolean) pull.invoke(null, new MemHopper(), src, 0, EnumFacing.DOWN);
        if (!res || src.dirtyCalls != 1 || insertCount.getInt(null) != 0) {
            throw new AssertionError("expected vanilla return=true, markDirty=1, insertStack=0 on empty extraction, got res=" + res + " dirty=" + src.dirtyCalls + " calls=" + insertCount.getInt(null));
        }
        System.out.println("PASS TileEntityHopperMixin: skips insertStack when decrStackSize returns EMPTY");

        // Verify Kisde-Carpet compat bailout in transferItemsOutFast
        World w = new World();
        dev.bulletcarpet.singleplayer.rules.SingleplayerCarpetSettings.hopperNoItemCost = false;
        dev.bulletcarpet.singleplayer.rules.SingleplayerCarpetSettings.hopperCounters = "off";
        if (dev.froyln.liteoptimizer.world.CarpetCompat.hasActiveHopperTransferRules(w)) {
            throw new AssertionError("expected CarpetCompat false when hopper rules off");
        }
        TileEntityHopperMixin hopper = new TileEntityHopperMixin() {
            @Override public int getSizeInventory() { return 0; }
            @Override public ItemStack getStackInSlot(int i) { return ItemStack.EMPTY; }
            @Override public ItemStack decrStackSize(int i, int c) { return ItemStack.EMPTY; }
            @Override public void setInventorySlotContents(int i, ItemStack s) {}
            @Override public boolean isItemValidForSlot(int i, ItemStack s) { return true; }
            @Override public boolean isEmpty() { return true; }
            @Override public void markDirty() {}
            @Override public World getWorld() { return w; }
            @Override public double getXPos() { return 0; }
            @Override public double getYPos() { return 0; }
            @Override public double getZPos() { return 0; }
        };
        Field worldF = net.minecraft.tileentity.TileEntityLockableLoot.class.getDeclaredField("world");
        worldF.setAccessible(true);
        worldF.set(hopper, w);
        Method transferOut = TileEntityHopperMixin.class.getDeclaredMethod("liteoptimizer$transferItemsOutFast", org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable.class);
        transferOut.setAccessible(true);
        for (int mode = 0; mode < 2; mode++) {
            dev.bulletcarpet.singleplayer.rules.SingleplayerCarpetSettings.hopperNoItemCost = (mode == 0);
            dev.bulletcarpet.singleplayer.rules.SingleplayerCarpetSettings.hopperCounters = (mode == 1 ? "all" : "off");
            if (!dev.froyln.liteoptimizer.world.CarpetCompat.hasActiveHopperTransferRules(w)) {
                throw new AssertionError("expected CarpetCompat true for mode " + mode);
            }
            org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir = new org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<>();
            transferOut.invoke(hopper, cir);
            if (cir.value != null) {
                throw new AssertionError("transferItemsOutFast must not cancel when Carpet hopper rule active (mode " + mode + ")");
            }
        }
        System.out.println("PASS TileEntityHopperMixin: bails out cleanly when Kisde-Carpet hopper rules are active");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='hopper-mixin-check-') as tmp:
        mixin_src = (src / 'mixin/world/fast_hoppers/TileEntityHopperMixin.java').read_text(encoding='utf-8')
        real_sources = write_files(tmp, mixin_stubs) + [
            str(src / 'world/CarpetCompat.java'),
            str(src / 'world/HopperTransferHelper.java'),
            str(src / 'mixin/world/fast_hoppers/TileEntityHopperMixin.java'),
        ]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *real_sources], check=True)
        # Wire shadow static helpers in a temp copy to assert runtime call counts
        tmp_mixin = Path(tmp) / 'dev/froyln/liteoptimizer/mixin/world/fast_hoppers/TileEntityHopperMixin.java'
        tmp_mixin.parent.mkdir(parents=True, exist_ok=True)
        patched = mixin_src.replace(
            'private static boolean canExtractItemFromSlot(IInventory inventoryIn, ItemStack stack, int index, EnumFacing side) {\n        throw new AssertionError();\n    }',
            'private static boolean canExtractItemFromSlot(IInventory inventoryIn, ItemStack stack, int index, EnumFacing side) {\n        return true;\n    }',
        ).replace(
            'private static ItemStack insertStack(IInventory source, IInventory destination, ItemStack stack, int index, EnumFacing direction) {\n        throw new AssertionError();\n    }',
            'public static int insertCalls;\n    private static ItemStack insertStack(IInventory source, IInventory destination, ItemStack stack, int index, EnumFacing direction) {\n        insertCalls++;\n        return ItemStack.EMPTY;\n    }',
        )
        tmp_mixin.write_text(patched, encoding='utf-8')
        run_sources = [s for s in real_sources if not s.endswith('TileEntityHopperMixin.java')] + [str(tmp_mixin)]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *run_sources], check=True)
        subprocess.run([java, '-cp', tmp, 'HopperEmptyExtractCheck'], check=True)


def check_path_node_cache():
    # First confirm our Block/BlockSign reflection heuristic holds on the real MC 1.12.2 jar
    mc_jar = Path.home() / '.gradle/caches/minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar'
    if mc_jar.exists():
        javap = str(Path(javac).with_name('javap'))
        sign_out = subprocess.check_output([javap, '-p', '-cp', str(mc_jar), 'net.minecraft.block.BlockSign'], text=True)
        assert 'isPassable(net.minecraft.world.IBlockAccess, net.minecraft.util.math.BlockPos)' in sign_out
        assert 'isReplaceable(' not in sign_out
    stubs = {
        'net/minecraft/block/material/Material.java': 'package net.minecraft.block.material; public class Material { public static final Material AIR = new Material(false); public static final Material WOOD = new Material(true); public static final Material IRON = new Material(true); public static final Material WATER = new Material(false); public static final Material LAVA = new Material(false); public static final Material ROCK = new Material(true); public static final Material PLANTS = new Material(false); final boolean blocks; Material(boolean b){this.blocks=b;} public boolean blocksMovement(){return blocks;} }',
        'net/minecraft/world/IBlockAccess.java': 'package net.minecraft.world; public interface IBlockAccess {}',
        'net/minecraft/util/math/BlockPos.java': 'package net.minecraft.util.math; public class BlockPos { public BlockPos toImmutable() { return this; } public static class MutableBlockPos extends BlockPos { @Override public BlockPos toImmutable() { return new BlockPos(); } } }',
        'net/minecraft/block/properties/IProperty.java': 'package net.minecraft.block.properties; public interface IProperty<T extends Comparable<T>> {}',
        'net/minecraft/block/properties/PropertyBool.java': 'package net.minecraft.block.properties; public class PropertyBool implements IProperty<Boolean> {}',
        'net/minecraft/block/properties/PropertyInteger.java': 'package net.minecraft.block.properties; public class PropertyInteger implements IProperty<Integer> {}',
        'net/minecraft/block/Block.java': 'package net.minecraft.block; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class Block { public boolean isPassable(IBlockAccess w, BlockPos p) { return false; } }',
        'net/minecraft/block/BlockBanner.java': 'package net.minecraft.block; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class BlockBanner extends Block { @Override public boolean isPassable(IBlockAccess w, BlockPos p) { return true; } }',
        'net/minecraft/block/BlockBasePressurePlate.java': 'package net.minecraft.block; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class BlockBasePressurePlate extends Block { @Override public boolean isPassable(IBlockAccess w, BlockPos p) { return true; } }',
        'net/minecraft/block/BlockCauldron.java': 'package net.minecraft.block; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class BlockCauldron extends Block { @Override public boolean isPassable(IBlockAccess w, BlockPos p) { return true; } }',
        'net/minecraft/block/BlockChorusPlant.java': 'package net.minecraft.block; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class BlockChorusPlant extends Block { @Override public boolean isPassable(IBlockAccess w, BlockPos p) { return false; } }',
        'net/minecraft/block/BlockDoor.java': 'package net.minecraft.block; import net.minecraft.block.properties.PropertyBool; public class BlockDoor extends Block { public static final PropertyBool OPEN = new PropertyBool(); }',
        'net/minecraft/block/BlockFence.java': 'package net.minecraft.block; public class BlockFence extends Block {}',
        'net/minecraft/block/BlockFenceGate.java': 'package net.minecraft.block; import net.minecraft.block.properties.PropertyBool; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class BlockFenceGate extends Block { public static final PropertyBool OPEN = new PropertyBool(); @Override public boolean isPassable(IBlockAccess w, BlockPos p) { return true; } }',
        'net/minecraft/block/BlockRailBase.java': 'package net.minecraft.block; public class BlockRailBase extends Block {}',
        'net/minecraft/block/BlockSign.java': 'package net.minecraft.block; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class BlockSign extends Block { @Override public boolean isPassable(IBlockAccess w, BlockPos p) { return true; } }',
        'net/minecraft/block/BlockSnow.java': 'package net.minecraft.block; import net.minecraft.block.properties.PropertyInteger; import net.minecraft.world.IBlockAccess; import net.minecraft.util.math.BlockPos; public class BlockSnow extends Block { public static final PropertyInteger LAYERS = new PropertyInteger(); @Override public boolean isPassable(IBlockAccess w, BlockPos p) { return true; } }',
        'net/minecraft/block/BlockWall.java': 'package net.minecraft.block; public class BlockWall extends Block {}',
        'net/minecraft/init/Blocks.java': 'package net.minecraft.init; import net.minecraft.block.Block; public class Blocks { public static final Block TRAPDOOR = new Block(); public static final Block IRON_TRAPDOOR = new Block(); public static final Block WATERLILY = new Block(); public static final Block FIRE = new Block(); public static final Block CACTUS = new Block(); }',
        'net/minecraft/block/state/IBlockState.java': 'package net.minecraft.block.state; import net.minecraft.block.Block; import net.minecraft.block.material.Material; import net.minecraft.block.properties.IProperty; public interface IBlockState { Material getMaterial(); Block getBlock(); <T extends Comparable<T>> T getValue(IProperty<T> p); }',
        'net/minecraft/pathfinding/PathNodeType.java': 'package net.minecraft.pathfinding; public enum PathNodeType { BLOCKED, OPEN, WALKABLE, TRAPDOOR, FENCE, LAVA, WATER, RAIL, DANGER_FIRE, DAMAGE_FIRE, DANGER_CACTUS, DAMAGE_CACTUS, DANGER_OTHER, DAMAGE_OTHER, DOOR_OPEN, DOOR_WOOD_CLOSED, DOOR_IRON_CLOSED }',
        'PathNodeCacheCheck.java': '''
import dev.froyln.liteoptimizer.ai.*;
import net.minecraft.block.*;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;

public class PathNodeCacheCheck {
    static class State implements IBlockState, IPathNodeState {
        final Material mat; final Block block; final Object propVal; Object cache; int reads;
        State(Material m, Block b, Object v) { mat = m; block = b; propVal = v; }
        @Override public Material getMaterial() { reads++; return mat; }
        @Override public Block getBlock() { return block; }
        @SuppressWarnings("unchecked") @Override public <T extends Comparable<T>> T getValue(IProperty<T> p) { return (T) propVal; }
        @Override public Object liteoptimizer$getPathNodeCache() { return cache; }
        @Override public void liteoptimizer$setPathNodeCache(Object v) { cache = v; }
    }
    static class CustomPassableBlock extends Block {
        int calls; boolean open = true; BlockPos lastPos;
        @Override public boolean isPassable(IBlockAccess w, BlockPos p) { calls++; lastPos = p; return open; }
    }
    static class CustomSign extends BlockSign {
        int calls; boolean open = false;
        @Override public boolean isPassable(IBlockAccess w, BlockPos p) { calls++; return open; }
    }
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    static void expect(Material m, Block b, Object v, PathNodeType exp, String label) {
        State s = new State(m, b, v);
        IBlockAccess acc = new IBlockAccess() {};
        BlockPos pos = new BlockPos();
        check(PathNodeCache.getRaw(acc, s, pos) == exp, label + " first lookup failed");
        int readsAfterFirst = s.reads;
        check(s.cache == exp, label + " did not cache PathNodeType");
        check(PathNodeCache.getRaw(acc, s, pos) == exp && s.reads == readsAfterFirst, label + " did not hit cache");
    }
    public static void main(String[] args) throws Exception {
        check(PathNodeCache.class.getDeclaredField("IS_PASSABLE_OWNER").getType() == ClassValue.class,
                "passability cache must follow block class lifetime");
        expect(Material.AIR, new Block(), null, PathNodeType.OPEN, "air");
        expect(Material.WOOD, Blocks.TRAPDOOR, null, PathNodeType.TRAPDOOR, "trapdoor");
        expect(Material.IRON, Blocks.IRON_TRAPDOOR, null, PathNodeType.TRAPDOOR, "iron trapdoor");
        expect(Material.PLANTS, Blocks.WATERLILY, null, PathNodeType.TRAPDOOR, "waterlily");
        expect(Material.ROCK, Blocks.FIRE, null, PathNodeType.DAMAGE_FIRE, "fire");
        expect(Material.ROCK, Blocks.CACTUS, null, PathNodeType.DAMAGE_CACTUS, "cactus");
        expect(Material.WOOD, new BlockDoor(), Boolean.FALSE, PathNodeType.DOOR_WOOD_CLOSED, "wood door closed");
        expect(Material.IRON, new BlockDoor(), Boolean.FALSE, PathNodeType.DOOR_IRON_CLOSED, "iron door closed");
        expect(Material.WOOD, new BlockDoor(), Boolean.TRUE, PathNodeType.DOOR_OPEN, "wood door open");
        expect(Material.ROCK, new BlockRailBase(), null, PathNodeType.RAIL, "rail");
        expect(Material.WOOD, new BlockFence(), null, PathNodeType.FENCE, "fence");
        expect(Material.ROCK, new BlockWall(), null, PathNodeType.FENCE, "wall");
        expect(Material.WOOD, new BlockFenceGate(), Boolean.FALSE, PathNodeType.FENCE, "closed gate");
        expect(Material.WOOD, new BlockFenceGate(), Boolean.TRUE, PathNodeType.OPEN, "open gate");
        expect(Material.WATER, new BlockFenceGate(), Boolean.TRUE, PathNodeType.WATER, "open water gate");
        expect(Material.WATER, new Block(), null, PathNodeType.WATER, "water");
        expect(Material.LAVA, new Block(), null, PathNodeType.LAVA, "lava");
        expect(Material.ROCK, new BlockSnow(), Integer.valueOf(4), PathNodeType.OPEN, "snow 4");
        expect(Material.ROCK, new BlockSnow(), Integer.valueOf(5), PathNodeType.BLOCKED, "snow 5");
        expect(Material.WOOD, new BlockBanner(), null, PathNodeType.OPEN, "banner");
        expect(Material.ROCK, new BlockBasePressurePlate(), null, PathNodeType.OPEN, "pressure plate");
        expect(Material.IRON, new BlockCauldron(), null, PathNodeType.OPEN, "cauldron");
        expect(Material.WOOD, new BlockSign(), null, PathNodeType.OPEN, "sign");
        expect(Material.PLANTS, new BlockChorusPlant(), null, PathNodeType.BLOCKED, "chorus");
        expect(Material.ROCK, new Block(), null, PathNodeType.BLOCKED, "stone");
        expect(Material.PLANTS, new Block(), null, PathNodeType.OPEN, "plants");

        CustomPassableBlock custom = new CustomPassableBlock();
        State cs = new State(Material.ROCK, custom, null);
        IBlockAccess acc = new IBlockAccess() {};
        BlockPos pos = new BlockPos();
        check(PathNodeCache.getRaw(acc, cs, pos) == PathNodeType.OPEN, "custom open");
        check(cs.cache == PathNodeCache.DYNAMIC, "custom must tag DYNAMIC");
        custom.open = false;
        check(PathNodeCache.getRaw(acc, cs, new BlockPos.MutableBlockPos()) == PathNodeType.BLOCKED && custom.calls == 2, "DYNAMIC must re-query isPassable");
        check(!(custom.lastPos instanceof BlockPos.MutableBlockPos), "DYNAMIC must receive immutable BlockPos");

        CustomSign customSign = new CustomSign();
        State css = new State(Material.WOOD, customSign, null);
        check(PathNodeCache.getRaw(acc, css, pos) == PathNodeType.BLOCKED, "custom sign closed");
        check(css.cache == PathNodeCache.DYNAMIC, "custom sign must tag DYNAMIC");
        customSign.open = true;
        check(PathNodeCache.getRaw(acc, css, pos) == PathNodeType.OPEN && customSign.calls == 2, "DYNAMIC custom sign must re-query isPassable");
        check(PathNodeCache.byOrdinal(PathNodeType.OPEN.ordinal()) == PathNodeType.OPEN, "byOrdinal lookup failed");
        System.out.println("PASS PathNodeCache: all 25 vanilla cases, cache reuse, MC jar heuristic, and DYNAMIC fallback verified");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='pathnode-check-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'ai/IPathNodeState.java'), str(src / 'ai/PathNodeCache.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'PathNodeCacheCheck'], check=True)
    wnp_text = (src / 'mixin/ai/fast_pathfinding/WalkNodeProcessorMixin.java').read_text(encoding='utf-8')
    for token in ('long typeMask', 'Long.numberOfTrailingZeros', 'PathNodeCache.byOrdinal', 'if (ordinal >= 64)'):
        assert token in wnp_text, f'Missing dynamic PathNodeType guard in WalkNodeProcessorMixin: {token}'


def check_ai_tasks_mixin():
    stubs = {
        'org/spongepowered/asm/mixin/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value() default {}; String[] targets() default {}; }',
        'org/spongepowered/asm/mixin/Shadow.java': 'package org.spongepowered.asm.mixin; public @interface Shadow { String[] aliases() default {}; }',
        'org/spongepowered/asm/mixin/Final.java': 'package org.spongepowered.asm.mixin; public @interface Final {}',
        'org/spongepowered/asm/mixin/Mutable.java': 'package org.spongepowered.asm.mixin; public @interface Mutable {}',
        'org/spongepowered/asm/mixin/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); }',
        'org/spongepowered/asm/mixin/injection/Inject.java': 'package org.spongepowered.asm.mixin.injection; public @interface Inject { String[] method(); At[] at(); boolean cancellable() default false; }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfo.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfo { public boolean cancelled; public void cancel() { cancelled = true; } }',
        'net/minecraft/profiler/Profiler.java': 'package net.minecraft.profiler; public class Profiler { public void startSection(String s) {} public void endSection() {} }',
        'net/minecraft/entity/ai/EntityAIBase.java': '''
package net.minecraft.entity.ai;
public abstract class EntityAIBase {
    public boolean shouldExecute() { return false; }
    public boolean shouldContinueExecuting() { return true; }
    public boolean isInterruptible() { return true; }
    public void startExecuting() {}
    public void resetTask() {}
    public void updateTask() {}
    public int getMutexBits() { return 0; }
}
''',
        'net/minecraft/entity/ai/EntityAITasks.java': '''
package net.minecraft.entity.ai;
import dev.froyln.liteoptimizer.ai.ITaskEntry;
public class EntityAITasks {
    public static class EntityAITaskEntry implements ITaskEntry {
        public final EntityAIBase action;
        public final int priority;
        public boolean using;
        public EntityAITaskEntry(int priority, EntityAIBase action) { this.priority = priority; this.action = action; }
        @Override public EntityAIBase liteoptimizer$getAction() { return action; }
        @Override public int liteoptimizer$getPriority() { return priority; }
        @Override public boolean liteoptimizer$isUsing() { return using; }
        @Override public void liteoptimizer$setUsing(boolean using) { this.using = using; }
    }
}
''',
        'AITasksMixinCheck.java': '''
import dev.froyln.liteoptimizer.ai.*;
import dev.froyln.liteoptimizer.mixin.ai.fast_ai_tasks.EntityAITasksMixin;
import java.lang.reflect.*;
import net.minecraft.entity.ai.*;
import net.minecraft.profiler.Profiler;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public class AITasksMixinCheck {
    static class TestTasks extends EntityAITasksMixin {
        int disabledMask;
        @Override public boolean isControlFlagDisabled(int flag) { return (disabledMask & flag) > 0; }
    }
    static void set(Object obj, String field, Object val) throws Exception {
        Field f = EntityAITasksMixin.class.getDeclaredField(field); f.setAccessible(true); f.set(obj, val);
    }
    static Object get(Object obj, String field) throws Exception {
        Field f = EntityAITasksMixin.class.getDeclaredField(field); f.setAccessible(true); return f.get(obj);
    }
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

    public static void main(String[] args) throws Exception {
        Method init = EntityAITasksMixin.class.getDeclaredMethod("liteoptimizer$replaceSets", Profiler.class, CallbackInfo.class);
        Method remove = EntityAITasksMixin.class.getDeclaredMethod("liteoptimizer$removeTaskFast", EntityAIBase.class, CallbackInfo.class);
        init.setAccessible(true); remove.setAccessible(true);

        // Case (a): [A, B, C], B executing, B.resetTask() removes A -> only C remains
        TestTasks t1 = new TestTasks();
        set(t1, "profiler", new Profiler());
        init.invoke(t1, new Profiler(), new CallbackInfo());
        FastTaskSet tasks1 = (FastTaskSet) get(t1, "liteoptimizer$tasks");
        FastTaskSet exec1 = (FastTaskSet) get(t1, "liteoptimizer$executing");
        EntityAIBase a1 = new EntityAIBase() {};
        EntityAIBase b1 = new EntityAIBase() {
            @Override public void resetTask() {
                try { remove.invoke(t1, a1, new CallbackInfo()); } catch (Exception e) { throw new RuntimeException(e); }
            }
        };
        EntityAIBase c1 = new EntityAIBase() {};
        EntityAITasks.EntityAITaskEntry ea = new EntityAITasks.EntityAITaskEntry(0, a1);
        EntityAITasks.EntityAITaskEntry eb = new EntityAITasks.EntityAITaskEntry(1, b1);
        EntityAITasks.EntityAITaskEntry ec = new EntityAITasks.EntityAITaskEntry(2, c1);
        eb.using = true;
        tasks1.add(ea); tasks1.add(eb); tasks1.add(ec);
        exec1.add(eb);
        remove.invoke(t1, b1, new CallbackInfo());
        check(tasks1.size() == 1 && tasks1.getAt(0) == ec, "case (a) expected only C, got size=" + tasks1.size());
        check(exec1.isEmpty(), "case (a) executing must be empty");

        // Case (b): [A], A executing, A.resetTask() removes A -> empty without ArrayIndexOutOfBoundsException
        TestTasks t2 = new TestTasks();
        set(t2, "profiler", new Profiler());
        init.invoke(t2, new Profiler(), new CallbackInfo());
        FastTaskSet tasks2 = (FastTaskSet) get(t2, "liteoptimizer$tasks");
        FastTaskSet exec2 = (FastTaskSet) get(t2, "liteoptimizer$executing");
        final EntityAIBase[] holder = new EntityAIBase[1];
        EntityAIBase selfRem = new EntityAIBase() {
            @Override public void resetTask() {
                try { remove.invoke(t2, holder[0], new CallbackInfo()); } catch (Exception e) { throw new RuntimeException(e); }
            }
        };
        holder[0] = selfRem;
        EntityAITasks.EntityAITaskEntry es = new EntityAITasks.EntityAITaskEntry(0, selfRem);
        es.using = true;
        tasks2.add(es); exec2.add(es);
        remove.invoke(t2, selfRem, new CallbackInfo());
        check(tasks2.isEmpty() && exec2.isEmpty(), "case (b) tasks and executing must be empty");

        // Case (c): onUpdateTasks() self-removal during updateTask() (like EntityAISkeletonRiders) must not skip next goal
        Method update = EntityAITasksMixin.class.getDeclaredMethod("liteoptimizer$onUpdateTasksFast", CallbackInfo.class);
        update.setAccessible(true);
        for (boolean removeBeforeStart : new boolean[]{false, true}) {
            TestTasks owner = new TestTasks();
            set(owner, "profiler", new Profiler());
            set(owner, "tickRate", 3);
            init.invoke(owner, new Profiler(), new CallbackInfo());
            FastTaskSet registered = (FastTaskSet) get(owner, "liteoptimizer$tasks");
            FastTaskSet active = (FastTaskSet) get(owner, "liteoptimizer$executing");
            int[] calls = new int[2];
            EntityAIBase selfRemoving = new EntityAIBase() {
                void unregister() {
                    try { remove.invoke(owner, this, new CallbackInfo()); }
                    catch (Exception e) { throw new RuntimeException(e); }
                }
                @Override public boolean shouldExecute() {
                    if (removeBeforeStart) unregister();
                    return true;
                }
                @Override public void startExecuting() { calls[0]++; unregister(); }
                @Override public void updateTask() { calls[1]++; }
            };
            registered.add(new EntityAITasks.EntityAITaskEntry(0, selfRemoving));
            update.invoke(owner, new CallbackInfo());
            check(active.isEmpty() && registered.isEmpty() && calls[1] == 0, "removed goal was scheduled");
            check(calls[0] == (removeBeforeStart ? 0 : 1), "unregistered goal started");
        }
        for (int tick : new int[]{0, 1}) {
            TestTasks owner = new TestTasks();
            set(owner, "profiler", new Profiler());
            set(owner, "tickRate", 3);
            set(owner, "tickCount", tick);
            init.invoke(owner, new Profiler(), new CallbackInfo());
            FastTaskSet registered = (FastTaskSet) get(owner, "liteoptimizer$tasks");
            FastTaskSet active = (FastTaskSet) get(owner, "liteoptimizer$executing");
            int[] resets = {0};
            EntityAIBase goal = new EntityAIBase() {
                @Override public boolean shouldContinueExecuting() {
                    try { remove.invoke(owner, this, new CallbackInfo()); }
                    catch (Exception e) { throw new RuntimeException(e); }
                    return false;
                }
                @Override public void resetTask() { resets[0]++; }
            };
            EntityAITasks.EntityAITaskEntry current = new EntityAITasks.EntityAITaskEntry(0, goal);
            current.using = true;
            registered.add(current);
            active.add(current);
            update.invoke(owner, new CallbackInfo());
            check(resets[0] == 1 && active.isEmpty(), "double reset during continuation tick " + tick);
        }
        {
            TestTasks owner = new TestTasks();
            set(owner, "profiler", new Profiler());
            set(owner, "tickRate", 3);
            init.invoke(owner, new Profiler(), new CallbackInfo());
            FastTaskSet registered = (FastTaskSet) get(owner, "liteoptimizer$tasks");
            int[] attempts = {0};
            EntityAIBase churn = new EntityAIBase() {
                @Override public boolean shouldExecute() {
                    if (++attempts[0] > 3) throw new AssertionError("unbounded replacement loop");
                    try { remove.invoke(owner, this, new CallbackInfo()); }
                    catch (Exception e) { throw new RuntimeException(e); }
                    registered.add(new EntityAITasks.EntityAITaskEntry(0, this));
                    return false;
                }
            };
            registered.add(new EntityAITasks.EntityAITaskEntry(0, churn));
            update.invoke(owner, new CallbackInfo());
            check(attempts[0] == 1 && registered.size() == 1, "replacement ran in same pass");
        }
        {
            TestTasks owner = new TestTasks();
            set(owner, "profiler", new Profiler());
            set(owner, "tickRate", 3);
            init.invoke(owner, new Profiler(), new CallbackInfo());
            FastTaskSet registered = (FastTaskSet) get(owner, "liteoptimizer$tasks");
            FastTaskSet active = (FastTaskSet) get(owner, "liteoptimizer$executing");
            EntityAITasks.EntityAITaskEntry candidate = new EntityAITasks.EntityAITaskEntry(2, new EntityAIBase() {
                @Override public int getMutexBits() { return 1; }
                @Override public boolean shouldExecute() { return true; }
            });
            EntityAITasks.EntityAITaskEntry departing = new EntityAITasks.EntityAITaskEntry(0, new EntityAIBase() {
                @Override public int getMutexBits() {
                    try { remove.invoke(owner, this, new CallbackInfo()); }
                    catch (Exception e) { throw new RuntimeException(e); }
                    return 0;
                }
            });
            EntityAITasks.EntityAITaskEntry blocker = new EntityAITasks.EntityAITaskEntry(1, new EntityAIBase() {
                @Override public int getMutexBits() { return 1; }
            });
            departing.using = blocker.using = true;
            registered.add(candidate); registered.add(departing); registered.add(blocker);
            active.add(departing); active.add(blocker);
            update.invoke(owner, new CallbackInfo());
            check(!candidate.using && active.size() == 1 && active.getAt(0) == blocker, "skipped mutex blocker");
        }
        TestTasks t3 = new TestTasks();
        set(t3, "profiler", new Profiler());
        set(t3, "tickRate", 3);
        set(t3, "tickCount", 1); // non-tick branch
        init.invoke(t3, new Profiler(), new CallbackInfo());
        FastTaskSet tasks3 = (FastTaskSet) get(t3, "liteoptimizer$tasks");
        FastTaskSet exec3 = (FastTaskSet) get(t3, "liteoptimizer$executing");
        int[] ticked = new int[2];
        final EntityAIBase[] trapHolder = new EntityAIBase[1];
        EntityAIBase trap = new EntityAIBase() {
            @Override public void updateTask() {
                ticked[0]++;
                try { remove.invoke(t3, trapHolder[0], new CallbackInfo()); } catch (Exception e) { throw new RuntimeException(e); }
            }
        };
        trapHolder[0] = trap;
        EntityAIBase follow = new EntityAIBase() {
            @Override public void updateTask() { ticked[1]++; }
        };
        EntityAITasks.EntityAITaskEntry eTrap = new EntityAITasks.EntityAITaskEntry(0, trap);
        EntityAITasks.EntityAITaskEntry eFollow = new EntityAITasks.EntityAITaskEntry(1, follow);
        eTrap.using = true; eFollow.using = true;
        tasks3.add(eTrap); tasks3.add(eFollow);
        exec3.add(eTrap); exec3.add(eFollow);
        update.invoke(t3, new CallbackInfo());
        check(ticked[0] == 1 && ticked[1] == 1, "self-removal during updateTask skipped following goal: " + java.util.Arrays.toString(ticked));

        // Case (d): non-tick loop removing an earlier executing goal during shouldContinueExecuting must not skip following goal
        TestTasks t4 = new TestTasks();
        set(t4, "profiler", new Profiler());
        set(t4, "tickRate", 3);
        set(t4, "tickCount", 1);
        init.invoke(t4, new Profiler(), new CallbackInfo());
        FastTaskSet tasks4 = (FastTaskSet) get(t4, "liteoptimizer$tasks");
        FastTaskSet exec4 = (FastTaskSet) get(t4, "liteoptimizer$executing");
        int[] cont = new int[3];
        EntityAIBase g0 = new EntityAIBase() {
            @Override public boolean shouldContinueExecuting() { cont[0]++; return true; }
        };
        EntityAIBase g1 = new EntityAIBase() {
            @Override public boolean shouldContinueExecuting() {
                cont[1]++;
                try { remove.invoke(t4, g0, new CallbackInfo()); } catch (Exception e) { throw new RuntimeException(e); }
                return true;
            }
        };
        EntityAIBase g2 = new EntityAIBase() {
            @Override public boolean shouldContinueExecuting() { cont[2]++; return true; }
        };
        EntityAITasks.EntityAITaskEntry eg0 = new EntityAITasks.EntityAITaskEntry(0, g0);
        EntityAITasks.EntityAITaskEntry eg1 = new EntityAITasks.EntityAITaskEntry(1, g1);
        EntityAITasks.EntityAITaskEntry eg2 = new EntityAITasks.EntityAITaskEntry(2, g2);
        eg0.using = eg1.using = eg2.using = true;
        tasks4.add(eg0); tasks4.add(eg1); tasks4.add(eg2);
        exec4.add(eg0); exec4.add(eg1); exec4.add(eg2);
        update.invoke(t4, new CallbackInfo());
        check(cont[0] == 1 && cont[1] == 1 && cont[2] == 1, "removing earlier executing goal skipped g2: " + java.util.Arrays.toString(cont));

        // Case (e): overridable isControlFlagDisabled blocks mutex-bit-1 task from starting
        TestTasks t5 = new TestTasks();
        t5.disabledMask = 1;
        set(t5, "profiler", new Profiler());
        set(t5, "tickRate", 3);
        set(t5, "tickCount", 0); // tick branch calls canUse
        init.invoke(t5, new Profiler(), new CallbackInfo());
        FastTaskSet tasks5 = (FastTaskSet) get(t5, "liteoptimizer$tasks");
        FastTaskSet exec5 = (FastTaskSet) get(t5, "liteoptimizer$executing");
        boolean[] started = new boolean[1];
        EntityAIBase running = new EntityAIBase() {
            @Override public boolean shouldContinueExecuting() { return true; }
        };
        EntityAIBase blocked = new EntityAIBase() {
            @Override public int getMutexBits() { return 1; }
            @Override public boolean shouldExecute() { return true; }
            @Override public void startExecuting() { started[0] = true; }
        };
        EntityAITasks.EntityAITaskEntry er = new EntityAITasks.EntityAITaskEntry(0, running);
        EntityAITasks.EntityAITaskEntry ebl = new EntityAITasks.EntityAITaskEntry(1, blocked);
        er.using = true;
        tasks5.add(er); tasks5.add(ebl);
        exec5.add(er);
        update.invoke(t5, new CallbackInfo());
        check(!started[0] && !ebl.using, "overridden isControlFlagDisabled must block mutex bit 1");
        System.out.println("PASS EntityAITasksMixin: reentrant removeTask in resetTask, onUpdateTasks, and isControlFlagDisabled override handled cleanly");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='ai-tasks-mixin-') as tmp:
        sources = write_files(tmp, stubs) + [
            str(src / 'ai/FastTaskSet.java'),
            str(src / 'ai/ITaskEntry.java'),
            str(src / 'mixin/ai/fast_ai_tasks/EntityAITaskEntryMixin.java'),
            str(src / 'mixin/ai/fast_ai_tasks/EntityAITasksMixin.java'),
        ]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'AITasksMixinCheck'], check=True)


def main():
    check_fast_task_set()
    check_ai_tasks_mixin()
    check_gamerules()
    check_fast_explosions()
    check_hoppers()
    check_path_node_cache()
    print('All World & AI pack checks passed')


if __name__ == '__main__':
    main()
