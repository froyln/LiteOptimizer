#!/usr/bin/env python3
"""Test particle buffer boundaries with Minecraft 1.12.2's unmodified BufferBuilder.

Use Java 8 (JAVA_HOME) and cached MCP/dependency jars. No game, OpenGL context,
or mixin transformation is started; the fixture only bridges the accessors.
"""
import os
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile


HARNESS = r'''
import dev.froyln.liteoptimizer.mixin.render.async_particles.BufferBuilderAccessor;
import dev.froyln.liteoptimizer.render.particles.ParticleQuadWriter;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.Arrays;

public class ParticleQuadBufferCheck {
    static final VertexFormat FORMAT = DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP;
    static final int STRIDE = 28;
    static final int[] PREFIX = {1, 2, 3, 4, 5, 6, 7};
    static final int LIGHT = 0x12345678;

    static class Builder extends BufferBuilder implements BufferBuilderAccessor {
        Builder(int vertices) { super(vertices * STRIDE / Integer.BYTES); }

        private Field field(String name) throws ReflectiveOperationException {
            Field field = BufferBuilder.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        private Object read(String name) {
            try { return field(name).get(this); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }

        public ByteBuffer liteopt$getByteBuffer() { return getByteBuffer(); }
        public int liteopt$getVertexCount() { return getVertexCount(); }
        public VertexFormat liteopt$getVertexFormat() { return getVertexFormat(); }
        public boolean liteopt$isNoColor() { return (Boolean) read("noColor"); }
        public double liteopt$getXOffset() { return (Double) read("xOffset"); }
        public double liteopt$getYOffset() { return (Double) read("yOffset"); }
        public double liteopt$getZOffset() { return (Double) read("zOffset"); }
        public void liteopt$setVertexCount(int count) {
            try { field("vertexCount").setInt(this, count); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        public void liteopt$growBuffer(int bytes) {
            try {
                Method grow = BufferBuilder.class.getDeclaredMethod("growBuffer", int.class);
                grow.setAccessible(true);
                grow.invoke(this, bytes);
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        int intCursor() { return ((IntBuffer) read("rawIntBuffer")).position(); }
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static byte[] bytes(BufferBuilder builder) {
        ByteBuffer view = builder.getByteBuffer().duplicate();
        view.position(0);
        byte[] data = new byte[builder.getVertexCount() * STRIDE];
        view.get(data);
        return data;
    }

    static void vertex(BufferBuilder builder, double x, double y, double z, double u, double v) {
        builder.pos(x, y, z).tex(u, v).color(1f, .5f, .25f, .75f)
                .lightmap(LIGHT >>> 16, LIGHT & 0xFFFF).endVertex();
    }

    static void vanillaQuad(BufferBuilder builder) {
        vertex(builder, 1, 2, 4, .875, .75);
        vertex(builder, 1, 4, 4, .875, .25);
        vertex(builder, 3, 4, 4, .125, .25);
        vertex(builder, 3, 2, 4, .125, .75);
    }

    static void run(boolean merge, boolean exactFit) {
        Builder dst = new Builder(exactFit ? 5 : 6);
        BufferBuilder reference = new BufferBuilder(32 * STRIDE / Integer.BYTES);
        for (BufferBuilder builder : new BufferBuilder[] {dst, reference}) {
            builder.begin(7, FORMAT);
            builder.addVertexData(PREFIX);
            builder.setTranslation(.25, -.5, .75);
        }
        ByteBuffer before = dst.getByteBuffer();
        before.position(3);
        check(before.capacity() == (exactFit ? 5 : 6) * STRIDE, "fixture capacity");
        if (merge) {
            Builder src = new Builder(8);
            src.begin(7, FORMAT);
            src.setTranslation(-.25, .5, -.75);
            reference.setTranslation(-.25, .5, -.75);
            vanillaQuad(src);
            vanillaQuad(reference);
            reference.setTranslation(.25, -.5, .75);
            src.finishDrawing();
            ByteBuffer source = src.getByteBuffer();
            source.position(5);
            byte[] payload = bytes(src);
            ParticleQuadWriter.appendBuffer(dst, src);
            check(src.getByteBuffer() == source && source.position() == 5
                    && source.limit() == 4 * STRIDE && src.getVertexCount() == 4
                    && Arrays.equals(bytes(src), payload), "finished source state or bytes changed");
        } else {
            vanillaQuad(reference);
            ParticleQuadWriter.renderParticleQuad(dst, .125f, .875f, .25f, .75f, 1,
                    2, 3, 4, LIGHT, 1, 1, 0, 0, 0,
                    0, 0, 0, null, 1f, .5f, .25f, .75f);
        }

        check(dst.getVertexCount() == 5, "bulk write must advance the cursor by four vertices");
        check(dst.getDrawMode() == 7 && dst.getVertexFormat() == FORMAT && !dst.liteopt$isNoColor(),
                "bulk write changed draw mode, format or color state");
        check(Arrays.equals(bytes(dst), bytes(reference)), "prefix or quad payload differs from vanilla");
        check(dst.intCursor() == PREFIX.length, "bulk write must preserve the raw int cursor");
        ByteBuffer after = dst.getByteBuffer();
        int spare = after.capacity() - dst.getVertexCount() * STRIDE;
        int position = after.position();
        int limit = after.limit();
        try {
            // Write before checking the reserve so a regression reproduces vanilla pos's failure.
            vertex(dst, 11, 12, 13, .5, .625);
        } catch (IndexOutOfBoundsException e) {
            throw new AssertionError("vanilla next vertex failed with " + spare + " spare bytes", e);
        }
        check(spare >= STRIDE && (after != before) == exactFit, "bulk reserve boundary is wrong");
        // Vanilla rewinds on allocation; without growth, bulk writes leave the cursor alone.
        check(position == (exactFit ? 0 : 3) && limit == after.capacity(),
                "bulk write changed the byte buffer cursor or limit unexpectedly");
        check(dst.getVertexCount() == 6 && dst.intCursor() == PREFIX.length,
                "vanilla next vertex changed the writer cursors unexpectedly");
        vertex(reference, 11, 12, 13, .5, .625);
        dst.finishDrawing();
        check(dst.getByteBuffer().position() == 0 && dst.getByteBuffer().limit() == 6 * STRIDE
                && Arrays.equals(bytes(dst), bytes(reference)), "final draw range or bytes differ from vanilla");
    }

    public static void main(String[] args) {
        check("1.8".equals(System.getProperty("java.specification.version")), "requires Java 8");
        check(ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN, "requires little-endian fast path");
        check(FORMAT.getSize() == STRIDE, "unexpected vanilla particle stride");
        int failures = 0;
        for (boolean merge : new boolean[] {false, true}) {
            for (boolean exactFit : new boolean[] {true, false}) {
                String label = (merge ? "merge" : "quad") + (exactFit ? " exact fit" : " already reserved");
                try {
                    run(merge, exactFit);
                    System.out.println("PASS " + label);
                } catch (AssertionError | RuntimeException e) {
                    System.err.println("FAIL " + label);
                    e.printStackTrace();
                    failures++;
                }
            }
        }
        if (failures != 0) System.exit(1);
    }
}
'''


