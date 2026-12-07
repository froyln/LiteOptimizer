#!/usr/bin/env python3
"""Check the real Sodium BufferBuilder hook bodies against vanilla 1.12.2 on Java 8.

Uses cached jars and a reflective shadow-field bridge, not a Mixin launch or OpenGL.
Validates the MCP-to-Notch field/selector mappings against both actual classes.
"""
import csv
from importlib import import_module
import os
from pathlib import Path
import re
import subprocess
import tempfile


BUILDER = 'net.minecraft.client.renderer.BufferBuilder'
MEMBERS = (
    ('LOGGER', 'a', 'Lorg/apache/logging/log4j/Logger;'),
    ('byteBuffer', 'b', 'Ljava/nio/ByteBuffer;'),
    ('rawIntBuffer', 'c', 'Ljava/nio/IntBuffer;'),
    ('rawShortBuffer', 'd', 'Ljava/nio/ShortBuffer;'),
    ('rawFloatBuffer', 'e', 'Ljava/nio/FloatBuffer;'),
    ('vertexCount', 'f', 'I'),
    ('xOffset', 'k', 'D'), ('yOffset', 'l', 'D'), ('zOffset', 'm', 'D'),
    ('vertexFormat', 'n', 'Lnet/minecraft/client/renderer/vertex/VertexFormat;'),
    ('sortVertexData', 'a', '(FFF)V'), ('growBuffer', 'b', '(I)V'),
)


