#!/usr/bin/env python3
"""Verify Pack 4 (Memory, Boot & Network Pack) on Java 8 without launching Minecraft."""
from importlib import import_module
import json
import os
from pathlib import Path
import subprocess
import tempfile

dependencies = import_module('check-dependencies')
java, javac = dependencies.jdk_commands()
netty_jar = dependencies.binary_jar('io.netty/netty-all/4.1.9.Final')
guava_jar = dependencies.binary_jar('com.google.guava/guava/21.0')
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


def check_nbt_tag_pool():
    stubs = {
        'net/minecraft/nbt/NBTBase.java': 'package net.minecraft.nbt; public abstract class NBTBase { public abstract byte getId(); }',
        'dev/froyln/liteoptimizer/mixin/memory/nbt_tag_pooling/NBTBaseInvoker.java': '''
package dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling;
import java.io.DataInput;
import java.io.IOException;
import net.minecraft.nbt.NBTSizeTracker;
public interface NBTBaseInvoker {
    void liteoptimizer$read(DataInput input, int depth, NBTSizeTracker sizeTracker) throws IOException;
}
''',
        'net/minecraft/nbt/NBTPrimitive.java': 'package net.minecraft.nbt; public abstract class NBTPrimitive extends NBTBase {}',
        'net/minecraft/nbt/NBTSizeTracker.java': '''
package net.minecraft.nbt;
public class NBTSizeTracker {
    public long readBits;
    public void read(long bits) { this.readBits += bits; }
}
''',
        'net/minecraft/nbt/NBTTagByte.java': '''
package net.minecraft.nbt;
public class NBTTagByte extends NBTPrimitive {
    private byte data;
    public NBTTagByte(byte d) { this.data = d; }
    public byte getByte() { return data; }
    @Override public byte getId() { return 1; }
}
''',
        'net/minecraft/nbt/NBTTagShort.java': '''
package net.minecraft.nbt;
public class NBTTagShort extends NBTPrimitive {
    private short data;
    public NBTTagShort(short d) { this.data = d; }
    public short getShort() { return data; }
    @Override public byte getId() { return 2; }
}
''',
        'net/minecraft/nbt/NBTTagInt.java': '''
package net.minecraft.nbt;
public class NBTTagInt extends NBTPrimitive {
    private int data;
    public NBTTagInt(int d) { this.data = d; }
    public int getInt() { return data; }
    @Override public byte getId() { return 3; }
}
''',
        'net/minecraft/nbt/NBTTagLong.java': '''
package net.minecraft.nbt;
public class NBTTagLong extends NBTPrimitive {
    private long data;
    public NBTTagLong(long d) { this.data = d; }
    public long getLong() { return data; }
    @Override public byte getId() { return 4; }
}
''',
        'net/minecraft/nbt/NBTTagFloat.java': '''
package net.minecraft.nbt;
public class NBTTagFloat extends NBTPrimitive {
    private float data;
    public NBTTagFloat(float d) { this.data = d; }
    public float getFloat() { return data; }
    @Override public byte getId() { return 5; }
}
''',
        'net/minecraft/nbt/NBTTagDouble.java': '''
package net.minecraft.nbt;
public class NBTTagDouble extends NBTPrimitive {
    private double data;
    public NBTTagDouble(double d) { this.data = d; }
    public double getDouble() { return data; }
    @Override public byte getId() { return 6; }
}
''',
        'net/minecraft/nbt/NBTTagString.java': '''
package net.minecraft.nbt;
import java.util.Objects;
public class NBTTagString extends NBTBase {
    private String data;
    public NBTTagString(String d) { this.data = Objects.requireNonNull(d, "Null string not allowed"); }
    public String getString() { return data; }
    @Override public byte getId() { return 8; }
}
''',
        'NbtPoolCheck.java': '''
import dev.froyln.liteoptimizer.memory.NbtTagPool;
import java.io.*;
import net.minecraft.nbt.*;

public class NbtPoolCheck {
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

    public static void main(String[] args) throws Exception {
        NBTSizeTracker listTracker = new NBTSizeTracker();
        try {
            NbtTagPool.initialListCapacity((byte) 1, -1, listTracker);
            throw new AssertionError("negative list length accepted");
        } catch (IOException expected) {
            check(listTracker.readBits == 0, "negative list changed size accounting");
        }
        try {
            NbtTagPool.initialListCapacity((byte) 0, 1, listTracker);
            throw new AssertionError("type 0 non-empty list accepted");
        } catch (RuntimeException expected) {
            check("Missing type on ListTag".equals(expected.getMessage()),
                  "unexpected message for type 0 list: " + expected.getMessage());
            check(listTracker.readBits == 0, "type 0 list changed size accounting");
        }
        NBTSizeTracker moddedTracker = new NBTSizeTracker();
        check(NbtTagPool.initialListCapacity((byte) 13, 5, moddedTracker) == 5,
              "modded tag ID > 12 rejected");
        check(moddedTracker.readBits == 32L * 5, "modded list size accounting");
        NBTSizeTracker cappedTracker = new NBTSizeTracker();
        check(NbtTagPool.initialListCapacity((byte) 13, Integer.MAX_VALUE, cappedTracker) == 1024,
              "unbounded modded list allocation");
        check(cappedTracker.readBits == 32L * Integer.MAX_VALUE, "capped modded list accounting");
        check(NbtTagPool.initialListCapacity((byte) 0, 0, listTracker) == 0, "empty list");
        check(NbtTagPool.initialListCapacity((byte) 12, Integer.MAX_VALUE, listTracker) == 1024,
              "unbounded initial allocation");
        check(listTracker.readBits == 32L * Integer.MAX_VALUE, "full list accounting");
        for (int b = -128; b <= 127; b++) {
            NBTTagByte t1 = NbtTagPool.ofByte((byte) b);
            NBTTagByte t2 = NbtTagPool.ofByte((byte) b);
            check(t1 == t2 && t1.getByte() == (byte) b, "byte cache mismatch " + b);
        }
        for (int v = -128; v <= 1024; v++) {
            check(NbtTagPool.ofShort((short) v) == NbtTagPool.ofShort((short) v), "short cache " + v);
            check(NbtTagPool.ofInt(v) == NbtTagPool.ofInt(v), "int cache " + v);
            check(NbtTagPool.ofLong(v) == NbtTagPool.ofLong(v), "long cache " + v);
        }
        check(NbtTagPool.ofShort((short) 1025) != NbtTagPool.ofShort((short) 1025), "short outside cache");
        check(NbtTagPool.ofInt(-129) != NbtTagPool.ofInt(-129), "int outside cache");
        check(NbtTagPool.ofLong(1025L) != NbtTagPool.ofLong(1025L), "long outside cache");

        check(NbtTagPool.ofFloat(0.0F) == NbtTagPool.ofFloat(0.0F), "float +0");
        check(NbtTagPool.ofFloat(1.0F) == NbtTagPool.ofFloat(1.0F), "float 1");
        NBTTagFloat negZeroF = NbtTagPool.ofFloat(-0.0F);
        check(negZeroF != NbtTagPool.ofFloat(0.0F) && Float.floatToRawIntBits(negZeroF.getFloat()) == Float.floatToRawIntBits(-0.0F), "float -0 bits");
        check(Float.isNaN(NbtTagPool.ofFloat(Float.NaN).getFloat()), "float NaN");

        check(NbtTagPool.ofDouble(0.0D) == NbtTagPool.ofDouble(0.0D), "double +0");
        check(NbtTagPool.ofDouble(1.0D) == NbtTagPool.ofDouble(1.0D), "double 1");
        NBTTagDouble negZeroD = NbtTagPool.ofDouble(-0.0D);
        check(negZeroD != NbtTagPool.ofDouble(0.0D) && Double.doubleToRawLongBits(negZeroD.getDouble()) == Double.doubleToRawLongBits(-0.0D), "double -0 bits");
        check(Double.isNaN(NbtTagPool.ofDouble(Double.NaN).getDouble()), "double NaN");

        check(NbtTagPool.ofString("") == NbtTagPool.ofString(""), "empty string cache");
        check(((NBTTagString) NbtTagPool.ofString("hi")).getString().equals("hi"), "non-empty string");
        boolean threwNpe = false;
        try { NbtTagPool.ofString(null); } catch (NullPointerException e) {
            threwNpe = "Null string not allowed".equals(e.getMessage());
        }
        check(threwNpe, "ofString(null) must throw NPE with vanilla message");

        // Exact NBTSizeTracker bit counts and poolable IDs
        byte[] ids = {1, 2, 3, 4, 5, 6, 8};
        long[] expectedBits = {72L, 80L, 96L, 128L, 96L, 128L, 288L + 16L * 5};
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        dos.writeByte(42);
        dos.writeShort(100);
        dos.writeInt(200);
        dos.writeLong(300L);
        dos.writeFloat(1.0F);
        dos.writeDouble(0.0D);
        dos.writeUTF("hello");
        DataInputStream dis = new DataInputStream(new ByteArrayInputStream(baos.toByteArray()));
        for (int i = 0; i < ids.length; i++) {
            NBTSizeTracker tr = new NBTSizeTracker();
            check(NbtTagPool.isPoolableId(ids[i]), "id should be poolable: " + ids[i]);
            NBTBase tag = NbtTagPool.readPooledTag(ids[i], dis, tr);
            check(tag != null && tag.getId() == ids[i], "tag id mismatch: " + ids[i]);
            check(tr.readBits == expectedBits[i], "tracker bits mismatch for id " + ids[i] + ": " + tr.readBits + " != " + expectedBits[i]);
            if (ids[i] == 1) check(tag == NbtTagPool.ofByte((byte) 42), "read byte pooled");
            if (ids[i] == 2) check(tag == NbtTagPool.ofShort((short) 100), "read short pooled");
            if (ids[i] == 3) check(tag == NbtTagPool.ofInt(200), "read int pooled");
            if (ids[i] == 4) check(tag == NbtTagPool.ofLong(300L), "read long pooled");
            if (ids[i] == 5) check(tag == NbtTagPool.ofFloat(1.0F), "read float pooled");
            if (ids[i] == 6) check(tag == NbtTagPool.ofDouble(0.0D), "read double pooled");
        }
        for (byte nonPool : new byte[]{0, 7, 9, 10, 11, 12, 99}) {
            check(!NbtTagPool.isPoolableId(nonPool), "non-poolable id " + nonPool);
            check(NbtTagPool.readPooledTag(nonPool, dis, new NBTSizeTracker()) == null, "non-poolable read null " + nonPool);
        }
        boolean threwEof = false;
        try {
            NbtTagPool.readPooledTag((byte) 3, new DataInputStream(new ByteArrayInputStream(new byte[1])), new NBTSizeTracker());
        } catch (EOFException e) {
            threwEof = true;
        }
        check(threwEof, "EOFException must propagate");
        class InvokerTag extends NBTBase implements dev.froyln.liteoptimizer.mixin.memory.nbt_tag_pooling.NBTBaseInvoker {
            int seenDepth = -1;
            int seenByte = -1;
            @Override public byte getId() { return 10; }
            @Override public void liteoptimizer$read(DataInput input, int depth, NBTSizeTracker sizeTracker) throws IOException {
                this.seenDepth = depth;
                this.seenByte = input.readByte();
                sizeTracker.read(16L);
            }
        }
        InvokerTag nonPooled = new InvokerTag();
        NBTSizeTracker invokerTracker = new NBTSizeTracker();
        NbtTagPool.readNonPooledTag(nonPooled, new DataInputStream(new ByteArrayInputStream(new byte[]{7})), 3, invokerTracker);
        check(nonPooled.seenDepth == 3 && nonPooled.seenByte == 7 && invokerTracker.readBits == 16L, "readNonPooledTag bridge mismatch");
        System.out.println("PASS NbtTagPool: caches, sign bits, NPE message, tracker counts, and EOF propagation");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='nbt-pool-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'memory/NbtTagPool.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'NbtPoolCheck'], check=True)


def check_compact_models():
    stubs = {
        'net/minecraft/client/renderer/block/model/BakedQuad.java': 'package net.minecraft.client.renderer.block.model; public class BakedQuad { public final int id; public BakedQuad(int id) { this.id = id; } }',
        'net/minecraft/util/EnumFacing.java': 'package net.minecraft.util; public enum EnumFacing { DOWN, UP, NORTH, SOUTH, WEST, EAST; }',
        'CompactModelCheck.java': '''
import dev.froyln.liteoptimizer.memory.CompactModelHelper;
import java.lang.reflect.Field;
import java.util.*;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.util.EnumFacing;

public class CompactModelCheck {
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) throws Exception {
        check(CompactModelHelper.compactList(null) == null, "null list");
        List<BakedQuad> empty = CompactModelHelper.compactList(new ArrayList<>());
        check(empty == Collections.<BakedQuad>emptyList(), "empty list canonical");
        BakedQuad q1 = new BakedQuad(1), q2 = new BakedQuad(2);
        List<BakedQuad> oneList = new ArrayList<>();
        oneList.add(q1);
        List<BakedQuad> single = CompactModelHelper.compactList(oneList);
        check(single.size() == 1 && single.get(0) == q1 && single.getClass().getName().contains("SingletonList"), "singleton list");

        ArrayList<BakedQuad> twoList = new ArrayList<>(16);
        twoList.add(q1);
        twoList.add(q2);
        List<BakedQuad> trimmed = CompactModelHelper.compactList(twoList);
        check(trimmed == twoList && trimmed.size() == 2, "trimmed list identity");
        Field elementData = ArrayList.class.getDeclaredField("elementData");
        elementData.setAccessible(true);
        check(((Object[]) elementData.get(trimmed)).length == 2, "ArrayList not trimmed to size");

        Map<EnumFacing, List<BakedQuad>> f1 = new EnumMap<>(EnumFacing.class);
        Map<EnumFacing, List<BakedQuad>> f2 = new EnumMap<>(EnumFacing.class);
        for (EnumFacing f : EnumFacing.values()) {
            f1.put(f, new ArrayList<>());
            f2.put(f, new ArrayList<>());
        }
        Map<EnumFacing, List<BakedQuad>> c1 = CompactModelHelper.compactFaceQuads(f1);
        Map<EnumFacing, List<BakedQuad>> c2 = CompactModelHelper.compactFaceQuads(f2);
        check(c1 == c2 && c1.size() == 6, "empty face maps must share canonical instance");
        check(CompactModelHelper.compactFaceQuads(c1) == c1, "idempotent canonical map");

        Map<EnumFacing, List<BakedQuad>> mixed = new EnumMap<>(EnumFacing.class);
        for (EnumFacing f : EnumFacing.values()) mixed.put(f, new ArrayList<>());
        mixed.get(EnumFacing.UP).add(q1);
        ArrayList<BakedQuad> north = new ArrayList<>(10);
        north.add(q1);
        north.add(q2);
        mixed.put(EnumFacing.NORTH, north);
        Map<EnumFacing, List<BakedQuad>> cm = CompactModelHelper.compactFaceQuads(mixed);
        check(cm != mixed, "mixed map must copy instead of mutating caller map");
        mixed.get(EnumFacing.DOWN).add(q1);
        check(mixed.get(EnumFacing.DOWN).size() == 1, "caller map list must remain mutable");
        check(cm.get(EnumFacing.DOWN) == Collections.<BakedQuad>emptyList(), "empty face compacted");
        check(cm.get(EnumFacing.UP).getClass().getName().contains("SingletonList"), "single face compacted");
        check(((Object[]) elementData.get(cm.get(EnumFacing.NORTH))).length == 2, "multi face trimmed");

        Map<EnumFacing, List<BakedQuad>> roRaw = new EnumMap<>(EnumFacing.class);
        for (EnumFacing f : EnumFacing.values()) roRaw.put(f, new ArrayList<>());
        roRaw.get(EnumFacing.EAST).add(q1);
        Map<EnumFacing, List<BakedQuad>> ro = Collections.unmodifiableMap(roRaw);
        Map<EnumFacing, List<BakedQuad>> cro = CompactModelHelper.compactFaceQuads(ro);
        check(cro != ro && cro.get(EnumFacing.DOWN) == Collections.<BakedQuad>emptyList(), "unmodifiable map compacted via copy without throwing");
        System.out.println("PASS CompactModelHelper: empty/singleton/trim, shared empty map, copy-on-change, and unmodifiable resilience");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='compact-models-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'memory/CompactModelHelper.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', tmp, 'CompactModelCheck'], check=True)
    sbm_text = (src / 'mixin/memory/compact_baked_models/SimpleBakedModelMixin.java').read_text(encoding='utf-8')
    assert 'getClass() != SimpleBakedModel.class' in sbm_text, 'SimpleBakedModelMixin must guard subclass constructors'


def check_lazy_chunk_entities():
    mixin_text = (src / 'mixin/memory/lazy_chunk_entities/ClassInheritanceMultiMapMixin.java').read_text(encoding='utf-8')
    for token in (
        'Lcom/google/common/collect/Maps;newHashMap()Ljava/util/HashMap;',
        'Lcom/google/common/collect/Sets;newIdentityHashSet()Ljava/util/Set;',
        'Lcom/google/common/collect/Lists;newArrayList()Ljava/util/ArrayList;',
        'Collections.emptyMap()',
        'Collections.emptySet()',
        'Collections.emptyList()',
        'Collections.emptyIterator()',
        'synchronized (ALL_KNOWN)',
        'Don\'t know how to search for ',
        'liteoptimizer$ensureInitialized()',
    ):
        assert token in mixin_text, f'Missing token in ClassInheritanceMultiMapMixin: {token}'

    stubs = {
        'org/spongepowered/asm/mixin/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value(); }',
        'org/spongepowered/asm/mixin/Shadow.java': 'package org.spongepowered.asm.mixin; public @interface Shadow {}',
        'org/spongepowered/asm/mixin/Final.java': 'package org.spongepowered.asm.mixin; public @interface Final {}',
        'org/spongepowered/asm/mixin/Mutable.java': 'package org.spongepowered.asm.mixin; public @interface Mutable {}',
        'org/spongepowered/asm/mixin/Unique.java': 'package org.spongepowered.asm.mixin; public @interface Unique {}',
        'org/spongepowered/asm/mixin/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); String target() default ""; int ordinal() default -1; }',
        'org/spongepowered/asm/mixin/injection/Inject.java': 'package org.spongepowered.asm.mixin.injection; public @interface Inject { String[] method(); At[] at(); boolean cancellable() default false; }',
        'org/spongepowered/asm/mixin/injection/Redirect.java': 'package org.spongepowered.asm.mixin.injection; public @interface Redirect { String[] method(); At at(); }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfo.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfo { public boolean cancelled; public void cancel() { cancelled = true; } }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfoReturnable<T> extends CallbackInfo { public T value; public void setReturnValue(T v) { value = v; cancelled = true; } }',
        'net/minecraft/util/ClassInheritanceMultiMap.java': 'package net.minecraft.util; public class ClassInheritanceMultiMap<T> {}',
        'LazyMapCheck.java': '''
import dev.froyln.liteoptimizer.mixin.memory.lazy_chunk_entities.ClassInheritanceMultiMapMixin;
import java.lang.reflect.*;
import java.util.*;
import org.spongepowered.asm.mixin.injection.callback.*;

public class LazyMapCheck {
    static class Base {}
    static class Sub extends Base {}
    static class Other {}
    static class TestMixin extends ClassInheritanceMultiMapMixin<Base> {}
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

    public static void main(String[] args) throws Exception {
        Field allKnownF = ClassInheritanceMultiMapMixin.class.getDeclaredField("ALL_KNOWN");
        Field mapF = ClassInheritanceMultiMapMixin.class.getDeclaredField("map");
        Field knownF = ClassInheritanceMultiMapMixin.class.getDeclaredField("knownKeys");
        Field baseF = ClassInheritanceMultiMapMixin.class.getDeclaredField("baseClass");
        Field valuesF = ClassInheritanceMultiMapMixin.class.getDeclaredField("values");
        Field initF = ClassInheritanceMultiMapMixin.class.getDeclaredField("liteoptimizer$initialized");
        for (Field f : new Field[]{allKnownF, mapF, knownF, baseF, valuesF, initF}) f.setAccessible(true);
        allKnownF.set(null, new HashSet<Class<?>>());

        TestMixin m = new TestMixin();
        baseF.set(m, Base.class);

        Method assignEmpty = ClassInheritanceMultiMapMixin.class.getDeclaredMethod("liteoptimizer$assignEmptyDefaults", Class.class, CallbackInfo.class);
        Method deferCreate = ClassInheritanceMultiMapMixin.class.getDeclaredMethod("liteoptimizer$deferCreateLookup", Class.class, CallbackInfo.class);
        Method emptyInitLookup = ClassInheritanceMultiMapMixin.class.getDeclaredMethod("liteoptimizer$emptyInitializeLookup", Class.class, CallbackInfoReturnable.class);
        Method initOnAdd = ClassInheritanceMultiMapMixin.class.getDeclaredMethod("liteoptimizer$initOnAdd", Object.class, CallbackInfoReturnable.class);
        Method emptyRemove = ClassInheritanceMultiMapMixin.class.getDeclaredMethod("liteoptimizer$emptyRemove", Object.class, CallbackInfoReturnable.class);
        Method emptyContains = ClassInheritanceMultiMapMixin.class.getDeclaredMethod("liteoptimizer$emptyContains", Object.class, CallbackInfoReturnable.class);
        for (Method method : new Method[]{assignEmpty, deferCreate, emptyInitLookup, initOnAdd, emptyRemove, emptyContains}) method.setAccessible(true);

        assignEmpty.invoke(m, Base.class, new CallbackInfo());
        check(mapF.get(m) == Collections.emptyMap(), "map should be emptyMap");
        check(knownF.get(m) == Collections.emptySet(), "knownKeys should be emptySet");
        check(valuesF.get(m) == Collections.emptyList(), "values should be emptyList");
        check(!initF.getBoolean(m), "must stay uninitialized");

        CallbackInfo ci = new CallbackInfo();
        deferCreate.invoke(m, Sub.class, ci);
        check(ci.cancelled && ((Set<?>) allKnownF.get(null)).contains(Sub.class), "createLookup deferred and recorded");

        CallbackInfoReturnable<Class<?>> cirLookup = new CallbackInfoReturnable<>();
        emptyInitLookup.invoke(m, Sub.class, cirLookup);
        check(cirLookup.cancelled && cirLookup.value == Sub.class, "valid empty lookup returns class");

        boolean badLookup = false;
        try {
            emptyInitLookup.invoke(m, Other.class, new CallbackInfoReturnable<>());
        } catch (InvocationTargetException e) {
            badLookup = e.getCause() instanceof IllegalArgumentException;
        }
        check(badLookup, "invalid empty lookup must throw IAE");

        CallbackInfoReturnable<Boolean> cirRem = new CallbackInfoReturnable<>();
        emptyRemove.invoke(m, new Sub(), cirRem);
        check(cirRem.cancelled && !cirRem.value, "empty remove returns false");

        boolean nullRem = false;
        try { emptyRemove.invoke(m, null, new CallbackInfoReturnable<>()); } catch (InvocationTargetException e) {
            nullRem = e.getCause() instanceof NullPointerException;
        }
        check(nullRem, "remove(null) must throw NPE");

        CallbackInfoReturnable<Boolean> cirCont = new CallbackInfoReturnable<>();
        emptyContains.invoke(m, new Sub(), cirCont);
        check(cirCont.cancelled && !cirCont.value, "empty contains returns false");

        boolean badCont = false;
        try { emptyContains.invoke(m, new Other(), new CallbackInfoReturnable<>()); } catch (InvocationTargetException e) {
            badCont = e.getCause() instanceof IllegalArgumentException;
        }
        check(badCont, "contains(invalid) must throw IAE");

        initOnAdd.invoke(m, new Sub(), new CallbackInfoReturnable<>());
        check(initF.getBoolean(m), "add initializes map");
        check(mapF.get(m) instanceof HashMap && valuesF.get(m) instanceof ArrayList, "real backing collections created");
        check(((Map<?, ?>) mapF.get(m)).get(Base.class) == valuesF.get(m), "baseClass mapped to values");
        check(((Set<?>) knownF.get(m)).contains(Base.class) && ((Set<?>) knownF.get(m)).size() == 1, "only baseClass eagerly added");

        CallbackInfoReturnable<Class<?>> cirPost = new CallbackInfoReturnable<>();
        emptyInitLookup.invoke(m, Sub.class, cirPost);
        check(!cirPost.cancelled, "after init, vanilla initializeClassLookup runs");
        System.out.println("PASS ClassInheritanceMultiMapMixin: zero-alloc defaults, empty guards, and lazy init transition");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='lazy-map-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'mixin/memory/lazy_chunk_entities/ClassInheritanceMultiMapMixin.java')]
        subprocess.run([javac, '-source', '8', '-target', '8', '-cp', guava_jar, '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', os.pathsep.join([tmp, str(guava_jar)]), 'LazyMapCheck'], check=True)


def check_parallel_mipmaps():
    stubs = {
        'org/apache/commons/io/IOUtils.java': 'package org.apache.commons.io; import java.io.*; public class IOUtils { public static void closeQuietly(Closeable c) { if (c != null) try { c.close(); } catch (IOException ignored) {} } }',
        'org/apache/logging/log4j/LogManager.java': 'package org.apache.logging.log4j; public class LogManager { public static Logger getLogger(String n) { return new Logger(); } }',
        'org/apache/logging/log4j/Logger.java': 'package org.apache.logging.log4j; public class Logger { public void info(String s, Object... a) {} public void warn(String s, Object... a) {} }',
        'dev/froyln/liteoptimizer/config/Config.java': 'package dev.froyln.liteoptimizer.config; import org.apache.logging.log4j.*; public class Config { public static final Logger LOG = LogManager.getLogger("Test"); }',
        'net/minecraft/util/ResourceLocation.java': '''
package net.minecraft.util;
import java.util.Objects;
public class ResourceLocation {
    private final String ns, path;
    public ResourceLocation(String full) { int i = full.indexOf(':'); ns = i < 0 ? "minecraft" : full.substring(0, i); path = i < 0 ? full : full.substring(i + 1); }
    public ResourceLocation(String ns, String path) { this.ns = ns; this.path = path; }
    public String getNamespace() { return ns; }
    public String getPath() { return path; }
    @Override public boolean equals(Object o) { return o instanceof ResourceLocation && ns.equals(((ResourceLocation) o).ns) && path.equals(((ResourceLocation) o).path); }
    @Override public int hashCode() { return Objects.hash(ns, path); }
}
''',
        'net/minecraft/client/resources/IResource.java': 'package net.minecraft.client.resources; import java.io.*; public interface IResource extends Closeable { InputStream getInputStream(); }',
        'net/minecraft/client/resources/IResourceManager.java': 'package net.minecraft.client.resources; import java.io.*; import net.minecraft.util.ResourceLocation; public interface IResourceManager { IResource getResource(ResourceLocation l) throws IOException; }',
        'net/minecraft/client/renderer/texture/TextureAtlasSprite.java': '''
package net.minecraft.client.renderer.texture;
import java.io.*;
import java.util.*;
import net.minecraft.client.resources.IResource;
public class TextureAtlasSprite {
    private final String name;
    public List<int[][]> frames = new ArrayList<>();
    public int mipCalls;
    public boolean throwOnMipmap;
    public TextureAtlasSprite(String name) { this.name = name; }
    public String getIconName() { return name; }
    public int getFrameCount() { return frames.size(); }
    public int[][] getFrameTextureData(int i) { return frames.get(i); }
    public void setFramesTextureData(List<int[][]> f) { this.frames = f; }
    public void clearFramesTextureData() { frames.clear(); }
    public void loadSpriteFrames(IResource res, int levels) throws IOException {
        int[][] data = new int[levels][];
        data[0] = new int[]{name.hashCode() | 0xFF000000, 0xFF112233, 0xFF445566, 0xFF778899};
        frames.add(data);
    }
    public void generateMipmaps(int levels) {
        mipCalls++;
        if (throwOnMipmap) {
            throw new RuntimeException("boom");
        }
        List<int[][]> out = new ArrayList<>();
        for (int[][] f : frames) {
            int[][] m = new int[levels + 1][];
            m[0] = f[0];
            for (int l = 1; l <= levels; l++) {
                int len = Math.max(1, m[l - 1].length / 4);
                m[l] = new int[len];
                for (int i = 0; i < len; i++) m[l][i] = m[l - 1][i * 4] ^ l;
            }
            out.add(m);
        }
        frames = out;
    }
}
''',
        'dev/froyln/liteoptimizer/boot/TexturePreloader.java': '''
package dev.froyln.liteoptimizer.boot;
import java.util.*;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
public final class TexturePreloader {
    public static final Set<TextureAtlasSprite> PRELOADED = new HashSet<>();
    public static boolean isPreloadedSprite(Object atlas, TextureAtlasSprite s) { return PRELOADED.contains(s); }
    public static void preparePreloadedFrames(TextureAtlasSprite s, int frameLevels) {
        List<int[][]> copy = new ArrayList<>();
        for (int i = 0; i < s.getFrameCount(); i++) copy.add(Arrays.copyOf(s.getFrameTextureData(i), frameLevels));
        s.setFramesTextureData(copy);
    }
}
''',
        'ParallelMipmapsCheck.java': '''
import dev.froyln.liteoptimizer.boot.*;
import java.io.*;
import java.util.*;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.*;
import net.minecraft.util.ResourceLocation;

public class ParallelMipmapsCheck {
    static class CustomSprite extends TextureAtlasSprite { CustomSprite(String n) { super(n); } }
    static class ThrowingSprite extends TextureAtlasSprite {
        ThrowingSprite(String n) { super(n); }
        @Override public void generateMipmaps(int levels) { throw new RuntimeException("boom"); }
    }
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

    static java.lang.ref.WeakReference<TextureAtlasSprite> abort(Object atlas, IResourceManager mgr, TextureAtlasSprite missing) {
        TextureAtlasSprite orphan = new TextureAtlasSprite("minecraft:blocks/orphan");
        ParallelMipmapGenerator.generateParallel(atlas, mgr, Arrays.asList(missing, orphan), missing, 2, "textures");
        check(orphan.mipCalls == 1, "orphan not generated");
        return new java.lang.ref.WeakReference<>(orphan);
    }

    static void checkPartialWorkerRejection(Object atlas, IResourceManager mgr, TextureAtlasSprite missing) throws Exception {
        TextureAtlasSprite p0 = new TextureAtlasSprite("minecraft:blocks/partial_0");
        p0.frames.add(new int[][]{new int[]{0xFF102030, 0xFF203040, 0xFF304050, 0xFF405060}});
        TexturePreloader.PRELOADED.add(p0);
        TextureAtlasSprite p1 = new TextureAtlasSprite("minecraft:blocks/partial_1");

        java.lang.reflect.Field poolField = BootScheduler.class.getDeclaredField("bootPool");
        poolField.setAccessible(true);
        java.util.concurrent.ThreadPoolExecutor previousPool = (java.util.concurrent.ThreadPoolExecutor) poolField.get(null);
        java.util.concurrent.atomic.AtomicBoolean firstDone = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.ThreadPoolExecutor rejectingPool = new java.util.concurrent.ThreadPoolExecutor(
                1, 1, 0L, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>()) {
            private int count;
            @Override
            public void execute(Runnable command) {
                if (count++ == 0) {
                    super.execute(() -> {
                        try {
                            Thread.sleep(60L);
                            command.run();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        } finally {
                            firstDone.set(true);
                        }
                    });
                } else {
                    throw new java.util.concurrent.RejectedExecutionException("synthetic rejection");
                }
            }
        };
        poolField.set(null, rejectingPool);
        try {
            ParallelMipmapGenerator.generateParallel(atlas, mgr, Arrays.asList(missing, p0, p1), missing, 2, "textures");
        } finally {
            poolField.set(null, previousPool);
            rejectingPool.shutdownNow();
        }
        check(firstDone.get(), "generateParallel returned before accepted worker finished");
        check(ParallelMipmapGenerator.consumeCompleted(atlas, p0), "accepted preloaded sprite should be completed");
        check(!ParallelMipmapGenerator.consumeCompleted(atlas, p1), "rejected plain sprite must stay uncompleted");
        check(p1.getFrameCount() == 0, "rejected non-preloaded sprite must have base frames cleared");
        p1.loadSpriteFrames(mgr.getResource(new ResourceLocation(p1.getIconName())), 3);
        check(p1.getFrameCount() == 1, "vanilla retry after rejection must not duplicate frames");
    }

    public static void main(String[] args) throws Exception {
        Object atlas = new Object();
        TextureAtlasSprite missing = new TextureAtlasSprite("missingno");
        TextureAtlasSprite preloaded = new TextureAtlasSprite("minecraft:blocks/stone");
        preloaded.frames.add(new int[][]{new int[]{0xFF102030, 0xFF203040, 0xFF304050, 0xFF405060}});
        TexturePreloader.PRELOADED.add(preloaded);
        TextureAtlasSprite plain = new TextureAtlasSprite("minecraft:blocks/dirt");
        TextureAtlasSprite custom = new CustomSprite("minecraft:entity/chest");
        TextureAtlasSprite throwing = new ThrowingSprite("minecraft:blocks/bad");
        TexturePreloader.PRELOADED.add(throwing);
        throwing.frames.add(new int[][]{new int[]{1, 2, 3, 4}});
        TextureAtlasSprite badPlain = new TextureAtlasSprite("minecraft:blocks/bad_plain");
        badPlain.throwOnMipmap = true;

        TextureAtlasSprite refPreloaded = new TextureAtlasSprite("minecraft:blocks/stone");
        refPreloaded.frames.add(new int[][]{new int[]{0xFF102030, 0xFF203040, 0xFF304050, 0xFF405060}});
        refPreloaded.generateMipmaps(2);

        IResourceManager mgr = loc -> new IResource() {
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(new byte[0]); }
            @Override public void close() {}
        };
        TextureAtlasSprite alias = new TextureAtlasSprite("minecraft:blocks/alias");
        List<TextureAtlasSprite> slots = Arrays.asList(missing, alias, preloaded, plain, custom, throwing, badPlain, alias);
        try {
            java.lang.ref.WeakReference<TextureAtlasSprite> ref = abort(atlas, mgr, missing);
            for (int i = 0; i < 30 && ref.get() != null; i++) { System.gc(); Thread.sleep(20); }
            check(ref.get() == null, "aborted atlas retained sprite");
            ParallelMipmapGenerator.generateParallel(atlas, mgr, slots, missing, 2, "textures");
            check(Arrays.deepEquals(preloaded.getFrameTextureData(0), refPreloaded.getFrameTextureData(0)), "preloaded mipmaps differ");
            check(plain.mipCalls == 1 && plain.getFrameTextureData(0).length == 3, "non-preloaded plain sprite not mipmapped");
            check(alias.mipCalls == 0 && alias.frames.isEmpty(), "aliased sprite must stay on vanilla path");
            check(!ParallelMipmapGenerator.consumeCompleted(atlas, alias), "aliased sprite marked complete");
            check(missing.mipCalls == 0, "missingImage must be skipped");
            check(custom.mipCalls == 0, "custom subclass must be skipped");
            check(ParallelMipmapGenerator.consumeCompleted(atlas, preloaded), "preloaded should be completed");
            check(!ParallelMipmapGenerator.consumeCompleted(atlas, preloaded), "completed must be single-consume");
            check(ParallelMipmapGenerator.consumeCompleted(atlas, plain), "plain should be completed");
            check(!ParallelMipmapGenerator.consumeCompleted(atlas, throwing), "throwing sprite must stay uncompleted for vanilla");
            check(!ParallelMipmapGenerator.consumeCompleted(atlas, badPlain), "failing plain sprite must stay uncompleted");
            check(badPlain.getFrameCount() == 0, "failing plain sprite frames must be cleared");
            badPlain.loadSpriteFrames(mgr.getResource(new ResourceLocation(badPlain.getIconName())), 3);
            check(badPlain.getFrameCount() == 1, "vanilla retry must not duplicate frames");
            ParallelMipmapGenerator.clear(atlas);
            check(!ParallelMipmapGenerator.consumeCompleted(atlas, plain), "clear empties state");
            checkPartialWorkerRejection(atlas, mgr, missing);
        } finally {
            BootScheduler.shutdownBootPool();
        }
        System.out.println("PASS ParallelMipmapGenerator: parity, preloaded+plain, skip rules, error fallback, and consume semantics");
    }
}
''',
    }
    mixin_text = (src / 'mixin/boot/parallel_mipmaps/TextureMapMixin.java').read_text(encoding='utf-8')
    assert 'WeakReference<IResourceManager>' in mixin_text, 'TextureMapMixin must use WeakReference<IResourceManager>'
    with tempfile.TemporaryDirectory(prefix='parallel-mipmaps-') as tmp:
        sources = write_files(tmp, stubs) + [
            str(src / 'boot/BootScheduler.java'),
            str(src / 'boot/ParallelMipmapGenerator.java'),
        ]
        subprocess.run([javac, '-source', '8', '-target', '8', '-cp', str(guava_jar), '-d', tmp, *sources], check=True)
        subprocess.run([java, '-XX:-DisableExplicitGC', '-XX:+UseSerialGC', '-cp', tmp + os.pathsep + str(guava_jar), 'ParallelMipmapsCheck'], check=True)


def check_packet_compression():
    stubs = {
        'org/spongepowered/asm/mixin/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value(); }',
        'org/spongepowered/asm/mixin/Shadow.java': 'package org.spongepowered.asm.mixin; public @interface Shadow {}',
        'org/spongepowered/asm/mixin/Final.java': 'package org.spongepowered.asm.mixin; public @interface Final {}',
        'org/spongepowered/asm/mixin/Unique.java': 'package org.spongepowered.asm.mixin; public @interface Unique {}',
        'org/spongepowered/asm/mixin/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); }',
        'org/spongepowered/asm/mixin/injection/Inject.java': 'package org.spongepowered.asm.mixin.injection; public @interface Inject { String[] method(); At[] at(); boolean cancellable() default false; }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfo.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfo { public boolean cancelled; public void cancel() { cancelled = true; } }',
        'net/minecraft/network/NettyCompressionEncoder.java': 'package net.minecraft.network; public class NettyCompressionEncoder {}',
        'net/minecraft/network/NettyCompressionDecoder.java': 'package net.minecraft.network; public class NettyCompressionDecoder {}',
        'net/minecraft/network/NettyVarint21FrameDecoder.java': 'package net.minecraft.network; public class NettyVarint21FrameDecoder {}',
        'PacketCompressionCheck.java': '''
import dev.froyln.liteoptimizer.memory.PacketCompressionHelper;
import dev.froyln.liteoptimizer.mixin.memory.pooled_packet_compression.*;
import io.netty.buffer.*;
import io.netty.channel.*;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.*;
import java.lang.reflect.*;
import java.util.*;
import java.util.zip.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public class PacketCompressionCheck {
    static class TestEncoder extends NettyCompressionEncoderMixin {
        @Override protected void encode(ChannelHandlerContext ctx, ByteBuf msg, ByteBuf out) {}
    }
    static class TestDecoder extends NettyCompressionDecoderMixin {
        @Override protected void decode(ChannelHandlerContext ctx, ByteBuf in, List<Object> out) {}
    }
    static class TestFrameDecoder extends NettyVarint21FrameDecoderMixin {}

    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

    public static void main(String[] args) throws Exception {
        // VarInt round-trips
        int[] varints = {0, 1, 127, 128, 16383, 16384, 2097151, 2097152, Integer.MAX_VALUE, Integer.MIN_VALUE, -1};
        ByteBuf vb = Unpooled.buffer();
        for (int v : varints) {
            vb.clear();
            PacketCompressionHelper.writeVarInt(vb, v);
            check(PacketCompressionHelper.readVarInt(vb) == v, "varint roundtrip " + v);
        }
        vb.clear();
        vb.writeBytes(new byte[]{(byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x01});
        boolean varintTooBig = false;
        try { PacketCompressionHelper.readVarInt(vb); } catch (RuntimeException e) {
            varintTooBig = "VarInt too big".equals(e.getMessage());
        }
        check(varintTooBig && vb.readerIndex() == 5, "VarInt too big");
        for (int finalByte : new int[] {-1, 16, 127}) {
            vb.clear();
            for (int i = 0; i < 4; i++) vb.writeByte(128);
            if (finalByte >= 0) vb.writeByte(finalByte);
            try {
                PacketCompressionHelper.readVarInt(vb);
                throw new AssertionError("incomplete or overflowing VarInt accepted");
            } catch (CorruptedFrameException expected) {
                check(!vb.isReadable(), "unexpected reader position");
            }
        }
        vb.release();

        // 21-bit frame decoder
        TestFrameDecoder fd = new TestFrameDecoder();
        Method frameDecode = NettyVarint21FrameDecoderMixin.class.getDeclaredMethod("liteoptimizer$decodeFast", ChannelHandlerContext.class, ByteBuf.class, List.class, CallbackInfo.class);
        frameDecode.setAccessible(true);
        ByteBuf partial = Unpooled.buffer();
        partial.writeByte(5);
        partial.writeBytes(new byte[]{1, 2});
        List<Object> frames = new ArrayList<>();
        CallbackInfo fci = new CallbackInfo();
        frameDecode.invoke(fd, null, partial, frames, fci);
        check(fci.cancelled && frames.isEmpty() && partial.readerIndex() == 0, "partial frame resets readerIndex");
        partial.writeBytes(new byte[]{3, 4, 5});
        frameDecode.invoke(fd, null, partial, frames, new CallbackInfo());
        check(frames.size() == 1, "complete frame emitted");
        ByteBuf slice = (ByteBuf) frames.get(0);
        check(slice.readableBytes() == 5 && partial.refCnt() == 2, "retained slice increments refCnt");
        slice.release();
        check(partial.refCnt() == 1, "releasing slice restores refCnt");
        partial.release();

        ByteBuf tooWide = Unpooled.wrappedBuffer(new byte[]{(byte) 0x80, (byte) 0x80, (byte) 0x80});
        boolean wideErr = false;
        try { PacketCompressionHelper.readVarInt21(tooWide); } catch (CorruptedFrameException e) {
            wideErr = "length wider than 21-bit".equals(e.getMessage());
        }
        check(wideErr, "length wider than 21-bit");
        tooWide.release();

        // Encoder / Decoder round-trips with PooledByteBufAllocator
        TestEncoder enc = new TestEncoder();
        TestDecoder dec = new TestDecoder();
        Field encBuf = NettyCompressionEncoderMixin.class.getDeclaredField("buffer");
        Field encDef = NettyCompressionEncoderMixin.class.getDeclaredField("deflater");
        Field encThr = NettyCompressionEncoderMixin.class.getDeclaredField("threshold");
        Field encScratch = NettyCompressionEncoderMixin.class.getDeclaredField("liteoptimizer$inputBuffer");
        Field decInf = NettyCompressionDecoderMixin.class.getDeclaredField("inflater");
        Field decThr = NettyCompressionDecoderMixin.class.getDeclaredField("threshold");
        Field decScratch = NettyCompressionDecoderMixin.class.getDeclaredField("liteoptimizer$compressedBuffer");
        for (Field f : new Field[]{encBuf, encDef, encThr, encScratch, decInf, decThr, decScratch}) f.setAccessible(true);
        encBuf.set(enc, new byte[8192]);
        encDef.set(enc, new Deflater());
        Field zlibInput = Deflater.class.getDeclaredField("buf");
        zlibInput.setAccessible(true);
        encThr.set(enc, 256);
        decInf.set(dec, new Inflater());
        decThr.set(dec, 256);

        Method encode = NettyCompressionEncoderMixin.class.getDeclaredMethod("liteoptimizer$encodeFast", ChannelHandlerContext.class, ByteBuf.class, ByteBuf.class, CallbackInfo.class);
        Method decode = NettyCompressionDecoderMixin.class.getDeclaredMethod("liteoptimizer$decodeFast", ChannelHandlerContext.class, ByteBuf.class, List.class, CallbackInfo.class);
        encode.setAccessible(true);
        decode.setAccessible(true);

        EmbeddedChannel ch = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        ChannelHandlerContext ctx = ch.pipeline().firstContext();
        PooledByteBufAllocator alloc = PooledByteBufAllocator.DEFAULT;

        // 1) Below threshold
        byte[] small = new byte[64];
        new Random(1).nextBytes(small);
        ByteBuf inSmall = alloc.heapBuffer(64).writeBytes(small);
        ByteBuf wireSmall = alloc.heapBuffer();
        encode.invoke(enc, ctx, inSmall, wireSmall, new CallbackInfo());
        List<Object> outSmall = new ArrayList<>();
        decode.invoke(dec, ctx, wireSmall, outSmall, new CallbackInfo());
        ByteBuf resSmall = (ByteBuf) outSmall.get(0);
        byte[] gotSmall = new byte[resSmall.readableBytes()];
        resSmall.readBytes(gotSmall);
        check(Arrays.equals(small, gotSmall), "small uncompressed mismatch");
        resSmall.release(); wireSmall.release(); inSmall.release();

        // 2) Heap zero-copy >= threshold
        byte[] heapPayload = new byte[4096];
        for (int i = 0; i < heapPayload.length; i++) heapPayload[i] = (byte) (i % 37);
        ByteBuf inHeap = alloc.heapBuffer(heapPayload.length).writeBytes(heapPayload);
        ByteBuf wireHeap = alloc.heapBuffer();
        encode.invoke(enc, ctx, inHeap, wireHeap, new CallbackInfo());
        check(encScratch.get(enc) == null, "heap zero-copy must not allocate scratch");
        check(zlibInput.get(encDef.get(enc)) != inHeap.array(), "zlib retained pooled heap array");
        List<Object> outHeap = new ArrayList<>();
        decode.invoke(dec, ctx, wireHeap, outHeap, new CallbackInfo());
        check(decScratch.get(dec) == null, "heap decode must not allocate scratch");
        ByteBuf resHeap = (ByteBuf) outHeap.get(0);
        byte[] gotHeap = new byte[resHeap.readableBytes()];
        resHeap.readBytes(gotHeap);
        check(Arrays.equals(heapPayload, gotHeap), "heap compressed roundtrip mismatch");
        resHeap.release(); wireHeap.release(); inHeap.release();

        // 3) Direct scratch reuse
        ByteBuf inDirect = alloc.directBuffer(heapPayload.length).writeBytes(heapPayload);
        ByteBuf wireDirect = alloc.directBuffer();
        encode.invoke(enc, ctx, inDirect, wireDirect, new CallbackInfo());
        Object firstEncScratch = encScratch.get(enc);
        check(firstEncScratch != null, "direct encode allocates scratch");
        inDirect.readerIndex(0);
        ByteBuf wireDirect2 = alloc.directBuffer();
        encode.invoke(enc, ctx, inDirect, wireDirect2, new CallbackInfo());
        check(encScratch.get(enc) == firstEncScratch, "direct encode reuses scratch");

        List<Object> outDirect = new ArrayList<>();
        decode.invoke(dec, ctx, wireDirect, outDirect, new CallbackInfo());
        Object firstDecScratch = decScratch.get(dec);
        check(firstDecScratch != null, "direct decode allocates scratch");
        ByteBuf resDirect = (ByteBuf) outDirect.get(0);
        byte[] gotDirect = new byte[resDirect.readableBytes()];
        resDirect.readBytes(gotDirect);
        check(Arrays.equals(heapPayload, gotDirect), "direct roundtrip mismatch");
        resDirect.release();

        outDirect.clear();
        decode.invoke(dec, ctx, wireDirect2, outDirect, new CallbackInfo());
        check(decScratch.get(dec) == firstDecScratch, "direct decode reuses scratch");
        ((ByteBuf) outDirect.get(0)).release();
        wireDirect.release(); wireDirect2.release(); inDirect.release();

        // 4) Oversized > 256 KiB direct payload must NOT replace reusable scratch
        byte[] big = new byte[PacketCompressionHelper.MAX_REUSABLE_BUFFER + 1024];
        ByteBuf inBig = alloc.directBuffer(big.length).writeBytes(big);
        ByteBuf wireBig = alloc.heapBuffer();
        encode.invoke(enc, ctx, inBig, wireBig, new CallbackInfo());
        check(encScratch.get(enc) == firstEncScratch, "oversized packet must not retain scratch");
        check(((byte[])zlibInput.get(encDef.get(enc))).length == 0, "zlib retained oversized direct scratch");
        List<Object> outBig = new ArrayList<>();
        decode.invoke(dec, ctx, wireBig, outBig, new CallbackInfo());
        ByteBuf resBig = (ByteBuf) outBig.get(0);
        check(resBig.readableBytes() == big.length, "oversized decode length");
        resBig.release(); wireBig.release(); inBig.release();

        // 5) Threshold and max-size DecoderException exact messages
        ByteBuf belowThr = Unpooled.buffer();
        PacketCompressionHelper.writeVarInt(belowThr, 100);
        boolean thrErr = false;
        try { decode.invoke(dec, ctx, belowThr, new ArrayList<>(), new CallbackInfo()); } catch (InvocationTargetException e) {
            thrErr = e.getCause() instanceof DecoderException
                && "Badly compressed packet - size of 100 is below server threshold of 256".equals(e.getCause().getMessage());
        }
        check(thrErr, "below-threshold message mismatch");
        belowThr.release();

        ByteBuf aboveMax = Unpooled.buffer();
        PacketCompressionHelper.writeVarInt(aboveMax, 2097153);
        boolean maxErr = false;
        try { decode.invoke(dec, ctx, aboveMax, new ArrayList<>(), new CallbackInfo()); } catch (InvocationTargetException e) {
            maxErr = e.getCause() instanceof DecoderException
                && "Badly compressed packet - size of 2097153 is larger than protocol maximum of 2097152".equals(e.getCause().getMessage());
        }
        check(maxErr, "above-max message mismatch");
        aboveMax.release();

        decThr.set(dec, -1);
        ByteBuf negSize = Unpooled.buffer();
        PacketCompressionHelper.writeVarInt(negSize, -5);
        boolean negErr = false;
        try {
            decode.invoke(dec, ctx, negSize, new ArrayList<>(), new CallbackInfo());
        } catch (InvocationTargetException e) {
            negErr = e.getCause() instanceof DecoderException;
        } finally {
            decThr.set(dec, 256);
            negSize.release();
        }
        check(negErr, "negative uncompressedSize must throw DecoderException when threshold is negative");

        // 6) Malformed zlib releases pooled ByteBuf and resets Inflater
        Inflater badInf = new Inflater();
        badInf.setInput(new byte[]{0x00, 0x01, 0x02, 0x03, 0x04});
        boolean gotDfe = false;
        try {
            PacketCompressionHelper.inflateToBuffer(ctx, badInf, 512);
        } catch (DataFormatException e) {
            gotDfe = true;
        }
        check(gotDfe, "expected DataFormatException");
        badInf.end();

        // Direct test: ByteBuf released on DataFormatException via custom tracking allocator
        List<ByteBuf> allocated = new ArrayList<>();
        ByteBufAllocator tracking = new AbstractByteBufAllocator(false) {
            @Override protected ByteBuf newHeapBuffer(int cap, int max) { ByteBuf b = Unpooled.buffer(cap, max); allocated.add(b); return b; }
            @Override protected ByteBuf newDirectBuffer(int cap, int max) { return Unpooled.directBuffer(cap, max); }
            @Override public boolean isDirectBufferPooled() { return false; }
        };
        EmbeddedChannel trackCh = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        trackCh.config().setAllocator(tracking);
        ByteBuf corrupt = Unpooled.buffer();
        PacketCompressionHelper.writeVarInt(corrupt, 300);
        corrupt.writeBytes(new byte[]{0x00, 0x01, 0x02, 0x03, 0x04});
        boolean dfe2 = false;
        try {
            decode.invoke(dec, trackCh.pipeline().firstContext(), corrupt, new ArrayList<>(), new CallbackInfo());
        } catch (InvocationTargetException e) {
            dfe2 = e.getCause() instanceof DataFormatException;
        }
        check(dfe2 && allocated.size() == 1 && allocated.get(0).refCnt() == 0, "corrupt inflate leaked ByteBuf");
        corrupt.release();
        // A single complete zlib stream must produce exactly the declared number of bytes.
        byte[] compressed = new byte[512];
        Deflater producer = new Deflater();
        producer.setInput(new byte[300]);
        producer.finish();
        int length = producer.deflate(compressed);
        check(producer.finished(), "fixture output too small");
        producer.end();
        for (int mode = 0; mode < 3; mode++) {
            ByteBuf wire = Unpooled.buffer();
            if (mode == 2) {
                PacketCompressionHelper.writeVarInt(wire, 300);
                wire.writeBytes(compressed, 0, length);
            } else {
                wire.writeByte(mode == 0 ? 1 : 0).writeByte(42);
            }
            try {
                Method method = mode == 0 ? frameDecode : decode;
                method.invoke(mode == 0 ? fd : dec, trackCh.pipeline().firstContext(), wire,
                        java.util.Collections.emptyList(), new CallbackInfo());
                throw new AssertionError("expected rejected output");
            } catch (InvocationTargetException e) {
                check(e.getCause() instanceof UnsupportedOperationException, "wrong rejection");
                check(wire.refCnt() == 1, "rejected slice retained input");
                if (mode == 2) check(allocated.get(allocated.size()-1).refCnt() == 0, "rejected inflate leaked");
            } finally {
                wire.release();
            }
        }
        for (int[] sizes : new int[][] {{301, length}, {299, length}, {300, length - 1}, {300, length + 1}}) {
            ByteBuf wire = Unpooled.directBuffer();
            PacketCompressionHelper.writeVarInt(wire, sizes[0]);
            wire.writeBytes(compressed, 0, sizes[1]);
            List<Object> decoded = new ArrayList<>();
            int before = allocated.size();
            try {
                decode.invoke(dec, trackCh.pipeline().firstContext(), wire, decoded, new CallbackInfo());
                throw new AssertionError("inconsistent stream accepted");
            } catch (InvocationTargetException e) {
                check(e.getCause() instanceof DataFormatException, "unexpected decode error " + e.getCause());
                check(decoded.isEmpty(), "partial output published");
                check(allocated.size() == before + 1 && allocated.get(before).refCnt() == 0, "failed decode leaked buffer");
            } finally {
                wire.release();
            }
        }
        // Inflater must be usable after reset
        ByteBuf verifyBuf = alloc.heapBuffer(heapPayload.length).writeBytes(heapPayload);
        ByteBuf verifyWire = alloc.heapBuffer();
        encode.invoke(enc, ctx, verifyBuf, verifyWire, new CallbackInfo());
        List<Object> verifyOut = new ArrayList<>();
        decode.invoke(dec, ctx, verifyWire, verifyOut, new CallbackInfo());
        ((ByteBuf) verifyOut.get(0)).release();
        verifyWire.release(); verifyBuf.release();

        // 7) Cleanup idempotent
        enc.handlerRemoved(ctx);
        enc.handlerRemoved(ctx);
        check(encScratch.get(enc) == null, "encoder scratch cleared");
        Method hr0 = NettyCompressionDecoderMixin.class.getDeclaredMethod("handlerRemoved0", ChannelHandlerContext.class);
        hr0.setAccessible(true);
        hr0.invoke(dec, ctx);
        hr0.invoke(dec, ctx);
        check(decScratch.get(dec) == null, "decoder scratch cleared");

        ch.finishAndReleaseAll();
        trackCh.finishAndReleaseAll();
        System.out.println("PASS PacketCompression: VarInt, 21-bit framing, zero-copy heap, direct reuse, oversized cap, error parity, leak safety, and zlib cleanup");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='packet-compression-') as tmp:
        sources = write_files(tmp, stubs) + [
            str(src / 'memory/PacketCompressionHelper.java'),
            str(src / 'mixin/memory/pooled_packet_compression/NettyCompressionEncoderMixin.java'),
            str(src / 'mixin/memory/pooled_packet_compression/NettyCompressionDecoderMixin.java'),
            str(src / 'mixin/memory/pooled_packet_compression/NettyVarint21FrameDecoderMixin.java'),
        ]
        subprocess.run([javac, '-source', '8', '-target', '8', '-cp', netty_jar, '-d', tmp, *sources], check=True)
        subprocess.run([java, '-cp', os.pathsep.join([tmp, str(netty_jar)]), 'PacketCompressionCheck'], check=True)


def check_wiring_and_locales():
    mix = json.loads((root / 'src/main/resources/mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    common = set(mix['mixins'])
    client = set(mix['client'])
    expected_common = {
        'memory.nbt_tag_pooling.NBTBaseInvoker',
        'memory.nbt_tag_pooling.NBTTagByteMixin',
        'memory.nbt_tag_pooling.NBTTagShortMixin',
        'memory.nbt_tag_pooling.NBTTagIntMixin',
        'memory.nbt_tag_pooling.NBTTagLongMixin',
        'memory.nbt_tag_pooling.NBTTagFloatMixin',
        'memory.nbt_tag_pooling.NBTTagDoubleMixin',
        'memory.nbt_tag_pooling.NBTTagStringMixin',
        'memory.nbt_tag_pooling.NBTTagCompoundMixin',
        'memory.nbt_tag_pooling.NBTTagListMixin',
        'memory.lazy_chunk_entities.ClassInheritanceMultiMapMixin',
        'memory.pooled_packet_compression.NettyCompressionEncoderMixin',
        'memory.pooled_packet_compression.NettyCompressionDecoderMixin',
        'memory.pooled_packet_compression.NettyVarint21FrameDecoderMixin',
    }
    expected_client = {
        'memory.compact_baked_models.SimpleBakedModelMixin',
        'boot.parallel_mipmaps.TextureMapMixin',
        'boot.parallel_mipmaps.TextureUtilMixin',
    }
    assert expected_common <= common, f'Missing common mixins: {expected_common - common}'
    assert expected_client <= client, f'Missing client mixins: {expected_client - client}'

    opt_text = (src / 'config/Option.java').read_text(encoding='utf-8')
    for token in (
        'NBT_TAG_POOLING("nbt_tag_pooling", MEMORY, true,',
        'COMPACT_BAKED_MODELS("compact_baked_models", MEMORY, true,',
        'LAZY_CHUNK_ENTITIES("lazy_chunk_entities", MEMORY, true,',
        'PARALLEL_MIPMAPS("parallel_mipmaps", BOOT, true,',
        'POOLED_PACKET_COMPRESSION("pooled_packet_compression", MEMORY, true,',
        'BLOCK_ENTITY_RENDERING("block_entity_rendering", RENDER, true,',
        'ITEM_MERGING("item_merging", WORLD, true,',
        'EQUIPMENT_CHANGE_CHECK("equipment_change_check", WORLD, false,',
    ):
        assert token in opt_text, f'Missing option declaration: {token}'

    ui_text = (root / 'src/main/java/me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text(encoding='utf-8')
    keys = ('parallel_mipmaps', 'nbt_tag_pooling', 'compact_baked_models', 'lazy_chunk_entities', 'pooled_packet_compression')
    for k in keys:
        assert f'liteoptimizer.options.{k}' in ui_text, f'Missing UI toggle for {k}'

    lang_dir = root / 'src/main/resources/assets/sodium/lang'
    for locale in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
        text = (lang_dir / locale).read_text(encoding='utf-8')
        parsed = {line.split('=', 1)[0] for line in text.splitlines() if '=' in line}
        for k in keys:
            assert f'liteoptimizer.options.{k}.name' in parsed, f'Missing {k}.name in {locale}'
            assert f'liteoptimizer.options.{k}.tooltip' in parsed, f'Missing {k}.tooltip in {locale}'
    print('PASS wiring & locales: 16 mixins, 5 options, Engine UI toggles, and 3 locales verified')


def check_texture_util_blend():
    stubs = {
        'org/spongepowered/asm/mixin/Mixin.java': 'package org.spongepowered.asm.mixin; public @interface Mixin { Class<?>[] value(); }',
        'org/spongepowered/asm/mixin/Shadow.java': 'package org.spongepowered.asm.mixin; public @interface Shadow {}',
        'org/spongepowered/asm/mixin/injection/At.java': 'package org.spongepowered.asm.mixin.injection; public @interface At { String value(); }',
        'org/spongepowered/asm/mixin/injection/Inject.java': 'package org.spongepowered.asm.mixin.injection; public @interface Inject { String[] method(); At[] at(); boolean cancellable() default false; }',
        'org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable.java': 'package org.spongepowered.asm.mixin.injection.callback; public class CallbackInfoReturnable<T> { public boolean cancelled; public T value; public void setReturnValue(T v) { this.value = v; this.cancelled = true; } }',
        'net/minecraft/client/renderer/texture/TextureUtil.java': '''
package net.minecraft.client.renderer.texture;
public class TextureUtil {
    private static final float[] COLOR_GAMMAS = new float[256];
    static {
        for (int i = 0; i < 256; i++) {
            COLOR_GAMMAS[i] = (float) Math.pow((double) ((float) i / 255.0F), 2.2D);
        }
    }
    private static float getColorGamma(int colorIn) {
        return COLOR_GAMMAS[colorIn & 255];
    }
    public static int refBlendColors(int one, int two, int three, int four) {
        int[] buf = new int[]{one, two, three, four};
        float a = 0.0F, r = 0.0F, g = 0.0F, b = 0.0F;
        for (int i = 0; i < 4; i++) {
            if (buf[i] >> 24 != 0) {
                a += getColorGamma(buf[i] >> 24);
                r += getColorGamma(buf[i] >> 16);
                g += getColorGamma(buf[i] >> 8);
                b += getColorGamma(buf[i] >> 0);
            }
        }
        a /= 4.0F; r /= 4.0F; g /= 4.0F; b /= 4.0F;
        int ia = (int) (Math.pow((double) a, 0.45454545454545453D) * 255.0D);
        int ir = (int) (Math.pow((double) r, 0.45454545454545453D) * 255.0D);
        int ig = (int) (Math.pow((double) g, 0.45454545454545453D) * 255.0D);
        int ib = (int) (Math.pow((double) b, 0.45454545454545453D) * 255.0D);
        if (ia < 96) ia = 0;
        return (ia << 24) | (ir << 16) | (ig << 8) | ib;
    }
}
''',
        'TextureUtilBlendCheck.java': '''
import dev.froyln.liteoptimizer.mixin.boot.parallel_mipmaps.TextureUtilMixin;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.renderer.texture.TextureUtil;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

public class TextureUtilBlendCheck {
    static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }
    public static void main(String[] args) throws Exception {
        Method blend = TextureUtilMixin.class.getDeclaredMethod(
            "liteoptimizer$blendColorsThreadSafe", int.class, int.class, int.class, int.class, boolean.class, CallbackInfoReturnable.class);
        blend.setAccessible(true);

        // alpha=false must not cancel
        CallbackInfoReturnable<Integer> noAlpha = new CallbackInfoReturnable<>();
        blend.invoke(null, 0xFF112233, 0xFF445566, 0xFF778899, 0xFFAABBCC, false, noAlpha);
        check(!noAlpha.cancelled, "alpha=false must fall through to vanilla");

        int[][] cases = {
            {0x00000000, 0x00000000, 0x00000000, 0x00000000}, // all transparent
            {0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF}, // all opaque white
            {0xFFAA2244, 0x00FFFFFF, 0x80119933, 0x00123456}, // mixed transparent + partial alpha
            {0x60FF0000, 0x6000FF00, 0x000000FF, 0x00FFFFFF}, // alpha below 96 cutoff
            {0xFFFF8000, 0xFF0080FF, 0xC020C040, 0xFF4020C0}, // high alpha opaque/semi-opaque
        };
        int[] expected = new int[cases.length];
        for (int i = 0; i < cases.length; i++) {
            int[] c = cases[i];
            expected[i] = TextureUtil.refBlendColors(c[0], c[1], c[2], c[3]);
            CallbackInfoReturnable<Integer> cir = new CallbackInfoReturnable<>();
            blend.invoke(null, c[0], c[1], c[2], c[3], true, cir);
            check(cir.cancelled && cir.value.intValue() == expected[i],
                "case " + i + " mismatch: " + Integer.toHexString(cir.value) + " != " + Integer.toHexString(expected[i]));
        }

        // 4-thread concurrent stress test
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(4);
        AtomicReference<Throwable> err = new AtomicReference<>();
        for (int t = 0; t < 4; t++) {
            final int tid = t;
            pool.execute(() -> {
                try {
                    start.await();
                    for (int iter = 0; iter < 10000; iter++) {
                        int idx = (iter + tid) % cases.length;
                        int[] c = cases[idx];
                        CallbackInfoReturnable<Integer> cir = new CallbackInfoReturnable<>();
                        blend.invoke(null, c[0], c[1], c[2], c[3], true, cir);
                        if (!cir.cancelled || cir.value.intValue() != expected[idx]) {
                            throw new AssertionError("race mismatch at case " + idx);
                        }
                    }
                } catch (Throwable ex) {
                    err.compareAndSet(null, ex);
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        done.await();
        pool.shutdownNow();
        if (err.get() != null) throw new RuntimeException(err.get());
        System.out.println("PASS TextureUtilMixin: exact alpha blend parity and 4-thread safety");
    }
}
''',
    }
    with tempfile.TemporaryDirectory(prefix='texture-util-blend-') as tmp:
        sources = write_files(tmp, stubs) + [str(src / 'mixin/boot/parallel_mipmaps/TextureUtilMixin.java')]
        # Mirror TextureUtil.getColorGamma via a tiny helper? Mixin @Shadow calls require weaving in real MC.
        # Validate compilation + rewrite getColorGamma call? Wait: rewrite only inside temp copy so javac links directly.
        mixin_src = (src / 'mixin/boot/parallel_mipmaps/TextureUtilMixin.java').read_text(encoding='utf-8')
        assert 'MIPMAP_BUFFER' not in mixin_src.replace('static {@code MIPMAP_BUFFER}', '')
        tmp_mixin = Path(tmp) / 'dev/froyln/liteoptimizer/mixin/boot/parallel_mipmaps/TextureUtilMixin.java'
        tmp_mixin.parent.mkdir(parents=True, exist_ok=True)
        tmp_mixin.write_text(
            mixin_src.replace(
                'private static float getColorGamma(int colorIn) {\n        throw new AssertionError();\n    }',
                'private static float getColorGamma(int colorIn) {\n        try { java.lang.reflect.Method m = TextureUtil.class.getDeclaredMethod("getColorGamma", int.class); m.setAccessible(true); return (Float) m.invoke(null, colorIn); } catch (Exception e) { throw new RuntimeException(e); }\n    }',
            ),
            encoding='utf-8',
        )
        # First verify unmodified source compiles cleanly against stubs.
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *sources], check=True)
        # Then compile temp-wired copy to exercise runtime parity and concurrency.
        run_sources = [s for s in sources if not s.endswith('TextureUtilMixin.java')] + [str(tmp_mixin)]
        subprocess.run([javac, '-source', '8', '-target', '8', '-d', tmp, *run_sources], check=True)
        subprocess.run([java, '-cp', tmp, 'TextureUtilBlendCheck'], check=True)


def main():
    check_nbt_tag_pool()
    check_compact_models()
    check_lazy_chunk_entities()
    check_parallel_mipmaps()
    check_texture_util_blend()
    check_packet_compression()
    check_wiring_and_locales()
    print('Pack 4 (Memory, Boot & Network Pack) checks passed')


if __name__ == '__main__':
    main()