def main():
    dependencies = import_module('check-dependencies')
    java, javac = dependencies.jdk_commands()
    root = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer'
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
    minecraft = cache / 'minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar'
    if not minecraft.is_file():
        raise SystemExit(f'Missing cached Minecraft jar: {minecraft}')
    classpath = os.pathsep.join(map(str, [minecraft, *(dependencies.binary_jar(coordinate) for coordinate in (
        'com.google.guava/guava/21.0',
        'org.apache.logging.log4j/log4j-api/2.8.1',
        'org.apache.logging.log4j/log4j-core/2.8.1',
        'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209',
        'org.spongepowered/mixin/0.7.4-SNAPSHOT',
    ))]))
    with tempfile.TemporaryDirectory(prefix='lite-particle-buffer-') as tmp:
        harness = Path(tmp) / 'ParticleQuadBufferCheck.java'
        harness.write_text(HARNESS, encoding='utf-8')
        instStub = Path(tmp) / 'InstancedParticleBatcher.java'
        instStub.write_text(
            'package dev.froyln.liteoptimizer.render.particles;\n'
            'public final class InstancedParticleBatcher {\n'
            '  public static boolean isCapturing() { return false; }\n'
            '  public static void append(float a,float b,float c,float d,float e,float f,float g,float h,int i,float j,float k,float l,float m,float n) {}\n'
            '}\n', encoding='utf-8')
        result = subprocess.run([javac, '-proc:none', '-classpath', classpath, '-d', tmp,
                                 str(root / 'mixin/render/async_particles/BufferBuilderAccessor.java'),
                                 str(instStub),
                                 str(root / 'render/particles/ParticleQuadWriter.java'), str(harness)])
        if result.returncode:
            return result.returncode
        # Use a headless logger configuration instead of the game's GUI console appender.
        log_config = Path(tmp) / 'log4j2.xml'
        log_config.write_text('<Configuration><Loggers><Root level="off"/></Loggers></Configuration>',
                              encoding='utf-8')
        return subprocess.run([java, '-Dlog4j.configurationFile=' + log_config.as_uri(),
                               '-classpath', tmp + os.pathsep + classpath,
                               'ParticleQuadBufferCheck'], cwd=tmp).returncode


if __name__ == '__main__':
    raise SystemExit(main())