HARNESS = r'''
import dev.froyln.liteoptimizer.mixin.render.sodium.core.pipeline.MixinBufferBuilder;
import me.jellysquid.mods.sodium.client.model.vertex.buffer.VertexBufferView;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;

public class SodiumBufferBuilderCheck {
    static final VertexFormat FORMAT = DefaultVertexFormats.POSITION_TEX;
    static final int STRIDE = 20;
    static final int QUAD = 4 * STRIDE;
    static final int CAPACITY = 4 * STRIDE;
    static final String[] VIEWS = {"rawIntBuffer", "rawFloatBuffer", "rawShortBuffer"};

    static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    // Copy the actual Minecraft fields into the mixin instance and publish any changes back.
    // Only shadow-bound state is adapted; the hook bodies are compiled straight from source.
    static void bridge(Class<?> mixin, Object hook, BufferBuilder vanilla, boolean enter)
            throws ReflectiveOperationException {
        for (Field shadow : mixin.getDeclaredFields()) {
            Field target = field(BufferBuilder.class, shadow.getName());
            shadow.setAccessible(true);
            if (enter) shadow.set(hook, target.get(vanilla));
            else if (!Modifier.isStatic(shadow.getModifiers())) target.set(vanilla, shadow.get(hook));
        }
    }

    static Object read(BufferBuilder builder, String name) throws ReflectiveOperationException {
        return field(BufferBuilder.class, name).get(builder);
    }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static byte[] bytes(ByteBuffer buffer, int start, int end) {
        ByteBuffer copy = buffer.duplicate();
        copy.position(start);
        byte[] data = new byte[end - start];
        copy.get(data);
        return data;
    }

    static BufferBuilder quads(int axis, int offset) {
        BufferBuilder builder = new BufferBuilder(4 * QUAD / Integer.BYTES);
        builder.begin(7, FORMAT);
        double[] translation = new double[3];
        translation[axis] = offset;
        builder.setTranslation(translation[0], translation[1], translation[2]);
        for (int id = 1; id <= 3; id++) {
            for (int vertex = 0; vertex < 4; vertex++) {
                double[] xyz = new double[3];
                xyz[axis] = id == 2 ? 10 : 2;
                xyz[(axis + 1) % 3] = vertex;
                builder.pos(xyz[0], xyz[1], xyz[2]).tex(id, vertex + 10).endVertex();
            }
        }
        builder.getByteBuffer().putInt(3 * QUAD, 0x12345678);
        return builder;
    }

    static String order(ByteBuffer buffer) {
        return "[" + (int) buffer.getFloat(12) + ", " + (int) buffer.getFloat(QUAD + 12)
                + ", " + (int) buffer.getFloat(2 * QUAD + 12) + "]";
    }

    static String sort(int axis, int offset) throws Exception {
        BufferBuilder vanilla = quads(axis, offset);
        BufferBuilder candidate = quads(axis, offset);
        float[] camera = new float[3];
        camera[axis] = 2;
        vanilla.sortVertexData(camera[0], camera[1], camera[2]);
        Class<?> mixin = dev.froyln.liteoptimizer.mixin.render.sodium.features.buffer_builder.fast_sort
                .MixinBufferBuilder.class;
        Object hook = mixin.newInstance();
        bridge(mixin, hook, candidate, true);
        mixin.getMethod("sortVertexData", float.class, float.class, float.class)
                .invoke(hook, camera[0], camera[1], camera[2]);
        bridge(mixin, hook, candidate, false);
        ByteBuffer actual = candidate.getByteBuffer();
        ByteBuffer expected = vanilla.getByteBuffer();
        check(order(expected).equals("[2, 1, 3]"), "invalid vanilla fixture: " + order(expected));
        check(order(actual).equals(order(expected)), "expected " + order(expected) + ", got " + order(actual));
        check(Arrays.equals(bytes(actual, 0, actual.capacity()), bytes(expected, 0, expected.capacity())),
                "sort did not preserve whole quad records or trailing bytes");
        check(candidate.getVertexCount() == 12 && candidate.getVertexFormat() == FORMAT,
                "sort changed vertex count or format");
        return "order " + order(actual) + ", stable ties and identical bytes";
    }

    static void growVanilla(BufferBuilder builder, int bytes) throws ReflectiveOperationException {
        Method grow = BufferBuilder.class.getDeclaredMethod("growBuffer", int.class);
        grow.setAccessible(true);
        grow.invoke(builder, bytes);
    }

    static VertexBufferView reserve(BufferBuilder builder, int bytes, boolean expected) throws Exception {
        MixinBufferBuilder hook = new MixinBufferBuilder() {
            public void liteoptimizer$growVanillaBuffer(int bytes) {
                try {
                    bridge(MixinBufferBuilder.class, this, builder, false);
                    growVanilla(builder, bytes);
                    bridge(MixinBufferBuilder.class, this, builder, true);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
        };
        bridge(MixinBufferBuilder.class, hook, builder, true);
        check(hook.ensureBufferCapacity(bytes) == expected, "unexpected resize for " + bytes + " bytes");
        bridge(MixinBufferBuilder.class, hook, builder, false);
        check(hook.getDirectBuffer() == builder.getByteBuffer(), "view and vanilla builders disagree on buffer");
        return hook;
    }

    static void prime(BufferBuilder builder) throws Exception {
        builder.begin(7, FORMAT);
        builder.addVertexData(new int[] {1, 2, 3, 4, 5});
        ByteBuffer bytes = builder.getByteBuffer();
        bytes.put(77, (byte) 91).put(78, (byte) 73);
        bytes.position(3).limit(78);
        ((IntBuffer) read(builder, VIEWS[0])).limit(17);
        ((FloatBuffer) read(builder, VIEWS[1])).position(2).limit(16);
        ((ShortBuffer) read(builder, VIEWS[2])).position(3).limit(35);
    }

    static String state(Buffer buffer) {
        return buffer.position() + "/" + buffer.limit() + "/" + buffer.capacity();
    }

    static void sameViews(BufferBuilder vanilla, BufferBuilder candidate) throws Exception {
        StringBuilder mismatch = new StringBuilder();
        for (String name : VIEWS) {
            Buffer expected = (Buffer) read(vanilla, name);
            Buffer actual = (Buffer) read(candidate, name);
            if (!state(actual).equals(state(expected)) || actual.isReadOnly() != expected.isReadOnly()) {
                mismatch.append(" ").append(name).append(" expected ").append(state(expected))
                        .append(expected.isReadOnly() ? " readonly" : "").append(", got ").append(state(actual))
                        .append(actual.isReadOnly() ? " readonly" : "").append(';');
            }
        }
        check(mismatch.length() == 0, "vanilla view parity:" + mismatch);
    }

    static String growth() throws Exception {
        BufferBuilder vanilla = new BufferBuilder(CAPACITY / Integer.BYTES);
        BufferBuilder candidate = new BufferBuilder(CAPACITY / Integer.BYTES);
        prime(vanilla);
        prime(candidate);
        ByteBuffer old = candidate.getByteBuffer();
        byte[] prefix = bytes(old, 0, old.limit());
        growVanilla(vanilla, 41 + STRIDE);
        VertexBufferView view = reserve(candidate, 41, true);
        ByteBuffer actual = candidate.getByteBuffer();
        check(actual != old && actual.isDirect() && actual.order().equals(old.order())
                && state(actual).equals(state(vanilla.getByteBuffer())), "byte buffer allocation/state differs from vanilla");
        check(Arrays.equals(prefix, bytes(actual, 0, 78)) && actual.get(78) == 0,
                "growth failed to copy precisely through the old byte limit");
        check(candidate.getVertexCount() == 1 && candidate.getVertexFormat() == FORMAT
                && view.getWriterPosition() == STRIDE, "growth changed count, format, or writer offset");
        sameViews(vanilla, candidate);
        String cursors = state((Buffer) read(candidate, VIEWS[0])) + ", "
                + state((Buffer) read(candidate, VIEWS[1])) + ", " + state((Buffer) read(candidate, VIEWS[2]));
        for (BufferBuilder builder : new BufferBuilder[] {vanilla, candidate}) {
            builder.addVertexData(new int[] {6, 7, 8, 9, 10});
            ByteBuffer buffer = builder.getByteBuffer();
            int pastOldLimit = CAPACITY + 4;
            ((IntBuffer) read(builder, VIEWS[0])).put(pastOldLimit / 4, Float.floatToRawIntBits(12.5f));
            check(buffer.getFloat(pastOldLimit) == 12.5f
                    && ((FloatBuffer) read(builder, VIEWS[1])).get(pastOldLimit / 4) == 12.5f,
                    "int/float view does not share grown storage");
            ((ShortBuffer) read(builder, VIEWS[2])).put((pastOldLimit + 4) / 2, (short) 391);
            check(buffer.getShort(pastOldLimit + 4) == 391, "short view does not share grown storage");
        }
        check(Arrays.equals(candidate.getVertexState().getRawBuffer(), vanilla.getVertexState().getRawBuffer())
                && Arrays.equals(bytes(actual, 0, 92), bytes(vanilla.getByteBuffer(), 0, 92)),
                "subsequent vanilla add/read did not use the grown bytes");
        return "bytes and vanilla writes preserved; int/float/short pos/limit/cap " + cursors;
    }

    static String exactReserve() throws Exception {
        BufferBuilder builder = new BufferBuilder(CAPACITY / Integer.BYTES);
        prime(builder);
        ByteBuffer old = builder.getByteBuffer();
        Buffer[] before = new Buffer[VIEWS.length];
        String[] cursors = new String[VIEWS.length];
        for (int i = 0; i < VIEWS.length; i++) {
            before[i] = (Buffer) read(builder, VIEWS[i]);
            cursors[i] = state(before[i]);
        }
        byte[] payload = bytes(old, 0, 78);
        reserve(builder, 40, false);
        check(builder.getByteBuffer() == old && state(old).equals("3/78/80")
                && Arrays.equals(bytes(old, 0, 78), payload)
                && builder.getVertexCount() == 1 && builder.getVertexFormat() == FORMAT,
                "exact-fit reserve changed existing byte storage, cursor, or format");
        for (int i = 0; i < VIEWS.length; i++) {
            check(before[i] == read(builder, VIEWS[i]) && cursors[i].equals(state(before[i])),
                    "exact-fit reserve changed " + VIEWS[i]);
        }
        return "40 requested + 20 used + 20 spare = 80 bytes; storage and cursors unchanged";
    }

    static String noFormat() throws Exception {
        BufferBuilder builder = new BufferBuilder(4);
        ByteBuffer old = builder.getByteBuffer();
        old.putInt(0, 123);
        reserve(builder, 16, false);
        check(builder.getByteBuffer() == old && state(old).equals("0/16/16") && old.getInt(0) == 123,
                "unformatted exact fit changed storage");
        reserve(builder, 17, true);
        ByteBuffer actual = builder.getByteBuffer();
        check(actual != old && actual.capacity() == 16 + 2097152 && actual.getInt(0) == 123
                && builder.getVertexFormat() == null && builder.getVertexCount() == 0,
                "unformatted growth lost bytes or changed format state");
        check(((IntBuffer) read(builder, VIEWS[0])).get(0) == 123
                && ((FloatBuffer) read(builder, VIEWS[1])).limit() == actual.capacity() / 4
                && ((ShortBuffer) read(builder, VIEWS[2])).limit() == actual.capacity() / 2,
                "unformatted growth left stale views");
        return "16-byte exact fit and 17-byte growth with no format";
    }

    interface Check { String run() throws Exception; }
    static int run(String label, Check test) {
        try {
            System.out.println("PASS " + label + ": " + test.run());
            return 0;
        } catch (AssertionError | Exception e) {
            String message = e.getMessage();
            System.err.println("FAIL " + label + ": " + (message == null ? e.getClass().getSimpleName() : message));
            return 1;
        }
    }

    public static void main(String[] args) {
        check("1.8".equals(System.getProperty("java.specification.version")), "requires Java 8");
        check(FORMAT.getSize() == STRIDE && FORMAT.getIntegerSize() == 5, "unexpected vanilla POSITION_TEX stride");
        int failures = run("zero translation", () -> sort(0, 0));
        for (int axis = 0; axis < 3; axis++) {
            final int i = axis;
            failures += run("translated " + "XYZ".charAt(i), () -> sort(i, -16));
        }
        failures += run("formatted growth", SodiumBufferBuilderCheck::growth);
        failures += run("formatted exact reserve", SodiumBufferBuilderCheck::exactReserve);
        failures += run("no format", SodiumBufferBuilderCheck::noFormat);
        System.out.println((7 - failures) + "/7 behavior checks passed");
        if (failures != 0) System.exit(1);
    }
}
'''


