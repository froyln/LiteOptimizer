#!/usr/bin/env python3
"""Verify AsyncParticleEngine and ParticleLightCache thread safety on Java 8."""
import os
from importlib import import_module
from pathlib import Path
import subprocess
import sys
import tempfile

sys.dont_write_bytecode = True
java_source = import_module('check-particle-tick-ownership').java_source

PARTICLES = 'net.minecraft.client.particle.'
CORE = 'dev.froyln.liteoptimizer.render.particles.'

STUBS = {
    'dev.froyln.liteoptimizer.config.Option': 'public enum Option { SODIUM, GPU_INSTANCED_PARTICLES }',
    'dev.froyln.liteoptimizer.config.Config': '''
        public class Config {
            public static boolean sodiumActive = true;
            public static boolean isActive(Option o) { return o == Option.SODIUM && sodiumActive; }
        }
    ''',
    CORE + 'InstancedParticleBatcher': '''
        public final class InstancedParticleBatcher {
            public static boolean tryBeginLayer(float a, float b, float c, float d, float e, Object f) { return false; }
            public static void flush() {}
            public static void endLayer() {}
        }
    ''',
    'me.jellysquid.mods.sodium.client.SodiumClientMod': '''
        public class SodiumClientMod {
            private static final SodiumClientMod INSTANCE = new SodiumClientMod();
            public final SodiumClientMod advanced = this;
            public boolean useParticleCulling = true;
            public static SodiumClientMod options() { return INSTANCE; }
        }
    ''',
    'me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer': '''
        import net.minecraft.client.renderer.culling.Frustum;
        public class SodiumWorldRenderer {
            private static final SodiumWorldRenderer INSTANCE = new SodiumWorldRenderer();
            public static Thread expectedThread;
            public static int offThreadCalls;
            public static int calls;
            public static SodiumWorldRenderer getInstanceNullable() { return INSTANCE; }
            public Frustum getFrustum() { return null; }
            public boolean isChunkVisible(int x, int y, int z) {
                calls++;
                if (expectedThread != null && Thread.currentThread() != expectedThread) {
                    offThreadCalls++;
                }
                return true;
            }
        }
    ''',
    'net.minecraft.world.World': '''
        import java.util.concurrent.atomic.AtomicInteger;
        import net.minecraft.util.math.BlockPos;
        public class World {
            public static Thread expectedThread;
            public final AtomicInteger loadedCalls = new AtomicInteger();
            public final AtomicInteger lightCalls = new AtomicInteger();
            public final AtomicInteger offThreadCalls = new AtomicInteger();
            private void checkThread() {
                if (expectedThread != null && Thread.currentThread() != expectedThread) {
                    offThreadCalls.incrementAndGet();
                }
            }
            public boolean isBlockLoaded(BlockPos pos) {
                checkThread();
                loadedCalls.incrementAndGet();
                return true;
            }
            public int getCombinedLight(BlockPos pos, int lightValue) {
                checkThread();
                lightCalls.incrementAndGet();
                return ((pos.getX() & 0xF) << 20) | ((pos.getY() & 0xF) << 16) | ((pos.getZ() & 0xF) << 4);
            }
        }
    ''',
    'net.minecraft.util.ResourceLocation': 'public class ResourceLocation {}',
    'net.minecraft.util.ReportedException': '''
        public class ReportedException extends RuntimeException {
            public ReportedException(net.minecraft.crash.CrashReport r) { super(r.cause); }
        }
    ''',
    'net.minecraft.crash.ICrashReportDetail': 'public interface ICrashReportDetail<T> extends java.util.concurrent.Callable<T> {}',
    'net.minecraft.crash.CrashReportCategory': '''
        public class CrashReportCategory { public void addDetail(String k, ICrashReportDetail<?> d) {} }
    ''',
    'net.minecraft.crash.CrashReport': '''
        public class CrashReport {
            public Throwable cause;
            public static CrashReport makeCrashReport(Throwable t, String title) {
                CrashReport r = new CrashReport(); r.cause = t; return r;
            }
            public CrashReportCategory makeCategory(String title) { return new CrashReportCategory(); }
        }
    ''',
    'net.minecraft.util.math.MathHelper': '''
        public class MathHelper {
            public static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; }
        }
    ''',
    'net.minecraft.util.math.BlockPos': '''
        public class BlockPos {
            private int x, y, z;
            public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
            public static class MutableBlockPos extends BlockPos {
                public MutableBlockPos() { super(0, 0, 0); }
                public MutableBlockPos setPos(int x, int y, int z) {
                    try {
                        java.lang.reflect.Field fx = BlockPos.class.getDeclaredField("x");
                        java.lang.reflect.Field fy = BlockPos.class.getDeclaredField("y");
                        java.lang.reflect.Field fz = BlockPos.class.getDeclaredField("z");
                        fx.setAccessible(true); fy.setAccessible(true); fz.setAccessible(true);
                        fx.setInt(this, x); fy.setInt(this, y); fz.setInt(this, z);
                    } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                    return this;
                }
            }
        }
    ''',
    'net.minecraft.util.math.AxisAlignedBB': '''
        public class AxisAlignedBB {
            public final double minX, minY, minZ, maxX, maxY, maxZ;
            public AxisAlignedBB(double a, double b, double c, double d, double e, double f) {
                minX=a; minY=b; minZ=c; maxX=d; maxY=e; maxZ=f;
            }
            public AxisAlignedBB grow(double d) { return new AxisAlignedBB(minX-d,minY-d,minZ-d,maxX+d,maxY+d,maxZ+d); }
        }
    ''',
    'net.minecraft.entity.Entity': '''
        public class Entity {
            public double posX, posY, posZ, lastTickPosX, lastTickPosY, lastTickPosZ;
            public Object getLook(float t) { return null; }
        }
    ''',
    'org.lwjgl.opengl.GL11': 'public class GL11 { public static final int GL_QUADS = 7; }',
    'net.minecraft.client.renderer.ActiveRenderInfo': 'public class ActiveRenderInfo {' + ''.join(
        f'public static float getRotation{a}() {{ return 0; }}' for a in ('X', 'Z', 'YZ', 'XY', 'XZ')) + '}',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': 'public class DefaultVertexFormats { public static final Object PARTICLE_POSITION_TEX_COLOR_LMAP = new Object(); }',
    'net.minecraft.client.renderer.BufferBuilder': '''
        public class BufferBuilder {
            public boolean isDrawing;
            public int quads;
            public int resets;
            public BufferBuilder(int size) {}
            public void begin(int mode, Object fmt) {
                if (isDrawing) throw new IllegalStateException("Already building!");
                isDrawing = true;
                quads = 0;
            }
            public void finishDrawing() {
                if (!isDrawing) throw new IllegalStateException("Not building!");
                isDrawing = false;
            }
            public void reset() {
                quads = 0;
                resets++;
            }
            public int getVertexCount() { return quads * 4; }
        }
    ''',
    'net.minecraft.client.renderer.Tessellator': '''
        public class Tessellator {
            private static final Tessellator INSTANCE = new Tessellator();
            private final BufferBuilder buffer = new BufferBuilder(0);
            public int draws;
            public static Tessellator getInstance() { return INSTANCE; }
            public BufferBuilder getBuffer() { return buffer; }
            public void draw() {
                buffer.finishDrawing();
                buffer.reset();
                draws++;
            }
        }
    ''',
    'net.minecraft.client.renderer.GlStateManager': '''
        public class GlStateManager {
            public enum SourceFactor { SRC_ALPHA }
            public enum DestFactor { ONE_MINUS_SRC_ALPHA }
            public static void enableBlend() {}
            public static void disableBlend() {}
            public static void blendFunc(SourceFactor a, DestFactor b) {}
            public static void alphaFunc(int f, float a) {}
            public static void depthMask(boolean b) {}
            public static void color(float r, float g, float b, float a) {}
        }
    ''',
    'net.minecraft.client.renderer.culling.Frustum': '''
        public class Frustum {
            public boolean isBoxInFrustum(double a, double b, double c, double d, double e, double f) { return true; }
        }
    ''',
    'net.minecraft.client.renderer.texture.TextureManager': 'public class TextureManager { public void bindTexture(net.minecraft.util.ResourceLocation l) {} }',
    'net.minecraft.client.renderer.texture.TextureMap': 'public class TextureMap { public static final net.minecraft.util.ResourceLocation LOCATION_BLOCKS_TEXTURE = new net.minecraft.util.ResourceLocation(); }',
    CORE + 'ParticleQuadWriter': '''
        import net.minecraft.client.renderer.BufferBuilder;
        public class ParticleQuadWriter {
            public static void appendBuffer(BufferBuilder dst, BufferBuilder src) {
                dst.quads += src.quads;
            }
        }
    ''',
    PARTICLES + 'Particle': '''
        import dev.froyln.liteoptimizer.render.particles.ParticleLightCache;
        import net.minecraft.client.renderer.BufferBuilder;
        import net.minecraft.entity.Entity;
        import net.minecraft.util.math.*;
        import net.minecraft.world.World;
        public class Particle {
            public static double interpPosX, interpPosY, interpPosZ;
            public static Object cameraViewDir;
            protected World world;
            protected double prevPosX, prevPosY, prevPosZ, posX, posY, posZ;
            public AxisAlignedBB box;
            public int renderedLight = -1;
            public Thread renderThread;
            public Particle() {}
            public Particle(World w, double x, double y, double z) {
                this.world = w; this.posX = this.prevPosX = x; this.posY = this.prevPosY = y; this.posZ = this.prevPosZ = z;
                this.box = new AxisAlignedBB(x-0.1, y-0.1, z-0.1, x+0.1, y+0.1, z+0.1);
            }
            public AxisAlignedBB getBoundingBox() { return box; }
            public int getFXLayer() { return 0; }
            public boolean isAlive() { return true; }
            public void onUpdate() {}
            public int getBrightnessForRender(float t) {
                return ParticleLightCache.getCombinedLight(world, MathHelper.floor(posX), MathHelper.floor(posY), MathHelper.floor(posZ));
            }
            public void renderParticle(BufferBuilder b, Entity e, float t, float a, float c, float d, float f, float g) {
                renderedLight = getBrightnessForRender(t);
                renderThread = Thread.currentThread();
                synchronized (b) { b.quads++; }
            }
        }
    ''',
    PARTICLES + 'ParticleDigging': '''
        import dev.froyln.liteoptimizer.render.particles.ParticleLightCache;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.World;
        public class ParticleDigging extends Particle {
            public BlockPos sourcePos;
            public ParticleDigging(World w, double x, double y, double z, BlockPos src) { super(w, x, y, z); this.sourcePos = src; }
            @Override public int getBrightnessForRender(float t) {
                int i = super.getBrightnessForRender(t);
                if (i != 0) return i;
                return sourcePos == null ? 0 : ParticleLightCache.getCombinedLight(world, sourcePos.getX(), sourcePos.getY(), sourcePos.getZ());
            }
        }
    ''',
    PARTICLES + 'ParticleFirework': '''
        public class ParticleFirework {
            public static class Overlay extends Particle {}
            public static class Spark extends Particle {}
            public static class Starter extends Particle {}
        }
    ''',
}
for name in '''BlockDust Breaking Bubble Cloud Crit DragonBreath Drip EnchantmentTable EndRod
               Explosion ExplosionHuge FallingDust Flame Heart Lava Note Portal Rain Redstone SimpleAnimated
               SmokeLarge SmokeNormal SnowShovel Spell Spit Splash Suspend SuspendedTown SweepAttack Totem WaterWake'''.split():
    if name == 'SmokeNormal':
        STUBS[PARTICLES + 'ParticleSmokeNormal'] = '''
            import net.minecraft.client.renderer.BufferBuilder;
            import net.minecraft.entity.Entity;
            import net.minecraft.world.World;
            public class ParticleSmokeNormal extends Particle {
                public RuntimeException boom;
                public ParticleSmokeNormal(World w, double x, double y, double z) { super(w, x, y, z); }
                @Override public void renderParticle(BufferBuilder b, Entity e, float t, float a, float c, float d, float f, float g) {
                    if (boom != null) throw boom;
                    super.renderParticle(b, e, t, a, c, d, f, g);
                }
            }
        '''
    else:
        STUBS[PARTICLES + 'Particle' + name] = f'public class Particle{name} extends Particle {{}}'

