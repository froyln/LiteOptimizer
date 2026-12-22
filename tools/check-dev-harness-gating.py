#!/usr/bin/env python3
"""Check the registered dev hooks and run.properties under isolated Java 8 JVMs."""
import json
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MOD = 'dev.froyln.liteoptimizer'
MIXINS = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
MENU = next(name for name in MIXINS['client'] if name.endswith('.GuiMainMenuMixin'))
STUBS = {
    f'{MOD}.boot.BootScheduler': 'public static void enterBootPriority() {}',
    f'{MOD}.config.Config': '''
        public static final Log LOG = new Log();
        public static void load(java.io.File file) {}
        public static boolean isActive(Option option) { return false; }
        public static class Log {
            public void info(String text, Object... args) {
                if (text.startsWith("[LiteOptimizer] statecheck:")) {
                    for (Object arg : args) if (!Integer.valueOf(0).equals(arg)) throw new AssertionError(arg);
                    System.out.println("statecheck: 0 states, 0 lookups, 0 failures");
                } else if (text.endsWith("settings loaded from game directory")) {
                    if (args.length != 0) throw new AssertionError(text);
                    System.out.println(text);
                }
            }
            public void warn(String text, Object... args) { throw new AssertionError(text); }
            public void error(String text, Object... args) { throw new AssertionError(text); }
        }
    ''',
    f'{MOD}.config.Option': '''
        public static final Option SMOOTH_BOOT_THREADS = new Option();
        public Option pillar;
        public static Option byKey(String key) { throw new AssertionError(key); }
    ''',
    f'{MOD}.dev.BenchRecorder': '''
        public static int starts, ends;
        public static final boolean SCREENSHOT = System.getProperty("liteoptimizer.screenshot") != null;
        public static void onFrame(net.minecraft.client.Minecraft mc) { starts++; }
        public static void afterFrame(net.minecraft.client.Minecraft mc) { ends++; }
    ''',
    'net.minecraft.launchwrapper.Launch': 'public static java.io.File minecraftHome = new java.io.File("game");',
    'net.minecraft.client.gui.GuiScreen': 'protected net.minecraft.client.Minecraft mc;',
    'net.minecraft.client.gui.GuiMainMenu': '',
    'net.minecraft.client.Minecraft': f'''
        public final java.io.File gameDir = net.minecraft.launchwrapper.Launch.minecraftHome;
        public Object world, player;
        public int launches;
        public String save;
        public Saves getSaveLoader() {{ return new Saves(); }}
        public void launchIntegratedServer(String save, String name, Object settings) {{
            if (!save.equals(name) || settings != null) throw new AssertionError();
            this.save = save;
            launches++;
        }}
        public static class Saves {{
            public net.minecraft.world.storage.ISaveHandler getSaveLoader(String name, boolean storePlayers) {{
                if (storePlayers) throw new AssertionError();
                return () -> new Object();
            }}
        }}
    ''',
    'net.minecraft.block.Block': '''
        public static final java.util.List<Block> REGISTRY = java.util.Collections.emptyList();
        public StateContainer getBlockState() { throw new AssertionError(); }
        public static class StateContainer {
            public java.util.List<net.minecraft.block.state.IBlockState> getValidStates() { throw new AssertionError(); }
        }
    ''',
    'org.spongepowered.asm.lib.tree.ClassNode': '',
    'org.spongepowered.asm.mixin.MixinEnvironment': '''
        public enum Side { CLIENT, SERVER, UNKNOWN }
        public static MixinEnvironment getCurrentEnvironment() { throw new AssertionError("smooth boot is disabled"); }
        public Side getSide() { throw new AssertionError("smooth boot is disabled"); }
    ''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': '',
}
SOURCES = {
    **{name: f'public class {name.rsplit(".", 1)[-1]} {{ {body} }}' for name, body in STUBS.items()},
    'net.minecraft.world.storage.ISaveHandler': 'public interface ISaveHandler { Object loadWorldInfo(); }',
    'net.minecraft.block.properties.IProperty': '''
        public interface IProperty<T extends Comparable<T>> {
            java.util.Collection<T> getAllowedValues();
            String getName();
        }
    ''',
    'net.minecraft.block.state.IBlockState': '''
        import net.minecraft.block.properties.IProperty;
        public interface IBlockState {
            java.util.Collection<IProperty<?>> getPropertyKeys();
            <T extends Comparable<T>> IBlockState withProperty(IProperty<T> p, T value);
            <T extends Comparable<T>> T getValue(IProperty<T> p);
            net.minecraft.block.Block getBlock();
        }
    ''',
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    'org.spongepowered.asm.mixin.Unique': 'public @interface Unique {}',
    'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); String target() default ""; }',
    'org.spongepowered.asm.mixin.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String method(); At at(); }
    ''',
    'org.spongepowered.asm.mixin.injection.ModifyArg': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface ModifyArg { String method(); At at(); int index(); }
    ''',
    'org.spongepowered.asm.mixin.extensibility.IMixinInfo': 'public interface IMixinInfo {}',
    'org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin': '''
        import java.util.*;
        import org.spongepowered.asm.lib.tree.ClassNode;
        public interface IMixinConfigPlugin {
            void onLoad(String pkg);
            String getRefMapperConfig();
            boolean shouldApplyMixin(String target, String mixin);
            void acceptTargets(Set<String> mine, Set<String> others);
            List<String> getMixins();
            void preApply(String target, ClassNode node, String mixin, IMixinInfo info);
            void postApply(String target, ClassNode node, String mixin, IMixinInfo info);
        }
    ''',
    f'{MOD}.dev.HarnessCheck': '''
        import java.lang.reflect.Method;
        import java.util.*;
        import net.minecraft.client.Minecraft;
        import org.spongepowered.asm.mixin.injection.Inject;
        import org.spongepowered.asm.mixin.injection.ModifyArg;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
        import dev.froyln.liteoptimizer.config.MixinPlugin;
        import dev.froyln.liteoptimizer.mixin.dev.bench.MinecraftLoopMixin;

        public class HarnessCheck {
            private static final String ROOT = "dev.froyln.liteoptimizer.mixin.";
            private static final String MENU = "MENU_PATH";
            private static final String LOOP = "dev.bench.MinecraftLoopMixin";
            static class Client extends MinecraftLoopMixin { }
            static class Menu extends MENU_CLASS {
                Menu(Minecraft minecraft) { this.mc = minecraft; }
            }
            static void inject(Object target, String hook, String at) throws Exception {
                for (Method method : target.getClass().getSuperclass().getDeclaredMethods()) {
                    Inject i = method.getAnnotation(Inject.class);
                    if (i != null && i.method().equals(hook) && i.at().value().equals(at)) {
                        method.setAccessible(true);
                        method.invoke(target, new CallbackInfo());
                    }
                }
            }
            static void require(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }
            public static void main(String[] args) throws Exception {
                MixinPlugin plugin = new MixinPlugin();
                plugin.onLoad(ROOT);
                for (String setting : new String[] {"bench", "parity", "parity.world", "nopause"}) {
                    System.out.println(setting + "=" + System.getProperty("liteoptimizer." + setting));
                }
                Set<String> enabled = new TreeSet<>();
                for (int i = 1; i < args.length; i++) {
                    if (plugin.shouldApplyMixin("stub target", ROOT + args[i])) enabled.add(args[i]);
                }
                System.out.println("enabled=" + String.join(",", enabled));
                Minecraft mc = new Minecraft();
                if (enabled.contains(MENU)) {
                    Menu menu = new Menu(mc);
                    inject(menu, "updateScreen", "RETURN");
                    inject(menu, "updateScreen", "RETURN");
                }
                System.out.println("launches=" + mc.launches + ":" + mc.save);
                if (enabled.contains(LOOP)) {
                    Client client = new Client();
                    inject(client, "runGameLoop", "HEAD");
                    System.out.println("world ready");
                    client.world = client.player = new Object();
                    inject(client, "runGameLoop", "HEAD");
                    inject(client, "runGameLoop", "HEAD");
                    inject(client, "runGameLoop", "RETURN");
                    for (Method method : MinecraftLoopMixin.class.getDeclaredMethods()) {
                        if (!method.isAnnotationPresent(ModifyArg.class)) continue;
                        method.setAccessible(true);
                        float expected = System.getProperty("liteoptimizer.bench") != null
                                && System.getProperty("liteoptimizer.screenshot") != null ? 0F : 0.5F;
                        require(((Float) method.invoke(client, 0.5F)) == expected, "wrong screenshot partial ticks");
                    }
                }
                System.out.println("frames=" + BenchRecorder.starts + ":" + BenchRecorder.ends);
            }
        }
    '''.replace('MENU_PATH', MENU).replace('MENU_CLASS', f'{MOD}.mixin.{MENU}'),
}

# All dev registrations, so accidental parity/bench mixin activation is observable.
DEV = sorted(name for group in ('client', 'mixins', 'server') for name in MIXINS.get(group, [])
             if name.startswith('dev.'))
PARITY = {name for name in DEV if name.startswith('dev.parity.') and name != MENU}
BENCH = {name for name in DEV if name.startswith('dev.bench.')}
assert MENU not in MIXINS['mixins'] and MENU not in MIXINS.get('server', [])
assert {'dev.parity.PlayerChunkMapMixin', 'dev.parity.EntityPlayerStrictMathMixin',
        'dev.parity.MinecraftServerTickMixin'} <= PARITY
LOOP = 'dev.bench.MinecraftLoopMixin'
FULL = 'liteoptimizer.parity=17\nliteoptimizer.parity.world=save\nliteoptimizer.parity.ticks=2\nliteoptimizer.parity.label=off\n'

with tempfile.TemporaryDirectory(prefix='dev-harness-') as tmp:
    scratch = Path(tmp)
    sources = [JAVA / (name.replace('.', '/') + '.java') for name in (
        f'{MOD}.config.MixinPlugin', f'{MOD}.dev.ParityOptions', f'{MOD}.dev.StateCheck', f'{MOD}.mixin.{MENU}')]
    # Mixin normally merges MinecraftLoopMixin into Minecraft; inherit from the stub target
    # for this headless test so its existing (Minecraft)(Object)this casts remain executable.
    loop = scratch / 'MinecraftLoopMixin.java'
    loop.write_text((JAVA / f'{MOD.replace(".", "/")}/mixin/dev/bench/MinecraftLoopMixin.java').read_text()
                    .replace('class MinecraftLoopMixin {', 'class MinecraftLoopMixin extends Minecraft {'))
    sources.append(loop)
    for name, declaration in SOURCES.items():
        path = scratch / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
        sources.append(path)
    classes = scratch / 'classes'
    classes.mkdir()
    subprocess.run(['javac', '-d', classes, *sources], cwd=scratch, check=True)
    cases = [
        ('bench-and-world', ['bench=test', 'parity.world=save', 'screenshot=shot'], '',
         ('test', None, 'save', None), BENCH | {MENU}, True, False, None),
        ('world-only', ['parity.world=save'], '', (None, None, 'save', None), {MENU}, True, False, None),
        ('bench-and-disabled-statecheck', ['bench=test', 'dev.statecheck=false'], '',
         ('test', None, None, None), BENCH, False, False, None),
        ('bench-file', ['bench=jvm', 'screenshot=shot'], 'liteoptimizer.bench=file\nliteoptimizer.parity.world=save\n',
         ('file', None, 'save', None), BENCH | {MENU}, True, False, 'harness'),
        ('bench-only-file', ['screenshot=shot'], 'liteoptimizer.bench=file\n',
         ('file', None, None, None), BENCH, False, False, 'harness'),
        ('world-only-file', [], 'liteoptimizer.parity.world=save\n',
         (None, None, 'save', None), {MENU}, True, False, 'harness'),
        ('bench-world-file-with-jvm-parity', ['parity=99'], 'liteoptimizer.bench=file\nliteoptimizer.parity.world=save\n',
         ('file', '99', 'save', None), BENCH | PARITY | {MENU}, True, False, 'harness'),
        ('parity-file', ['parity=99'], FULL, (None, '17', 'save', '1'),
         PARITY | {MENU, 'dev.nopause.MinecraftNoPauseMixin'}, True, False, 'parity'),
        ('mixed-file', ['bench=jvm'], FULL + 'liteoptimizer.bench=file\n', ('file', '17', 'save', '1'),
         BENCH | PARITY | {MENU, 'dev.nopause.MinecraftNoPauseMixin'}, True, False, 'parity'),
        ('parity-without-world', ['parity=99'], '', (None, '99', None, None), PARITY, False, False, None),
        ('unsafe-file', ['bench=jvm', 'screenshot=shot'], 'liteoptimizer.bench=file\nliteoptimizer.parity.world=../outside\n',
         ('jvm', None, None, None), BENCH, False, False, None),
        ('invalid-parity', [], FULL.replace('ticks=2', 'ticks=0') + 'liteoptimizer.bench=file\n',
         (None, None, None, None), set(), False, False, None),
        ('disabled', [], '', (None, None, None, None), set(), False, False, None),
    ]
    for value in ('', '=1', '=true', '=false'):
        active = value != '=false'
        cases.append(('statecheck' + value, ['dev.statecheck' + value, 'screenshot=orphan'], '',
                      (None, None, None, None), {LOOP} if active else set(), False, active, None))
    cases.append(('bench-and-statecheck', ['bench=test', 'screenshot=shot', 'dev.statecheck=1'], '',
                  ('test', None, None, None), BENCH, False, True, None))
    failures = []
    for name, flags, options, values, mixins, launches, statecheck, file_mode in cases:
        work = scratch / name
        save = work / 'game/saves/save'
        save.mkdir(parents=True)
        (save / 'level.dat').touch()
        options_file = work / 'game/parity/run.properties'
        if options:
            options_file.parent.mkdir()
            options_file.write_text(options)
        result = subprocess.run(['java', *[f'-Dliteoptimizer.{flag}' for flag in flags], '-cp', classes,
                                 f'{MOD}.dev.HarnessCheck', name, *DEV], cwd=work, capture_output=True, text=True)
        expected = f'[LiteOptimizer] {file_mode} settings loaded from game directory\n' if file_mode else ''
        expected += ''.join(f'{key}={value if value is not None else "null"}\n' for key, value in
                            zip(('bench', 'parity', 'parity.world', 'nopause'), values))
        assert (options_file.read_text() if options_file.exists() else '') == options, name
        expected += 'enabled=' + ','.join(sorted(mixins)) + '\n'
        expected += 'launches=1:save\n' if launches else 'launches=0:null\n'
        if LOOP in mixins:
            expected += 'world ready\n'
        if statecheck:
            expected += 'statecheck: 0 states, 0 lookups, 0 failures\n'
        expected += 'frames=3:1\n' if values[0] is not None else 'frames=0:0\n'
        if (result.returncode, result.stdout, result.stderr) != (0, expected, ''):
            failures.append(f'{name}: exit {result.returncode}, stdout={result.stdout!r}, stderr={result.stderr!r}; expected {expected!r}')
        assert not (work / 'bench').exists() and not (work / 'parity').exists(), name
    if failures:
        raise AssertionError('\n'.join(failures))
print(f'Dev harness gating checks passed ({len(cases)} cases)')
