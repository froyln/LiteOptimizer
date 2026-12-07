#!/usr/bin/env python3
"""Run the real benchmark writers in isolated JVMs without starting Minecraft."""
import csv
import io
import json
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
MOD = ROOT / 'src/main/java/dev/froyln/liteoptimizer'
TICK_MIXIN = MOD / 'mixin/dev/bench/MinecraftServerBenchTickMixin.java'
STUBS = {
    'net.minecraft.client.Minecraft': '''
        public final java.io.File gameDir = new java.io.File(System.getProperty("test.gameDir", "."));
        public net.minecraft.client.multiplayer.WorldClient world = new net.minecraft.client.multiplayer.WorldClient();
        public net.minecraft.client.entity.EntityPlayerSP player = new net.minecraft.client.entity.EntityPlayerSP();
        public net.minecraft.server.integrated.IntegratedServer server = new net.minecraft.server.integrated.IntegratedServer();
        public int shutdowns;
        public final Profiler profiler = new Profiler();
        public final Renders renderGlobal = new Renders();
        public int displayWidth, displayHeight;
        public Object getFramebuffer() { return null; }
        public void shutdown() {
            if (System.getProperty("liteoptimizer.bench.quit") == null) throw new AssertionError("Unexpected shutdown");
            shutdowns++;
        }
        public net.minecraft.server.integrated.IntegratedServer getIntegratedServer() { return server; }
        public static class Profiler implements dev.froyln.liteoptimizer.mixin.dev.bench.ProfilerAccessor {
            public boolean profilingEnabled;
            public void clearProfiling() {}
            public java.util.Map<String, Long> liteoptimizer$profilingMap() {
                return java.util.Collections.singletonMap("root", 12345000L);
            }
        }
        public static class Renders implements dev.froyln.liteoptimizer.mixin.dev.bench.RenderGlobalAccessor {
            public String getDebugInfoRenders() { return "test"; }
            public java.util.List<Object> liteoptimizer$renderInfos() { return java.util.Collections.emptyList(); }
        }
    ''',
    'net.minecraft.client.multiplayer.WorldClient': '''
        public long time;
        public long getTotalWorldTime() { return time; }
    ''',
    'net.minecraft.client.entity.EntityPlayerSP': '''
        public int ticksExisted;
        public double rotationYaw, motionX, motionY, motionZ, posX, posY, posZ;
        public final Capabilities capabilities = new Capabilities();
        public static class Capabilities { public boolean allowFlying, isFlying; }
        public void setPosition(double x, double y, double z) {}
    ''',
    'net.minecraft.server.MinecraftServer': '''
        public final long[] tickTimeArray = new long[100];
        private int tick;
        public int getTickCounter() { return tick; }
        public void beginTick() { tick++; }
        public void endTick(long elapsed) throws Exception {
            tickTimeArray[tick % tickTimeArray.length] = elapsed;
            // BENCH_TAIL
        }
        public void completeTick(long elapsed) throws Exception { beginTick(); endTick(elapsed); }
    ''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': '',

    'net.minecraft.util.ScreenShotHelper': 'public static void saveScreenshot(Object dir, String name, int w, int h, Object fbo) {}',
    'net.minecraft.util.math.BlockPos': 'public int getX() { return 0; } public int getY() { return 0; } public int getZ() { return 0; }',
    'net.minecraft.client.renderer.chunk.RenderChunk': '''
        public net.minecraft.util.math.BlockPos getPosition() { throw new AssertionError(); }
        public RenderChunk getCompiledChunk() { throw new AssertionError(); }
        public boolean isLayerEmpty(net.minecraft.util.BlockRenderLayer layer) { throw new AssertionError(); }
    ''',
    'me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer': '''
        public static SodiumWorldRenderer getInstanceNullable() { return null; }
        public java.util.List<String> debugRenderList() { throw new AssertionError(); }
    ''',
    'dev.froyln.liteoptimizer.config.Config': '''
        public static final Log LOG = new Log();
        public static class Log {
            public void info(String text, Object... args) {
                if ((text.startsWith("[LiteOptimizer] bench '") && text.contains(" written to "))
                        || text.startsWith("[LiteOptimizer] profile written to ")) {
                    for (Object arg : args) text = text.replaceFirst("\\\\{\\\\}", java.util.regex.Matcher.quoteReplacement(String.valueOf(arg)));
                    System.out.println(text);
                }
            }
            public void warn(String text, Object... args) { throw new AssertionError(text); }
            public void error(String text, Throwable error) { System.err.println(text); }
        }
    ''',
    'dev.froyln.liteoptimizer.dev.StateCheck': 'public static void runOnce() {}',
}
SOURCES = {
    **{name: f'public class {name.rsplit(".", 1)[-1]} {{ {body} }}' for name, body in STUBS.items()},
    'net.minecraft.util.BlockRenderLayer': 'public enum BlockRenderLayer { SOLID }',
    'net.minecraft.server.integrated.IntegratedServer': 'public class IntegratedServer extends net.minecraft.server.MinecraftServer {}',
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    'org.spongepowered.asm.mixin.Unique': 'public @interface Unique {}',
    'org.spongepowered.asm.mixin.injection.At': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface At { String value(); }
    ''',
    'org.spongepowered.asm.mixin.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String[] method(); At[] at(); int require() default -1; }
    ''',
    'dev.froyln.liteoptimizer.mixin.dev.bench.ProfilerAccessor': 'public interface ProfilerAccessor { java.util.Map<String, Long> liteoptimizer$profilingMap(); }',
    'dev.froyln.liteoptimizer.mixin.dev.bench.RenderGlobalAccessor': 'public interface RenderGlobalAccessor { java.util.List<Object> liteoptimizer$renderInfos(); }',
    'dev.froyln.liteoptimizer.dev.LocaleCheck': '''
        public class LocaleCheck {
            public static void main(String[] args) throws Exception {
                net.minecraft.client.Minecraft mc = new net.minecraft.client.Minecraft();
                mc.server.completeTick(12345000L);
                BenchRecorder.onFrame(mc);
                Thread.sleep(20);
                BenchRecorder.onFrame(mc);
                BootBench.onMainMenuReady(mc);
            }
        }
    ''',
    'dev.froyln.liteoptimizer.dev.LifecycleCheck': '''
        import java.nio.file.*;
        import java.io.IOException;
        import java.util.stream.Stream;
        import net.minecraft.client.Minecraft;
        import net.minecraft.server.integrated.IntegratedServer;

        public class LifecycleCheck {
            private static void require(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }
            private static long openWriters(Path file) throws IOException {
                Path target = file.toRealPath();
                try (Stream<Path> fds = Files.list(Paths.get("/proc/self/fd"))) {
                    return fds.filter(fd -> {
                        try { return Files.readSymbolicLink(fd).equals(target); }
                        catch (IOException closed) { return false; }
                    }).count();
                }
            }
            private static void unload(Minecraft mc) {
                mc.world = null;
                BenchRecorder.onFrame(mc);
            }
            public static void main(String[] args) throws Exception {
                String mode = args[0];
                Minecraft mc = new Minecraft();
                Path bench = Paths.get("bench");
                Path csv = bench.resolve(mode + ".csv");
                Files.createDirectory(bench);
                switch (mode) {
                    case "ticks":
                        BenchRecorder.onFrame(mc);
                        BenchRecorder.onFrame(mc); // no completed tick yet
                        Thread server = new Thread(() -> {
                            try {
                                mc.server.completeTick(1110000L);
                                for (int i = 2; i <= 100; i++) mc.server.completeTick(2220000L);
                                mc.server.beginTick(); // tick 101 reuses tick 1's slot
                            } catch (Exception e) { throw new AssertionError(e); }
                        });
                        server.start();
                        server.join();
                        BenchRecorder.onFrame(mc); // only tick 100 is complete
                        BenchRecorder.onFrame(mc); // do not repeat the sample
                        mc.server.endTick(3330000L);
                        BenchRecorder.onFrame(mc);
                        mc.server = new IntegratedServer();
                        BenchRecorder.onFrame(mc); // do not read the old server's sample
                        mc.server.completeTick(4440000L);
                        mc.world.time = 100; // allow completion after the last sample
                        BenchRecorder.onFrame(mc);
                        break;
                    case "reload":
                        mc.server.completeTick(12345000L);
                        BenchRecorder.onFrame(mc);
                        BenchRecorder.onFrame(mc);
                        unload(mc);
                        require(openWriters(csv) == 0, "unload left CSV open");
                        require(!mc.profiler.profilingEnabled, "unload left profiler enabled");
                        require(Files.readAllLines(csv).size() == 2, "aborted CSV not flushed");
                        require(mc.shutdowns == 0, "unload quit instead of allowing a new recording");
                        mc.world = new net.minecraft.client.multiplayer.WorldClient();
                        mc.server = new IntegratedServer();
                        mc.server.completeTick(5678000L);
                        BenchRecorder.onFrame(mc);
                        require(mc.shutdowns == 0, "run finished before the new world's screenshot");
                        mc.world.time = 100;
                        BenchRecorder.onFrame(mc);
                        BenchRecorder.onFrame(mc);
                        require(openWriters(csv) == 0, "completion left CSV open");
                        require(!mc.profiler.profilingEnabled, "completion left profiler enabled");
                        require(mc.shutdowns == 1, "successful run did not shut down exactly once");
                        break;
                    case "csv-failure":
                        Files.createSymbolicLink(csv, Paths.get("/dev/full"));
                        for (int i = 0; i < 10000; i++) BenchRecorder.onFrame(mc);
                        require(openWriters(csv) == 0, "write failure left CSV open");
                        require(!mc.profiler.profilingEnabled, "write failure left profiler enabled");
                        break;
                    case "profile-failure":
                        Files.createDirectory(bench.resolve(mode + ".profile.txt"));
                        mc.server.completeTick(12345000L);
                        BenchRecorder.onFrame(mc);
                        mc.world.time = 100;
                        BenchRecorder.onFrame(mc);
                        BenchRecorder.onFrame(mc);
                        require(openWriters(csv) == 0, "profile failure left CSV open");
                        require(mc.shutdowns == 1, "profile failure skipped configured shutdown");
                        require(!mc.profiler.profilingEnabled, "profile failure left profiler enabled");
                        break;
                    default: throw new AssertionError(mode);
                }
            }
        }
    ''',
}

bench_sources = [MOD / 'dev/BenchRecorder.java', MOD / 'dev/BootBench.java']
if TICK_MIXIN.is_file():
    # Stand in for Mixin's method merge: call the real registered injection after
    # the stub tick writes its ring slot. The pre-fix tree runs without that hook.
    server = SOURCES['net.minecraft.server.MinecraftServer']
    SOURCES['net.minecraft.server.MinecraftServer'] = server.replace(
        'class MinecraftServer {',
        'class MinecraftServer extends dev.froyln.liteoptimizer.mixin.dev.bench.MinecraftServerBenchTickMixin {',
    ).replace('// BENCH_TAIL', '''
        for (java.lang.reflect.Method method : MinecraftServer.class.getSuperclass().getDeclaredMethods()) {
            org.spongepowered.asm.mixin.injection.Inject injection = method.getAnnotation(org.spongepowered.asm.mixin.injection.Inject.class);
            if (injection != null && java.util.Arrays.asList(injection.method()).contains("tick")) {
                if (!injection.at()[0].value().equals("TAIL")) throw new AssertionError("Benchmark hook is not at tick tail");
                method.setAccessible(true);
                method.invoke(this, new org.spongepowered.asm.mixin.injection.callback.CallbackInfo());
            }
        }
    ''')
    bench_sources.extend([MOD / 'dev/BenchTickSample.java', TICK_MIXIN])

with tempfile.TemporaryDirectory(prefix='benchmark-locale-') as tmp:
    scratch = Path(tmp)
    sources = []
    for name, declaration in SOURCES.items():
        path = scratch / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
        sources.append(path)
    classes = scratch / 'classes'
    classes.mkdir()
    subprocess.run(['javac', '-d', classes, *sources, *bench_sources], check=True)
    failures = []
    for language, country in [('de', 'DE'), ('en', 'US')]:
        run = scratch / country
        game = run / 'game'
        game.mkdir(parents=True)
        result = subprocess.run([
            'java', '-Dtest.gameDir=game', f'-Duser.language={language}', f'-Duser.country={country}',
            '-Dliteoptimizer.bench=locale', '-Dliteoptimizer.bench.warmup=0',
            '-Dliteoptimizer.bench.seconds=0.01', '-Dliteoptimizer.bench.profile=1',
            '-Dliteoptimizer.bootbench=locale', '-cp', classes, 'dev.froyln.liteoptimizer.dev.LocaleCheck',
        ], cwd=run, capture_output=True, text=True)
        bench = game / 'bench'
        expected = (f"[LiteOptimizer] bench 'locale' written to {bench / 'locale.csv'}\n"
                    f"[LiteOptimizer] profile written to {bench / 'locale.profile.txt'}\n")
        if (result.returncode, result.stdout, result.stderr) != (0, expected, ''):
            failures.append(f'{country} (exit {result.returncode}): {result.stdout!r} {result.stderr!r}; expected {expected!r}')
        if (run / 'bench').exists() or {p.name for p in bench.iterdir()} != {
                'locale.csv', 'locale.profile.txt', 'locale.chunks.txt', 'boot-locale.txt'}:
            failures.append(f'{country}: benchmark artifacts did not stay under gameDir')
            continue
        assert (bench / 'locale.chunks.txt').read_text() == ''
        csv_text = (bench / 'locale.csv').read_text()
        rows = list(csv.reader(io.StringIO(csv_text)))
        profile = (bench / 'locale.profile.txt').read_text()
        boot = (bench / 'boot-locale.txt').read_text()
        if not (len(rows) == 2 and rows[0] == ['frame_ns', 'mspt_ms'] and len(rows[1]) == 2
                and re.fullmatch(r'[0-9]+', rows[1][0]) and rows[1][1] == '12.345'):
            failures.append(f'{country} CSV: {csv_text!r}')
        if profile != ('# locale: 1 frames, 12.345 ms/frame in profiled sections; ms/frame  %root  section\n'
                       '# renders: test\n  12.345 100.00  root\n'):
            failures.append(f'{country} profile: {profile!r}')
        if not re.fullmatch(r'label=locale wall_ms=[0-9]+ init_ms=-1 cpu_ms=-?[0-9]+ '
                            r'avg_cores=-?[0-9]+\.[0-9]{2} cpu_pct=-?[0-9]+\.[0-9] cpus=[0-9]+\n', boot):
            failures.append(f'{country} boot report: {boot!r}')
    for mode, seconds, quit_after, mspt, stderr in [
        ('ticks', '0', False, ['', '2.220', '', '3.330', '', '4.440'], ''),
        ('reload', '0', True, ['5.678'], ''),
        ('csv-failure', '3600', False, None, '[LiteOptimizer] bench failed\n'),
        ('profile-failure', '0', True, ['12.345'], '[LiteOptimizer] bench failed\n'),
    ]:
        run = scratch / mode
        run.mkdir()
        result = subprocess.run([
            'java', f'-Dtest.gameDir={run}', f'-Dliteoptimizer.bench={mode}', '-Dliteoptimizer.bench.warmup=0',
            f'-Dliteoptimizer.bench.seconds={seconds}', '-Dliteoptimizer.bench.profile=1',
            *(['-Dliteoptimizer.bench.quit'] if quit_after else []),
            *([f'-Dliteoptimizer.screenshot={mode}'] if mode != 'csv-failure' else []),
            '-cp', classes, 'dev.froyln.liteoptimizer.dev.LifecycleCheck', mode,
        ], cwd=run, capture_output=True, text=True)
        bench = run / 'bench'
        expected = ''
        if mode != 'csv-failure':
            expected += f"[LiteOptimizer] bench '{mode}' written to {bench / (mode + '.csv')}\n"
        if mode in ('ticks', 'reload'):
            expected += f"[LiteOptimizer] profile written to {bench / (mode + '.profile.txt')}\n"
        if (result.returncode, result.stdout, result.stderr) != (0, expected, stderr):
            failures.append(f'{mode} (exit {result.returncode}): {result.stdout!r} {result.stderr!r}; expected {expected!r} {stderr!r}')
        if mspt is not None:
            csv_text = (run / f'bench/{mode}.csv').read_text()
            expected = r'frame_ns,mspt_ms\n' + ''.join(r'[0-9]+,' + re.escape(value) + '\n' for value in mspt)
            if not re.fullmatch(expected, csv_text):
                failures.append(f'{mode} CSV: {csv_text!r}')
        if mode == 'reload':
            path = run / 'bench/reload.profile.txt'
            profile = path.read_text() if path.exists() else None
            if profile != ('# reload: 1 frames, 12.345 ms/frame in profiled sections; ms/frame  %root  section\n'
                           '# renders: test\n  12.345 100.00  root\n'):
                failures.append(f'reload profile: {profile!r}')
    if failures:
        raise AssertionError('\n' + '\n'.join(failures))
    mixins = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
    assert 'dev.bench.MinecraftServerBenchTickMixin' in mixins['client']
    assert 'dev.bench.MinecraftServerBenchTickMixin' not in mixins['mixins']
print('Benchmark locale and lifecycle checks passed (2 locales, 4 lifecycle cases)')
