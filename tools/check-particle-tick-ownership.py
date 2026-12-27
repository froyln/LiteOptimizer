#!/usr/bin/env python3
"""Exercise real Minecraft 1.12.2 particle updates with a fake world and Java 8.

Set JAVA_HOME or put a Java 8 JDK on PATH. Uses a cached MCP jar without starting
Minecraft, applying Mixins, or running Gradle. All generated files are temporary.
"""
import os
from importlib import import_module
from pathlib import Path
import subprocess
import sys
import tempfile


# Use the actual ParticleRain/ParticleSmokeNormal bytecode. Replace the world
# boundary, not the onUpdate methods or the engine's class/worker selection.
STUBS = {
    'net.minecraft.world.IBlockAccess': 'public interface IBlockAccess {}',
    'net.minecraft.block.state.IBlockState': '''
        public interface IBlockState {
            net.minecraft.block.material.Material getMaterial();
            net.minecraft.block.Block getBlock();
            net.minecraft.util.math.AxisAlignedBB getBoundingBox(
                    net.minecraft.world.IBlockAccess world, net.minecraft.util.math.BlockPos pos);
        }
    ''',
    'net.minecraft.world.World': '''
        import java.util.*;
        import net.minecraft.block.Block;
        import net.minecraft.block.material.Material;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.entity.Entity;
        import net.minecraft.util.math.*;

        public class World implements IBlockAccess {
            public final List<Integer> updates = Collections.synchronizedList(new ArrayList<>());
            public final List<Thread> writes = Collections.synchronizedList(new ArrayList<>());
            private final boolean rain;
            public World(boolean rain) { this.rain = rain; }

            public List<AxisAlignedBB> getCollisionBoxes(Entity entity, AxisAlignedBB box) {
                if (!rain) {
                    int x = (int) Math.round((box.minX + box.maxX) / 2);
                    updates.add(x);
                    movingPistonCollision();
                }
                return Collections.emptyList();
            }

            private void movingPistonCollision() { immediateTileEntityLookup(); }
            private void immediateTileEntityLookup() { writes.add(Thread.currentThread()); }

            public IBlockState getBlockState(BlockPos pos) {
                if (!rain) throw new AssertionError("unexpected block state lookup");
                return new IBlockState() {
                    public Material getMaterial() { return Material.ROCK; }
                    public Block getBlock() { return null; }
                    public AxisAlignedBB getBoundingBox(IBlockAccess world, BlockPos position) {
                        // Model a shulker box querying a missing tile entity for its bounds.
                        updates.add(position.getX());
                        immediateTileEntityLookup();
                        return new AxisAlignedBB(0, 0, 0, 1, .125, 1);
                    }
                };
            }
        }
    ''',
    'dev.froyln.liteoptimizer.config.Option': 'public enum Option { SODIUM, GPU_INSTANCED_PARTICLES }',
    'dev.froyln.liteoptimizer.config.Config': '''
        public class Config {
            public static boolean isActive(Option option) { throw new AssertionError("render only"); }
        }
    ''',
    'dev.froyln.liteoptimizer.render.particles.InstancedParticleBatcher': '''
        public final class InstancedParticleBatcher {
            public static boolean tryBeginLayer(float a, float b, float c, float d, float e, Object f) { return false; }
            public static void flush() {}
            public static void endLayer() {}
        }
    ''',
    'me.jellysquid.mods.sodium.client.SodiumClientMod': '''
        public class SodiumClientMod {
            public SodiumClientMod advanced;
            public boolean useParticleCulling;
            public static SodiumClientMod options() { throw new AssertionError("render only"); }
        }
    ''',
    'me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer': '''
        public class SodiumWorldRenderer {
            public static SodiumWorldRenderer getInstanceNullable() { throw new AssertionError("render only"); }
            public net.minecraft.client.renderer.culling.Frustum getFrustum() { throw new AssertionError(); }
            public boolean isChunkVisible(int x, int y, int z) { throw new AssertionError(); }
        }
    ''',
    'dev.froyln.liteoptimizer.render.particles.ParticleLightCache': '''
        public class ParticleLightCache {
            public static void beginPass(net.minecraft.world.World world) { throw new AssertionError(); }
            public static void beginParallelRead(net.minecraft.world.World world, int frameId) { throw new AssertionError(); }
            public static void endParallelRead() { throw new AssertionError(); }
            public static void endPass() { throw new AssertionError(); }
            public static int currentFrameId() { throw new AssertionError(); }
            public static void syncWorker(net.minecraft.world.World world, int frameId) { throw new AssertionError(); }
        }
    ''',
    'dev.froyln.liteoptimizer.render.particles.ParticleQuadWriter': '''
        import net.minecraft.client.renderer.BufferBuilder;
        public class ParticleQuadWriter {
            public static void appendBuffer(BufferBuilder dst, BufferBuilder src) { throw new AssertionError(); }
        }
    ''',
}

