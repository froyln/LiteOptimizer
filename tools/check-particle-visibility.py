#!/usr/bin/env python3
"""Run actual particle render hooks against isolated Java 8 camera/render fixtures.

No game, GL, Mixin transformer, or Gradle invocation. The fixture's vanilla
entry points dispatch the annotated HEAD/redirect handlers at their call sites.
"""
import sys
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

sys.dont_write_bytecode = True
java_source = import_module('check-particle-tick-ownership').java_source

PARTICLES = 'net.minecraft.client.particle.'
RENDER = 'net.minecraft.client.renderer.'
SODIUM = 'me.jellysquid.mods.sodium.client.'
CORE = 'dev.froyln.liteoptimizer.render.particles.'
MIXIN = 'dev.froyln.liteoptimizer.mixin.render.sodium.features.particle.cull.MixinParticleManager'
ANNOTATIONS = 'org.spongepowered.asm.mixin.'

STUBS = {
    'net.minecraft.world.World': 'public class World {}',
    'net.minecraft.util.ResourceLocation': 'public class ResourceLocation {}',
    'net.minecraft.util.ReportedException': '''
        public class ReportedException extends RuntimeException {
            public ReportedException(net.minecraft.crash.CrashReport r) { super(r.cause); }
        }
    ''',
    'net.minecraft.crash.ICrashReportDetail': 'public interface ICrashReportDetail<T> extends java.util.concurrent.Callable<T> {}',
    'net.minecraft.crash.CrashReportCategory': '''
        public class CrashReportCategory { public void addDetail(String key, ICrashReportDetail<?> detail) {} }
    ''',
    'net.minecraft.crash.CrashReport': '''
        public class CrashReport {
            public Throwable cause;
            public static CrashReport makeCrashReport(Throwable t, String title) {
                CrashReport report = new CrashReport(); report.cause = t; return report;
            }
            public CrashReportCategory makeCategory(String title) { return new CrashReportCategory(); }
        }
    ''',
    'net.minecraft.util.math.MathHelper': '''
        public class MathHelper { public static int floor(double value) { return (int) Math.floor(value); } }
    ''',
    'net.minecraft.util.math.AxisAlignedBB': '''
        public class AxisAlignedBB {
            public final double minX, minY, minZ, maxX, maxY, maxZ;
            public AxisAlignedBB(double x0, double y0, double z0, double x1, double y1, double z1) {
                minX=x0; minY=y0; minZ=z0; maxX=x1; maxY=y1; maxZ=z1;
            }
            public AxisAlignedBB grow(double d) {
                return new AxisAlignedBB(minX-d, minY-d, minZ-d, maxX+d, maxY+d, maxZ+d);
            }
        }
    ''',
    'net.minecraft.entity.Entity': '''
        public class Entity {
            public double posX, posY, posZ, lastTickPosX, lastTickPosY, lastTickPosZ;
            public Object getLook(float t) { return null; }
        }
    ''',
    RENDER + 'ActiveRenderInfo': 'public class ActiveRenderInfo {' + ''.join(
        f'public static float getRotation{axis}() {{ return 0; }}' for axis in ('X', 'Z', 'YZ', 'XY', 'XZ')) + '}',
    RENDER + 'BufferBuilder': '''
        public class BufferBuilder {
            public static RuntimeException setupFailure;
            public BufferBuilder(int size) { if (size > 0 && setupFailure != null) throw setupFailure; }
            public void begin(int mode, Object format) {}
            public static volatile RuntimeException finishFailure;
            public void finishDrawing() {
                if (finishFailure != null) throw finishFailure;
            }
            public void reset() {}
            public int getVertexCount() { return 0; }
        }
    ''',
    RENDER + 'Tessellator': '''
        public class Tessellator {
            private static final Tessellator INSTANCE = new Tessellator();
            private final BufferBuilder buffer = new BufferBuilder(0);
            public static Tessellator getInstance() { return INSTANCE; }
            public BufferBuilder getBuffer() { return buffer; }
            public void draw() {}
        }
    ''',
    RENDER + 'GlStateManager': '''
        public class GlStateManager {
            public enum SourceFactor { SRC_ALPHA }
            public enum DestFactor { ONE_MINUS_SRC_ALPHA }
            public static void enableBlend() {}
            public static void disableBlend() {}
            public static void blendFunc(SourceFactor src, DestFactor dst) {}
            public static void alphaFunc(int func, float alpha) {}
            public static void depthMask(boolean enabled) {}
            public static void color(float r, float g, float b, float a) {}
        }
    ''',
    RENDER + 'culling.Frustum': '''
        public class Frustum {
            public double x, y, z;
            public int queries;
            public boolean isBoxInFrustum(double x0, double y0, double z0, double x1, double y1, double z1) {
                synchronized (this) { queries++; }
                return x0 <= x && x <= x1 && y0 <= y && y <= y1 && z0 <= z && z <= z1;
            }
        }
    ''',
    RENDER + 'texture.TextureManager': '''
        public class TextureManager { public void bindTexture(net.minecraft.util.ResourceLocation texture) {} }
    ''',
    RENDER + 'texture.TextureMap': '''
        public class TextureMap { public static net.minecraft.util.ResourceLocation LOCATION_BLOCKS_TEXTURE; }
    ''',
    RENDER + 'vertex.DefaultVertexFormats': 'public class DefaultVertexFormats { public static Object PARTICLE_POSITION_TEX_COLOR_LMAP; }',
    'org.lwjgl.opengl.GL11': 'public class GL11 { public static final int GL_QUADS = 7; }',
    CORE + 'ParticleLightCache': '''
        public class ParticleLightCache {
            public static void beginPass(net.minecraft.world.World world) {}
            public static void beginParallelRead(net.minecraft.world.World world, int frameId) {}
            public static void endParallelRead() {}
            public static void endPass() {}
            public static int currentFrameId() { return 0; }
            public static void syncWorker(net.minecraft.world.World world, int frameId) {}
        }
    ''',
    CORE + 'ParticleQuadWriter': '''
        import net.minecraft.client.renderer.BufferBuilder;
        public class ParticleQuadWriter { public static void appendBuffer(BufferBuilder a, BufferBuilder b) {} }
    ''',
    'dev.froyln.liteoptimizer.config.Option': 'public enum Option { SODIUM, GPU_INSTANCED_PARTICLES }',
    'dev.froyln.liteoptimizer.config.Config': 'public class Config { public static boolean isActive(Option o) { return o == Option.SODIUM; } }',
    CORE + 'InstancedParticleBatcher': '''
        public final class InstancedParticleBatcher {
            public static boolean tryBeginLayer(float a, float b, float c, float d, float e, Object f) { return false; }
            public static void flush() {}
            public static void endLayer() {}
        }
    ''',
    SODIUM + 'SodiumClientMod': '''
        public class SodiumClientMod {
            private static final SodiumClientMod INSTANCE = new SodiumClientMod();
            public final SodiumClientMod advanced = this;
            public boolean useParticleCulling;
            public static SodiumClientMod options() { return INSTANCE; }
        }
    ''',
    SODIUM + 'render.SodiumWorldRenderer': '''
        import java.util.function.IntPredicate;
        import net.minecraft.client.renderer.culling.Frustum;
        public class SodiumWorldRenderer {
            private static final SodiumWorldRenderer INSTANCE = new SodiumWorldRenderer();
            public Frustum frustum;
            public IntPredicate visibleX;
            public static SodiumWorldRenderer getInstance() { return INSTANCE; }
            public static SodiumWorldRenderer getInstanceNullable() { return INSTANCE; }
            public Frustum getFrustum() { return frustum; }
            public boolean isChunkVisible(int x, int y, int z) { return y == 4 && z == 0 && visibleX.test(x); }
        }
    ''',
    ANNOTATIONS + 'Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    ANNOTATIONS + 'injection.At': 'public @interface At { String value(); String target() default ""; }',
    ANNOTATIONS + 'injection.callback.CallbackInfo': 'public class CallbackInfo {}',
    PARTICLES + 'Particle': '''
        import net.minecraft.client.renderer.BufferBuilder;
        import net.minecraft.entity.Entity;
        import net.minecraft.util.math.AxisAlignedBB;
        public class Particle {
            public static double interpPosX, interpPosY, interpPosZ;
            public static Object cameraViewDir;
            protected double prevPosX, prevPosY, prevPosZ, posX, posY, posZ;
            public AxisAlignedBB box;
            public int renders;
            public Thread renderThread;
            public void sample(double spawn, double previous, double current) {
                box = new AxisAlignedBB(spawn-.1, 64, 1.9, spawn+.1, 64.2, 2.1);
                prevPosX=previous; posX=current; prevPosY=posY=64; prevPosZ=posZ=2;
            }
            public AxisAlignedBB getBoundingBox() { return box; }
            public boolean isAlive() { return true; }
            public void onUpdate() {}
            public int getFXLayer() { return 0; }
            public int getBrightnessForRender(float partialTicks) { return 0; }
            public void renderParticle(BufferBuilder b, Entity e, float t, float a, float c, float d, float f, float g) {
                renders++;
                renderThread = Thread.currentThread();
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
    PARTICLES + 'ParticleManager': '''
        import java.lang.reflect.*;
        import java.util.Arrays;
        import dev.froyln.liteoptimizer.mixin.render.sodium.features.particle.cull.MixinParticleManager;
        import net.minecraft.client.renderer.BufferBuilder;
        import net.minecraft.entity.Entity;
        import org.spongepowered.asm.mixin.injection.*;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

        public class ParticleManager {
            private static final String TARGET = "Lnet/minecraft/client/particle/Particle;renderParticle("
                + "Lnet/minecraft/client/renderer/BufferBuilder;Lnet/minecraft/entity/Entity;FFFFFF)V";
            private final MixinParticleManager hooks = new MixinParticleManager();
            private void invoke(String route, boolean head, Object... args) {
                for (Method m : MixinParticleManager.class.getDeclaredMethods()) {
                    Inject inject = m.getAnnotation(Inject.class);
                    Redirect redirect = m.getAnnotation(Redirect.class);
                    if (head ? inject != null && Arrays.asList(inject.method()).contains(route)
                            && "HEAD".equals(inject.at().value())
                        : redirect != null && Arrays.asList(redirect.method()).contains(route)
                            && "INVOKE".equals(redirect.at().value()) && TARGET.equals(redirect.at().target())) {
                        try { m.setAccessible(true); m.invoke(hooks, args); return; }
                        catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                    }
                }
                throw new AssertionError("missing hook: " + route + (head ? " HEAD" : " redirect"));
            }
            public void renderParticles(Particle p, float t) { render("renderParticles", p, t); }
            public void renderLitParticles(Particle p, float t) { render("renderLitParticles", p, t); }
            private void render(String route, Particle p, float t) {
                Entity e = new Entity();
                invoke(route, true, e, t, new CallbackInfo());
                invoke(route, false, p, new BufferBuilder(0), e, t, 0f, 0f, 0f, 0f, 0f);
            }
        }
    ''',
}
for annotation in ('Inject', 'Redirect'):
    STUBS[ANNOTATIONS + 'injection.' + annotation] = (
        'import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) '
        f'public @interface {annotation} {{ String[] method(); At at(); }}')
for name in '''BlockDust Breaking Bubble Cloud Crit Digging DragonBreath Drip EnchantmentTable EndRod
               Explosion ExplosionHuge FallingDust Flame Heart Lava Note Portal Rain Redstone SimpleAnimated
               SmokeLarge SmokeNormal SnowShovel Spell Spit Splash Suspend SuspendedTown SweepAttack Totem WaterWake'''.split():
    STUBS[PARTICLES + 'Particle' + name] = f'public class Particle{name} extends Particle {{}}'
for name in ('ExplosionLarge', 'ItemPickup', 'MobAppearance'):
    STUBS[PARTICLES + 'Particle' + name] = (
        f'public class Particle{name} extends Particle {{ public int getFXLayer() {{ return 3; }} }}')

HARNESS = '''
import dev.froyln.liteoptimizer.render.particles.AsyncParticleEngine;
import java.util.ArrayDeque;
import java.util.function.IntPredicate;
import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.entity.Entity;
import net.minecraft.world.World;

public class VisibilityCheck {
    private static final SodiumWorldRenderer RENDERER = SodiumWorldRenderer.getInstance();
    private static final ParticleManager VANILLA = new ParticleManager();
    private static final Thread CALLER = Thread.currentThread();

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Particle sample(Particle p, double spawn, double previous, double current) {
        p.sample(spawn, previous, current);
        return p;
    }

    private static Frustum camera(double x) {
        Frustum f = new Frustum(); f.x=x; f.y=64; f.z=2; return f;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void async(float partial, Particle... particles) {
        ArrayDeque<Particle>[][] layers = new ArrayDeque[3][2];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 2; j++) layers[i][j] = new ArrayDeque<>();
        for (Particle p : particles) {
            // Exercise the engine's guard for a special particle if queued on its regular path.
            layers[Math.min(2, p.getFXLayer())][0].add(p);
        }
        AsyncParticleEngine.renderParticles(new World(), layers, new TextureManager(), null, new Entity(), partial);
    }

    private static void verify(String route, Particle p, Frustum camera, IntPredicate sections,
            float partial, int renders) {
        RENDERER.frustum = camera;
        RENDERER.visibleX = sections;
        SodiumClientMod.options().advanced.useParticleCulling = true;
        Object originalBox = p.getBoundingBox();
        if (route.equals("async")) async(partial, p);
        else if (p.getFXLayer() == 3) VANILLA.renderLitParticles(p, partial);
        else VANILLA.renderParticles(p, partial);
        check(p.getBoundingBox() == originalBox, "physics bounding box changed");
        check(p.renders == renders, "expected " + renders + " render(s), got " + p.renders);
    }

    private static void keep(String route, Particle p, Frustum camera, IntPredicate sections, float partial) {
        verify(route, p, camera, sections, partial, 1);
    }

    private static void ordinaryControls() {
        keep("async", sample(new Particle(), 14, 14, 14), camera(14), x -> x == 0, 1f);
        verify("async", sample(new Particle(), 14, 14, 14), camera(14), x -> x == 1, 1f, 0);
        Frustum offscreen = camera(18);
        verify("async", sample(new Particle(), 14, 14, 14), offscreen, x -> true, 1f, 0);
        check(offscreen.queries == 1, "async frustum not queried");
        verify("vanilla", sample(new Particle(), 14, 14, 14), camera(18), x -> true, 1f, 0);
        keep("vanilla", sample(new Particle(), 14, 14, 14), camera(14), x -> false, 1f);
        Particle lit = new Particle() { @Override public int getFXLayer() { return 3; } };
        verify("vanilla", sample(lit, 14, 14, 14), camera(18), x -> true, 1f, 0);
    }

    private static void disabledAndMissingCamera() {
        RENDERER.frustum = camera(20);
        RENDERER.visibleX = x -> false;
        SodiumClientMod.options().advanced.useParticleCulling = false;
        Particle p = sample(new Particle(), 14, 14, 14);
        async(1f, p);
        VANILLA.renderParticles(p, 1f);
        check(p.renders == 2 && RENDERER.frustum.queries == 0, "disabled option still culled");
        verify("async", sample(new Particle(), 14, 14, 14), null, x -> false, 1f, 0);
        keep("vanilla", sample(new Particle(), 14, 14, 14), null, x -> false, 1f);
    }

    private static void denseOverlay() {
        RENDERER.frustum = camera(18);
        RENDERER.visibleX = x -> x == 1;
        SodiumClientMod.options().advanced.useParticleCulling = true;
        Particle[] particles = new Particle[256];
        for (int i = 0; i < particles.length; i++) particles[i] = sample(new ParticleFirework.Overlay(), 12, 12, 12);
        async(1f, particles);
        int rendered = 0, worker = 0;
        for (Particle p : particles) {
            rendered += p.renders;
            if (p.renderThread != null && p.renderThread != CALLER) worker++;
        }
        check(rendered == 256, "expected 256 render(s), got " + rendered);
        check(worker == 128, "expected 128 background render(s), got " + worker);
    }

    private static void rejectedSlice() {
        java.util.concurrent.ExecutorService stopped = java.util.concurrent.Executors.newSingleThreadExecutor();
        stopped.shutdown();
        try {
            java.lang.reflect.Field pool = AsyncParticleEngine.class.getDeclaredField("pool");
            pool.setAccessible(true);
            Object original = pool.get(null);
            pool.set(null, stopped);
            try {
                denseOverlay();
                throw new AssertionError("expected rejection");
            } catch (java.util.concurrent.RejectedExecutionException expected) {
                java.lang.reflect.Field scratch = AsyncParticleEngine.class.getDeclaredField("scratchParticles");
                scratch.setAccessible(true);
                for (Particle particle : (Particle[]) scratch.get(null)) check(particle == null, "retained particle");
            } finally {
                pool.set(null, original);
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static void finishFailure() {
        RuntimeException failure = new RuntimeException("worker finish failed");
        net.minecraft.client.renderer.BufferBuilder.finishFailure = failure;
        try {
            denseOverlay();
            throw new AssertionError("worker exception swallowed");
        } catch (net.minecraft.util.ReportedException e) {
            check(e.getCause() == failure, "wrong failure");
        } finally {
            net.minecraft.client.renderer.BufferBuilder.finishFailure = null;
        }
    }

    private static int run(String label, Runnable test) {
        try { test.run(); System.out.println("PASS " + label); return 0; }
        catch (AssertionError | RuntimeException e) { System.err.println("FAIL " + label + ": " + e.getMessage()); return 1; }
    }

    public static void main(String[] args) {
        check("1.8".equals(System.getProperty("java.specification.version")), "requires Java 8");
        check(Runtime.getRuntime().availableProcessors() == 6, "requires six reported processors");
        int failures = 0;
        for (String route : new String[] {"async", "vanilla"}) {
            failures += run(route + " guardian bypass", () -> keep(route, sample(new ParticleMobAppearance(), 14, 14, 14), camera(40), x -> false, 1f));
            failures += run(route + " pickup bypass", () -> keep(route, sample(new ParticleItemPickup(), 14, 14, 14), camera(40), x -> false, 1f));
            failures += run(route + " portal current position", () -> keep(route, sample(new ParticlePortal(), 14, 14, 18), camera(18), x -> x == 1, 1f));
            failures += run(route + " enchantment interpolated position", () -> keep(route, sample(new ParticleEnchantmentTable(), 12, 14, 22), camera(18), x -> x == 1, .5f));
            failures += run(route + " portal rejects stale origin", () -> {
                verify(route, sample(new ParticlePortal(), 14, 14, 18), camera(14), x -> true, 1f, 0);
                if (route.equals("async")) {
                    verify(route, sample(new ParticlePortal(), 14, 14, 18), camera(18), x -> x == 0, 1f, 0);
                }
            });
            failures += run(route + " overlay reaches across edge", () -> {
                keep(route, sample(new ParticleFirework.Overlay(), 12, 12, 12), camera(19), x -> x == 1, 1f);
                verify(route, sample(new ParticleFirework.Overlay(), 12, 12, 12), camera(30), x -> true, 1f, 0);
                if (route.equals("async")) {
                    verify(route, sample(new ParticleFirework.Overlay(), 12, 12, 12), camera(19), x -> x == 2, 1f, 0);
                }
            });
            failures += run(route + " large explosion reaches across edge", () -> keep(route, sample(new ParticleExplosionLarge(), 14, 14, 14), camera(16.5), x -> x == 1, 1f));
        }
        failures += run("ordinary frustum and section culling preserved", VisibilityCheck::ordinaryControls);
        failures += run("disabled culling and missing camera preserved", VisibilityCheck::disabledAndMissingCamera);
        failures += run("worker setup cleanup", () -> {
            RuntimeException failure = new RuntimeException();
            net.minecraft.client.renderer.BufferBuilder.setupFailure = failure;
            try {
                denseOverlay();
                throw new AssertionError("expected setup failure");
            } catch (RuntimeException ex) {
                check(ex == failure, "wrong exception");
                try {
                    java.lang.reflect.Field scratch = AsyncParticleEngine.class.getDeclaredField("scratchParticles");
                    scratch.setAccessible(true);
                    for (Particle p : (Particle[]) scratch.get(null)) check(p == null, "setup retained particle");
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            } finally {
                net.minecraft.client.renderer.BufferBuilder.setupFailure = null;
            }
        });
        failures += run("rejected worker cleanup", VisibilityCheck::rejectedSlice);
        failures += run("worker finish failure", VisibilityCheck::finishFailure);
        failures += run("async background overlay", VisibilityCheck::denseOverlay);
        if (failures != 0) System.exit(1);
    }
}
'''


def main():
    java, javac = import_module('check-dependencies').jdk_commands()
    root = Path(__file__).resolve().parents[1] / 'src/main/java'
    production = [root / (name.replace('.', '/') + '.java') for name in (CORE + 'AsyncParticleEngine', MIXIN)]
    shared = root / ((CORE + 'ParticleVisibility').replace('.', '/') + '.java')
    if shared.is_file():
        production.append(shared)
    entry = PARTICLES + 'VisibilityCheck'
    with tempfile.TemporaryDirectory(prefix='lite-particle-visibility-') as tmp:
        sources = [java_source(Path(tmp), name, body) for name, body in STUBS.items()]
        sources.append(java_source(Path(tmp), entry, HARNESS))
        compiled = subprocess.run([javac, '-proc:none', '-d', tmp, *map(str, production), *sources], cwd=tmp)
        if compiled.returncode:
            return compiled.returncode
        return subprocess.run([java, '-XX:ActiveProcessorCount=6', '-classpath', tmp, entry], cwd=tmp, timeout=30).returncode


if __name__ == '__main__':
    raise SystemExit(main())