def signatures(javap, jar, owner):
    output = subprocess.check_output([javap, '-p', '-s', '-classpath', str(jar), owner], text=True)
    return set(re.findall(r'\b(\w+)(?:\([^\n]*\))?;\s+descriptor: (\S+)', output))


def check_mappings(javap, cache, deobf, notch):
    mcp = cache / 'minecraft/de/oceanlabs/mcp'
    owner = BUILDER.replace('.', '/')
    lines = (mcp / 'mcp/1.12.2/joined.srg').read_text().splitlines()
    classes = {parts[2]: parts[1] for line in lines if line.startswith('CL: ')
               for parts in [line.split()]}
    if classes.get(owner) != 'buk':
        raise SystemExit('Expected Notch BufferBuilder class buk')
    mcp_names = {}
    for filename in ('fields.csv', 'methods.csv'):
        with (mcp / 'mcp_stable/39' / filename).open(newline='') as source:
            mcp_names.update((row['searge'], row['name']) for row in csv.DictReader(source))
    mapped = {}
    for line in lines:
        if not line.startswith(('FD: buk/', 'MD: buk/')):
            continue
        parts = line.split()
        srg = parts[2 if parts[0] == 'FD:' else 3].rsplit('/', 1)[1]
        mapped[mcp_names.get(srg)] = (parts[1].split('/')[1], parts[2] if parts[0] == 'MD:' else None)
    deobf_signatures = signatures(javap, deobf, BUILDER)
    notch_signatures = signatures(javap, notch, 'buk')
    for name, obf, descriptor in MEMBERS:
        notch_descriptor = re.sub(r'L(net/minecraft/[^;]+);', lambda m: 'L' + classes[m[1]] + ';', descriptor)
        expected = (obf, notch_descriptor if descriptor.startswith('(') else None)
        if (mapped.get(name) != expected or (name, descriptor) not in deobf_signatures
                or (obf, notch_descriptor) not in notch_signatures):
            raise SystemExit(f'Missing or mismapped BufferBuilder member: {name}{descriptor} -> buk/{obf}{notch_descriptor}')
    print('PASS MCP/Notch: 10 shadow fields; sortVertexData(FFF)V -> buk/a(FFF)V; '
          'vanilla growBuffer(I)V -> buk/b(I)V', flush=True)