for name in ('ExplosionLarge', 'ItemPickup', 'MobAppearance'):
    STUBS[PARTICLES + 'Particle' + name] = (
        f'public class Particle{name} extends Particle {{ public int getFXLayer() {{ return 3; }} }}')

HARNESS = r'''
import dev.froyln.liteoptimizer.render.particles.AsyncParticleEngine;
import dev.froyln.liteoptimizer.render.particles.ParticleLightCache;
import java.lang.reflect.Field;
import java.util.*;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.entity.Entity;
import net.minecraft.util.ReportedException;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

public class ParticleRenderSafetyCheck {
    private static final Thread MAIN = Thread.currentThread();

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    @SuppressWarnings("unchecked")
    private static ArrayDeque<Particle>[][] emptyLayers() {
        ArrayDeque<Particle>[][] layers = new ArrayDeque[3][2];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 2; j++) layers[i][j] = new ArrayDeque<>();
        return layers;
    }

    private static void checkSweepExcluded() throws Exception {
        Field f = AsyncParticleEngine.class.getDeclaredField("SAFE_RENDER_CLASSES");
        f.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<Class<?>> safe = (Set<Class<?>>) f.get(null);
        check(!safe.contains(ParticleSweepAttack.class), "ParticleSweepAttack must not be in SAFE_RENDER_CLASSES");
        System.out.println("PASS ParticleSweepAttack excluded from SAFE_RENDER_CLASSES");
    }

    private static void checkLightCacheGrowthAndSnapshot() throws Exception {
        World world = new World();
        World.expectedThread = MAIN;
        ParticleLightCache.beginPass(world);
        int count = 2600;
        int[] expected = new int[count];
        for (int i = 0; i < count; i++) {
            int x = i % 100;
            int y = 64 + (i / 500);
            int z = i / 100;
            expected[i] = ParticleLightCache.getCombinedLight(world, x, y, z);
        }
        check(world.lightCalls.get() == count, "expected " + count + " initial misses, got " + world.lightCalls.get());
        // Re-read on main thread: 0 evictions expected even past 2048 entries.
        for (int i = 0; i < count; i++) {
            int got = ParticleLightCache.getCombinedLight(world, i % 100, 64 + (i / 500), i / 100);
            check(got == expected[i], "value mismatch for " + i);
        }
        check(world.lightCalls.get() == count, "cache evicted entries during pass");

        ParticleLightCache.beginParallelRead(world, ParticleLightCache.currentFrameId());
        Thread worker = new Thread(() -> {
            for (int i = 0; i < count; i++) {
                int got = ParticleLightCache.getCombinedLight(world, i % 100, 64 + (i / 500), i / 100);
                if (got != expected[i]) throw new AssertionError("worker snapshot mismatch at " + i);
            }
            // Miss from worker thread must return 0 without touching World.
            if (ParticleLightCache.getCombinedLight(world, 9999, 100, 9999) != 0) {
                throw new AssertionError("worker miss must return 0");
            }
        });
        worker.start();
        worker.join();
        ParticleLightCache.endParallelRead();
        ParticleLightCache.endPass();
        check(world.offThreadCalls.get() == 0, "worker touched World " + world.offThreadCalls.get() + " times");
        check(world.lightCalls.get() == count, "parallel read caused extra world calls");
        System.out.println("PASS ParticleLightCache growth (2600 entries, 0 evictions) and read-only worker snapshot");
    }

    private static void checkParallelWorldAndSodiumSafety() {
        World world = new World();
        World.expectedThread = MAIN;
        SodiumWorldRenderer.expectedThread = MAIN;
        SodiumWorldRenderer.offThreadCalls = 0;
        SodiumWorldRenderer.calls = 0;

        ArrayDeque<Particle>[][] layers = emptyLayers();
        List<Particle> particles = new ArrayList<>();
        for (int i = 0; i < 320; i++) {
            Particle p;
            if (i % 4 == 0) {
                p = new ParticleDigging(world, i, 64, 0, new BlockPos(i, 63, 0));
            } else {
                p = new ParticleSmokeNormal(world, i, 64, i % 3);
            }
            layers[0][0].add(p);
            particles.add(p);
        }
        // Dark ParticleDigging (super light == 0 at pos 0,64,0 since 64 & 0xF == 0) falls back to sourcePos (5, 65, 2)
        ParticleDigging darkDig = new ParticleDigging(world, 0, 64, 0, new BlockPos(5, 65, 2));
        layers[0][0].add(darkDig);
        BufferBuilder mainBuf = Tessellator.getInstance().getBuffer();
        int drawsBefore = Tessellator.getInstance().draws;
        AsyncParticleEngine.renderParticles(world, layers, new TextureManager(), null, new Entity(), 1.0F);
        check(!mainBuf.isDrawing, "Tessellator left drawing");
        check(Tessellator.getInstance().draws == drawsBefore + 1, "expected 1 draw");
        check(world.offThreadCalls.get() == 0, "World accessed off-thread: " + world.offThreadCalls.get());
        check(SodiumWorldRenderer.offThreadCalls == 0, "SodiumWorldRenderer accessed off-thread: " + SodiumWorldRenderer.offThreadCalls);
        check(SodiumWorldRenderer.calls == 321, "expected 321 visibility checks, got " + SodiumWorldRenderer.calls);
        int expectedDark = ((5 & 0xF) << 20) | ((65 & 0xF) << 16) | ((2 & 0xF) << 4);
        check(darkDig.renderedLight == expectedDark, "dark ParticleDigging sourcePos light mismatch: " + darkDig.renderedLight + " vs " + expectedDark);
        int workerCount = 0;
        for (Particle p : particles) {
            int expected = (((int) p.posX) & 0xF) << 20
                    | ((64 & 0xF) << 16)
                    | (((int) p.posZ & 0xF) << 4);
            if (expected == 0 && p instanceof ParticleDigging) {
                BlockPos src = ((ParticleDigging) p).sourcePos;
                expected = ((src.getX() & 0xF) << 20) | ((src.getY() & 0xF) << 16) | ((src.getZ() & 0xF) << 4);
            }
            check(p.renderedLight == expected, "wrong light on particle: " + p.renderedLight + " vs " + expected);
            if (p.renderThread != null && p.renderThread != MAIN) workerCount++;
        }
        check(workerCount > 0, "expected background workers to stage vertices");
        System.out.println("PASS parallel render safety: 320 particles, 0 off-thread World/Sodium calls, " + workerCount + " worker-staged");
    }

    private static void checkTessellatorResetOnError() throws Exception {
        World world = new World();
        World.expectedThread = MAIN;
        SodiumWorldRenderer.expectedThread = MAIN;
        BufferBuilder mainBuf = Tessellator.getInstance().getBuffer();

        // 1. Sequential failure resets Tessellator
        ArrayDeque<Particle>[][] seqLayers = emptyLayers();
        RuntimeException seqBoom = new RuntimeException("seq boom");
        seqLayers[0][0].add(new ParticleSmokeNormal(world, 1, 64, 1) {
            @Override public void renderParticle(BufferBuilder b, Entity e, float t, float a, float c, float d, float f, float g) {
                throw seqBoom;
            }
        });
        boolean caughtSeq = false;
        try {
            AsyncParticleEngine.renderParticles(world, seqLayers, new TextureManager(), null, new Entity(), 1.0F);
        } catch (ReportedException ex) {
            caughtSeq = ex.getCause() == seqBoom;
        }
        check(caughtSeq, "sequential failure did not propagate ReportedException");
        check(!mainBuf.isDrawing, "Tessellator left building after sequential error");
        mainBuf.begin(7, null);
        mainBuf.finishDrawing();

        // 2. Parallel worker failure resets Tessellator and worker buffers
        ArrayDeque<Particle>[][] parLayers = emptyLayers();
        RuntimeException parBoom = new RuntimeException("par boom");
        for (int i = 0; i < 300; i++) {
            ParticleSmokeNormal p = new ParticleSmokeNormal(world, i, 64, 1);
            if (i == 220) {
                p.boom = parBoom;
            }
            parLayers[0][0].add(p);
        }
        boolean caughtPar = false;
        try {
            AsyncParticleEngine.renderParticles(world, parLayers, new TextureManager(), null, new Entity(), 1.0F);
        } catch (ReportedException ex) {
            caughtPar = ex.getCause() == parBoom;
        }
        check(caughtPar, "parallel failure did not propagate ReportedException");
        check(!mainBuf.isDrawing, "Tessellator left building after parallel error");
        Field wbField = AsyncParticleEngine.class.getDeclaredField("workerBuffers");
        wbField.setAccessible(true);
        BufferBuilder[] wbs = (BufferBuilder[]) wbField.get(null);
        for (int i = 0; i < wbs.length; i++) {
            check(!wbs[i].isDrawing && wbs[i].quads == 0, "worker buffer " + i + " not reset after parallel error");
        }
        mainBuf.begin(7, null);
        mainBuf.finishDrawing();
        System.out.println("PASS Tessellator and worker buffers reset after sequential and parallel errors");
    }

    public static void main(String[] args) throws Exception {
        check("1.8".equals(System.getProperty("java.specification.version")), "requires Java 8");
        check(Runtime.getRuntime().availableProcessors() == 6, "requires 6 processors");
        checkSweepExcluded();
        checkLightCacheGrowthAndSnapshot();
        checkParallelWorldAndSodiumSafety();
        checkTessellatorResetOnError();
    }
}
'''


def main():
    java, javac = import_module('check-dependencies').jdk_commands()
    root = Path(__file__).resolve().parents[1] / 'src/main/java'
    prod = [root / (CORE.replace('.', '/') + name + '.java')
            for name in ('AsyncParticleEngine', 'ParticleLightCache', 'ParticleVisibility')]
    entry = PARTICLES + 'ParticleRenderSafetyCheck'
    with tempfile.TemporaryDirectory(prefix='lite-particle-safety-') as tmp:
        sources = [java_source(Path(tmp), name, body) for name, body in STUBS.items()]
        sources.append(java_source(Path(tmp), entry, HARNESS))
        subprocess.run([javac, '-proc:none', '-d', tmp, *map(str, prod), *sources], check=True)
        return subprocess.run([java, '-XX:ActiveProcessorCount=6', '-classpath', tmp, entry], timeout=30).returncode


if __name__ == '__main__':
    raise SystemExit(main())
