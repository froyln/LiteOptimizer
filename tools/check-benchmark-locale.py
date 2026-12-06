#!/usr/bin/env python3
"""Run the real benchmark writers in isolated JVMs without starting Minecraft."""
import csv
import io
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
MOD = ROOT / 'src/main/java/dev/froyln/liteoptimizer'
STUBS = {
    'net.minecraft.client.Minecraft': '''
        public final java.io.File gameDir = new java.io.File(".");
        public final World world = new World();
        public final net.minecraft.client.entity.EntityPlayerSP player = new net.minecraft.client.entity.EntityPlayerSP();
        public final Profiler profiler = new Profiler();
        public final Renders renderGlobal = new Renders();
        public int displayWidth, displayHeight;
        public Object getFramebuffer() { return null; }
        public void shutdown() { throw new AssertionError("Unexpected shutdown"); }
        public net.minecraft.server.integrated.IntegratedServer getIntegratedServer() {
            return new net.minecraft.server.integrated.IntegratedServer();
        }
        public static class World { public long getTotalWorldTime() { return 0; } }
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
    'net.minecraft.client.entity.EntityPlayerSP': '''
        public int ticksExisted;
        public double rotationYaw, motionX, motionY, motionZ, posX, posY, posZ;
        public final Capabilities capabilities = new Capabilities();
        public static class Capabilities { public boolean allowFlying, isFlying; }
        public void setPosition(double x, double y, double z) {}
    ''',
    'net.minecraft.server.integrated.IntegratedServer': '''
        public final long[] tickTimeArray = {12345000L};
        public int getTickCounter() { return 1; }
    ''',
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
            public void info(String text, Object... args) {}
            public void warn(String text, Object... args) { throw new AssertionError(text); }
            public void error(String text, Throwable error) { throw new AssertionError(text, error); }
        }
    ''',
    'dev.froyln.liteoptimizer.dev.StateCheck': 'public static void runOnce() {}',
}
SOURCES = {
    **{name: f'public class {name.rsplit(".", 1)[-1]} {{ {body} }}' for name, body in STUBS.items()},
    'net.minecraft.util.BlockRenderLayer': 'public enum BlockRenderLayer { SOLID }',
    'dev.froyln.liteoptimizer.mixin.dev.bench.ProfilerAccessor': 'public interface ProfilerAccessor { java.util.Map<String, Long> liteoptimizer$profilingMap(); }',
    'dev.froyln.liteoptimizer.mixin.dev.bench.RenderGlobalAccessor': 'public interface RenderGlobalAccessor { java.util.List<Object> liteoptimizer$renderInfos(); }',
    'dev.froyln.liteoptimizer.dev.LocaleCheck': '''
        public class LocaleCheck {
            public static void main(String[] args) throws Exception {
                net.minecraft.client.Minecraft mc = new net.minecraft.client.Minecraft();
                BenchRecorder.onFrame(mc);
                Thread.sleep(20);
                BenchRecorder.onFrame(mc);
                BootBench.onMainMenuReady(mc);
            }
        }
    ''',
}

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
    subprocess.run(['javac', '-d', classes, *sources, MOD / 'dev/BenchRecorder.java', MOD / 'dev/BootBench.java'], check=True)
    failures = []
    for language, country in [('de', 'DE'), ('en', 'US')]:
        run = scratch / country
        run.mkdir()
        result = subprocess.run([
            'java', f'-Duser.language={language}', f'-Duser.country={country}',
            '-Dliteoptimizer.bench=locale', '-Dliteoptimizer.bench.warmup=0',
            '-Dliteoptimizer.bench.seconds=0.01', '-Dliteoptimizer.bench.profile=1',
            '-Dliteoptimizer.bootbench=locale', '-cp', classes, 'dev.froyln.liteoptimizer.dev.LocaleCheck',
        ], cwd=run, capture_output=True, text=True)
        assert (result.returncode, result.stdout, result.stderr) == (0, '', ''), result
        csv_text = (run / 'bench/locale.csv').read_text()
        rows = list(csv.reader(io.StringIO(csv_text)))
        profile = (run / 'bench/locale.profile.txt').read_text()
        boot = (run / 'bench/boot-locale.txt').read_text()
        if not (len(rows) == 2 and rows[0] == ['frame_ns', 'mspt_ms'] and len(rows[1]) == 2
                and re.fullmatch(r'[0-9]+', rows[1][0]) and rows[1][1] == '12.345'):
            failures.append(f'{country} CSV: {csv_text!r}')
        if profile != ('# locale: 1 frames, 12.345 ms/frame in profiled sections; ms/frame  %root  section\n'
                       '# renders: test\n  12.345 100.00  root\n'):
            failures.append(f'{country} profile: {profile!r}')
        if not re.fullmatch(r'label=locale wall_ms=[0-9]+ init_ms=-1 cpu_ms=-?[0-9]+ '
                            r'avg_cores=-?[0-9]+\.[0-9]{2} cpu_pct=-?[0-9]+\.[0-9] cpus=[0-9]+\n', boot):
            failures.append(f'{country} boot report: {boot!r}')
    if failures:
        raise AssertionError('\n' + '\n'.join(failures))
print('Benchmark locale check passed')