def main():
    dependencies = import_module('check-dependencies')
    java, javac = dependencies.jdk_commands()
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
    minecraft = cache / 'minecraft/net/minecraft/minecraft/1.12.2'
    deobf = minecraft / 'stable/39/minecraftBin-1.12.2.jar'
    notch = minecraft / 'minecraft-1.12.2.jar'
    check_mappings(str(Path(javac).with_name('javap')), cache, deobf, notch)
    classpath = os.pathsep.join(map(str, [deobf, *(dependencies.binary_jar(coordinate) for coordinate in (
        'com.google.guava/guava/21.0', 'org.apache.logging.log4j/log4j-api/2.8.1',
        'org.apache.logging.log4j/log4j-core/2.8.1', 'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209',
        'org.spongepowered/mixin/0.7.4-SNAPSHOT',
    ))]))
    source = Path(__file__).resolve().parents[1] / 'src/main/java'
    mixins = source / 'dev/froyln/liteoptimizer/mixin/render/sodium'
    sodium = source / 'me/jellysquid/mods/sodium/client'
    sources = [mixins / path for path in (
        'features/buffer_builder/fast_sort/MixinBufferBuilder.java', 'core/pipeline/MixinBufferBuilder.java',
    )] + [sodium / path for path in (
        'gl/attribute/BufferVertexFormat.java', 'model/vertex/VertexDrain.java', 'model/vertex/VertexSink.java',
        'model/vertex/buffer/VertexBufferView.java', 'model/vertex/type/VertexType.java',
        'model/vertex/type/BufferVertexType.java', 'model/vertex/type/BlittableVertexType.java',
    )]
    with tempfile.TemporaryDirectory(prefix='lite-sodium-buffer-') as tmp:
        harness = Path(tmp) / 'SodiumBufferBuilderCheck.java'
        harness.write_text(HARNESS, encoding='utf-8')
        # Only the unexercised sink-selection branch depends on the client singleton.
        stub = Path(tmp) / 'SodiumClientMod.java'
        stub.write_text('package me.jellysquid.mods.sodium.client; public class SodiumClientMod {'
                        'public static boolean isDirectMemoryAccessEnabled() { throw new AssertionError(); }}',
                        encoding='utf-8')
        result = subprocess.run([javac, '-proc:none', '-classpath', classpath, '-d', tmp,
                                 *map(str, sources), str(stub), str(harness)], cwd=tmp)
        if result.returncode:
            return result.returncode
        log_config = Path(tmp) / 'log4j2.xml'
        log_config.write_text('<Configuration><Loggers><Root level="off"/></Loggers></Configuration>',
                              encoding='utf-8')
        return subprocess.run([java, '-Dlog4j.configurationFile=' + log_config.as_uri(),
                               '-classpath', tmp + os.pathsep + classpath,
                               'SodiumBufferBuilderCheck'], cwd=tmp).returncode


if __name__ == '__main__':
    raise SystemExit(main())