HARNESS = r'''
import dev.froyln.liteoptimizer.render.particles.AsyncParticleEngine;
import java.util.*;
import net.minecraft.crash.CrashReport;
import net.minecraft.util.ReportedException;
import net.minecraft.world.World;

public class TickOwnershipCheck {
    private static final Thread CALLER = Thread.currentThread();

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Particle vanilla(World world, int id, boolean rain) {
        Particle particle = rain ? new ParticleRain(world, id + .5, .75, .5)
                : new ParticleSmokeNormal(world, id, .75, .5, 0, 0, 0, 1);
        // Keep the real onUpdate deterministic despite the randomized constructor.
        particle.motionX = particle.motionY = particle.motionZ = 0;
        particle.particleMaxAge = 20;
        particle.canCollide = true;
        return particle;
    }

    private static List<Integer> orderedIds(int count) {
        List<Integer> ids = new ArrayList<>();
        for (int id = 0; id < count; id++) ids.add(id);
        return ids;
    }

    private static void worldOwnership(int count, boolean rain) {
        World world = new World(rain);
        ArrayDeque<Particle> queue = new ArrayDeque<>();
        for (int id = 0; id < count; id++) queue.add(vanilla(world, id, rain));
        List<Particle> original = new ArrayList<>(queue);
        AsyncParticleEngine.tickParticleQueue(queue);
        check(world.writes.size() == count, "expected one immediate tile-entity lookup per particle");
        long offCaller = world.writes.stream().filter(thread -> thread != CALLER).count();
        check(offCaller == 0, "off-caller immediate tile-entity lookups: " + offCaller + "/" + count);
        check(world.updates.equals(orderedIds(count)), "vanilla world accesses out of queue order");
        check(original.equals(new ArrayList<>(queue)), "surviving vanilla queue changed");
    }

    private static class Modded extends Particle {
        private final Runnable tick;
        Modded(World world, Runnable tick) { super(world, 0, 0, 0); this.tick = tick; }
        @Override public void onUpdate() {
            check(Thread.currentThread() == CALLER, "modded update ran off-caller");
            tick.run();
        }
        @Override public int getFXLayer() { return 1; }
        @Override public String toString() { return "modded fixture"; }
    }

    private static void orderAndRemoval() {
        World world = new World(false);
        ArrayDeque<Particle> queue = new ArrayDeque<>();
        Particle dead = new Modded(world, () -> world.updates.add(0));
        dead.setExpired();
        queue.add(dead);
        List<Particle> survivors = new ArrayList<>();
        boolean[] removedBeforeLaterUpdate = {false};
        for (int id = 1; id < 128; id++) {
            Particle particle = id == 64 ? new Modded(world, () -> {
                world.updates.add(64);
                removedBeforeLaterUpdate[0] = !queue.contains(dead);
            }) : vanilla(world, id, false);
            queue.add(particle);
            survivors.add(particle);
        }
        AsyncParticleEngine.tickParticleQueue(queue);
        check(world.updates.equals(orderedIds(128)), "mixed updates out of queue order or repeated");
        check(removedBeforeLaterUpdate[0], "dead particle not removed before a later update");
        check(survivors.equals(new ArrayList<>(queue)), "surviving mixed queue changed");
    }

    private static void crashStopsIteration() {
        World world = new World(false);
        ArrayDeque<Particle> queue = new ArrayDeque<>();
        Particle dead = new Modded(world, () -> world.updates.add(0));
        dead.setExpired();
        queue.add(dead);
        Error cause = new AssertionError("fixture update failure");
        queue.add(new Modded(world, () -> {
            world.updates.add(1);
            cause.fillInStackTrace();
            throw cause;
        }));
        for (int id = 2; id < 128; id++) queue.add(vanilla(world, id, false));
        List<Particle> remaining = new ArrayList<>(queue);
        remaining.remove(0);
        try {
            AsyncParticleEngine.tickParticleQueue(queue);
            throw new AssertionError("expected ReportedException");
        } catch (ReportedException e) {
            CrashReport report = e.getCrashReport();
            check(report.getCrashCause() == cause, "lost original cause");
            check(report.getDescription().equals("Ticking Particle"), "wrong crash description");
            StringBuilder sections = new StringBuilder();
            report.getSectionsInStringBuilder(sections);
            String details = sections.toString();
            check(details.contains("-- Particle being ticked --")
                    && details.contains("\tParticle: modded fixture\n")
                    && details.contains("\tParticle Type: TERRAIN_TEXTURE\n"), "wrong particle crash details");
        }
        check(world.updates.equals(Arrays.asList(0, 1)), "updates after the first error");
        check(remaining.equals(new ArrayList<>(queue)), "wrong queue state after a failed update");
    }

    private static int run(String label, Runnable test) {
        try {
            test.run();
            System.out.println("PASS " + label);
            return 0;
        } catch (AssertionError | RuntimeException failure) {
            System.err.println("FAIL " + label + ": " + failure.getMessage());
            return 1;
        }
    }

    public static void main(String[] args) {
        check("1.8".equals(System.getProperty("java.specification.version")), "requires Java 8");
        check(Runtime.getRuntime().availableProcessors() == 6, "fixture must enable old worker branch");
        int failures = 0;
        failures += run("rain shulker bounds, 127 particles", () -> worldOwnership(127, true));
        failures += run("rain shulker bounds, 128 particles", () -> worldOwnership(128, true));
        failures += run("smoke piston collision, 256 particles", () -> worldOwnership(256, false));
        failures += run("mixed iteration order and dead removal", TickOwnershipCheck::orderAndRemoval);
        failures += run("crash details and first-error abort", TickOwnershipCheck::crashStopsIteration);
        if (failures != 0) System.exit(1);
    }
}
'''


def java_source(root, qualified_name, body):
    package, _, name = qualified_name.rpartition('.')
    path = root / package.replace('.', '/') / (name + '.java')
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(f'package {package};\n{body}', encoding='utf-8')
    return str(path)


def main():
    sys.dont_write_bytecode = True
    dependencies = import_module('check-dependencies')
    java, javac = dependencies.jdk_commands()
    root = Path(__file__).resolve().parents[1]
    cache = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'
    minecraft = cache / 'minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar'
    if not minecraft.is_file():
        raise SystemExit(f'Missing cached Minecraft jar: {minecraft}')
    classpath = os.pathsep.join(map(str, [minecraft, *(dependencies.binary_jar(coordinate) for coordinate in (
        'com.google.guava/guava/21.0',
        'org.apache.logging.log4j/log4j-api/2.8.1',
        'org.apache.logging.log4j/log4j-core/2.8.1',
        'org.lwjgl.lwjgl/lwjgl/2.9.4-nightly-20150209',
    ))]))
    engine = root / 'src/main/java/dev/froyln/liteoptimizer/render/particles/AsyncParticleEngine.java'
    entry = 'net.minecraft.client.particle.TickOwnershipCheck'
    with tempfile.TemporaryDirectory(prefix='lite-particle-tick-') as tmp:
        sources = [java_source(Path(tmp), name, body) for name, body in STUBS.items()]
        sources.append(java_source(Path(tmp), entry, HARNESS))
        compile_result = subprocess.run([javac, '-proc:none', '-classpath', classpath, '-d', tmp,
                                         str(engine), str(engine.with_name('ParticleVisibility.java')),
                                         *sources], cwd=tmp)
        if compile_result.returncode:
            return compile_result.returncode
        log_config = Path(tmp) / 'log4j2.xml'
        log_config.write_text('<Configuration><Loggers><Root level="off"/></Loggers></Configuration>',
                              encoding='utf-8')
        return subprocess.run([java, '-XX:ActiveProcessorCount=6',
                               '-Dlog4j.configurationFile=' + log_config.as_uri(),
                               '-classpath', tmp + os.pathsep + classpath, entry], cwd=tmp).returncode


if __name__ == '__main__':
    raise SystemExit(main())
