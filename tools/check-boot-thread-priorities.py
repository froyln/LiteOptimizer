#!/usr/bin/env python3
"""Run the #40 startup hooks and real paulscode workers headlessly (no OpenAL)."""
from importlib import import_module
import json
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MOD = 'dev.froyln.liteoptimizer'
HOOKS = f'{MOD}.mixin.boot.smooth_boot_threads'
MIXIN = 'org.spongepowered.asm.mixin'
CALLBACK = f'{MIXIN}.injection.callback.CallbackInfo'
INIT = 'MinecraftInitPriorityMixin'
SOUND = 'SoundManagerThreadMixin'

COMMON = {
    'net.minecraft.launchwrapper.Launch': 'public class Launch { public static java.io.File minecraftHome; }',
    f'{MOD}.config.Config': '''
        public class Config {
            public static final Log LOG = new Log();
            private static boolean loaded;
            public static void load(java.io.File file) {
                if (!file.equals(new java.io.File("game/liteconfig/common/liteoptimizer.json"))) {
                    throw new AssertionError(file);
                }
                loaded = true;
            }
            public static boolean isActive(Option option) {
                if (!loaded || option != Option.SMOOTH_BOOT_THREADS) throw new AssertionError(option);
                return Boolean.getBoolean("smooth");
            }
            public static class Log {
                public void info(String text, Object... args) { throw new AssertionError(text); }
                public void warn(String text, Object... args) { throw new AssertionError(text); }
            }
        }
    ''',
    f'{MOD}.config.Option': '''
        public class Option {
            public static final Option SMOOTH_BOOT_THREADS = new Option();
            public Option pillar;
            public static Option byKey(String key) { throw new AssertionError(key); }
        }
    ''',
    f'{MIXIN}.MixinEnvironment': '''
        public class MixinEnvironment {
            public enum Side { CLIENT, SERVER, UNKNOWN }
            public static MixinEnvironment getCurrentEnvironment() { return new MixinEnvironment(); }
            public Side getSide() { return Side.valueOf(System.getProperty("side")); }
        }
    ''',
    'org.spongepowered.asm.lib.tree.ClassNode': 'public class ClassNode {}',
    f'{MIXIN}.extensibility.IMixinInfo': 'public interface IMixinInfo {}',
    f'{MIXIN}.extensibility.IMixinConfigPlugin': '''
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
    'check.Startup': '''
        import java.io.File;
        import java.util.concurrent.FutureTask;
        import net.minecraft.launchwrapper.Launch;
        import dev.froyln.liteoptimizer.boot.BootScheduler;
        import dev.froyln.liteoptimizer.config.MixinPlugin;

        public class Startup {
            static final int ORIGINAL = Thread.NORM_PRIORITY + 1;
            static int priority() { return Thread.currentThread().getPriority(); }
            static void start() {
                Thread.currentThread().setPriority(ORIGINAL);
                Launch.minecraftHome = new File("game");
                new MixinPlugin().onLoad("dev.froyln.liteoptimizer.mixin");
            }
            public static void main(String[] args) throws Exception {
                try {
                    Class.forName("net.minecraft.client.Minecraft");
                    throw new AssertionError("client class on common classpath");
                } catch (ClassNotFoundException expected) { }
                try {
                    start();
                    FutureTask<Integer> child = new FutureTask<>(Startup::priority);
                    new Thread(child, "Server thread").start();
                    System.out.println("startup=" + priority() + ", child=" + child.get());
                    BootScheduler.exitBootPriority();
                    System.out.println("after exit=" + priority());
                } finally {
                    Thread.currentThread().setPriority(Thread.NORM_PRIORITY);
                }
            }
        }
    ''',
}

CLIENT = {
    'net.minecraft.client.Minecraft': 'public class Minecraft {}',
    'net.minecraft.client.audio.SoundManager': 'public class SoundManager {}',
    f'{MIXIN}.Mixin': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Mixin { Class<?>[] value(); int priority() default 1000; }
    ''',
    f'{MIXIN}.injection.At': 'public @interface At { String value(); String target() default ""; }',
    f'{MIXIN}.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String method(); At at(); }
    ''',
    f'{MIXIN}.injection.Redirect': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Redirect { String method(); At at(); }
    ''',
    CALLBACK: 'public class CallbackInfo {}',
    'check.ClientStartup': '''
        import java.lang.reflect.Field;
        import java.lang.reflect.Method;
        import java.util.concurrent.FutureTask;
        import org.spongepowered.asm.mixin.Mixin;
        import org.spongepowered.asm.mixin.injection.Inject;
        import org.spongepowered.asm.mixin.injection.Redirect;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
        import paulscode.sound.*;
        import dev.froyln.liteoptimizer.mixin.boot.smooth_boot_threads.*;

        public class ClientStartup extends Startup {
            static void inject(Object mixin, String point) throws Exception {
                for (Method method : MinecraftInitPriorityMixin.class.getDeclaredMethods()) {
                    Inject hook = method.getAnnotation(Inject.class);
                    if (hook != null && hook.method().equals("init") && hook.at().value().equals(point)) {
                        method.setAccessible(true);
                        method.invoke(mixin, new CallbackInfo());
                        return;
                    }
                }
                throw new AssertionError("missing init hook at " + point);
            }
            static Object field(Class<?> type, Object object, String name) throws Exception {
                Field field = type.getDeclaredField(name);
                field.setAccessible(true);
                return field.get(object);
            }
            static String priorities() throws Exception {
                SoundSystem sound = new SoundSystem(Library.class);
                try {
                    Thread command = (Thread) field(SoundSystem.class, sound, "commandThread");
                    Thread stream = (Thread) field(Library.class,
                            field(SoundSystem.class, sound, "soundLibrary"), "streamThread");
                    if (!command.isAlive() || !stream.isAlive()) throw new AssertionError("audio worker not running");
                    return "loader=" + priority() + ", command=" + command.getPriority()
                            + ", stream=" + stream.getPriority();
                } finally {
                    sound.cleanup();
                }
            }
            static void loadSound(String phase) throws Exception {
                FutureTask<String> child = new FutureTask<>(ClientStartup::priorities);
                Thread loader = new Thread(child, "Sound Library Loader");
                for (Method method : SoundManagerThreadMixin.class.getDeclaredMethods()) {
                    Redirect hook = method.getAnnotation(Redirect.class);
                    if (hook != null && hook.method().equals("loadSoundSystem") && hook.at().value().equals("INVOKE")
                            && hook.at().target().equals("Ljava/lang/Thread;start()V")) {
                        method.setAccessible(true);
                        method.invoke(new SoundManagerThreadMixin() {}, loader);
                        System.out.println(phase + ": " + child.get() + ", caller=" + priority());
                        return;
                    }
                }
                throw new AssertionError("missing sound loader start redirect");
            }
            public static void main(String[] args) throws Exception {
                SoundSystemConfig.setLogger(new SoundSystemLogger() {
                    @Override public void message(String msg, int indent) { }
                    @Override public void importantMessage(String msg, int indent) { }
                });
                try {
                    start();
                    System.out.println("client plugin=" + priority());
                    if (MinecraftInitPriorityMixin.class.getAnnotation(Mixin.class).priority() != 1100) {
                        throw new AssertionError("init hook ordering changed");
                    }
                    Object mixin = new MinecraftInitPriorityMixin() {};
                    inject(mixin, "HEAD");
                    System.out.println("client init=" + priority());
                    loadSound("boot audio");
                    inject(mixin, "RETURN");
                    System.out.println("client restored=" + priority());
                    loadSound("reload audio");
                } finally {
                    Thread.currentThread().setPriority(Thread.NORM_PRIORITY);
                }
            }
        }
    ''',
}


def compile_java(javac, scratch, classes, stubs, sources, classpath):
    paths = [JAVA / (name.replace('.', '/') + '.java') for name in sources]
    for name, declaration in stubs.items():
        package, simple = name.rsplit('.', 1)
        path = scratch / package.replace('.', '/') / (simple + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'package {package};\n{declaration}\n', encoding='utf-8')
        paths.append(path)
    classes.mkdir()
    subprocess.run([javac, '-cp', classpath, '-d', classes, *paths], cwd=scratch, check=True)


def main():
    deps = import_module('check-dependencies')
    java, javac = deps.jdk_commands()
    sound_jar = deps.binary_jar('com.paulscode/soundsystem/20120107')
    registry = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
    for name in (INIT, SOUND):
        assert f'boot.smooth_boot_threads.{name}' in registry['client'], name
        assert not any(f'boot.smooth_boot_threads.{name}' in registry.get(side, [])
                       for side in ('mixins', 'server')), name
    with tempfile.TemporaryDirectory(prefix='lite-boot-priorities-') as tmp:
        scratch = Path(tmp)
        common = scratch / 'common'
        client = scratch / 'client'
        compile_java(javac, scratch, common, COMMON,
                     [f'{MOD}.boot.BootScheduler', f'{MOD}.config.MixinPlugin', f'{MOD}.dev.ParityOptions'], '.')
        compile_java(javac, scratch, client, CLIENT, [f'{HOOKS}.{INIT}', f'{HOOKS}.{SOUND}'],
                     f'{common}:{sound_jar}')
        unaffected = 'startup=6, child=6\nafter exit=6\n'
        cases = [
            ('dedicated', 'SERVER', True, common, 'Startup', unaffected),
            ('unknown', 'UNKNOWN', True, common, 'Startup', unaffected),
            ('disabled', 'CLIENT', False, common, 'Startup', unaffected),
            ('client', 'CLIENT', True, f'{common}:{client}:{sound_jar}', 'ClientStartup',
             'client plugin=2\nclient init=2\nboot audio: loader=5, command=5, stream=5, caller=2\n'
             'client restored=6\nreload audio: loader=5, command=5, stream=5, caller=6\n'),
        ]
        failures = []
        for name, side, enabled, classpath, entrypoint, expected in cases:
            result = subprocess.run(
                [java, '-ea', f'-Dside={side}', f'-Dsmooth={str(enabled).lower()}', '-cp', classpath,
                 f'check.{entrypoint}'], cwd=scratch, capture_output=True, text=True, timeout=20,
            )
            print(f'{name}: exit {result.returncode}; stdout={result.stdout!r}; stderr={result.stderr!r}')
            if (result.returncode, result.stdout, result.stderr) != (0, expected, ''):
                failures.append(f'{name}: expected exit 0, stdout={expected!r}, stderr empty')
        if failures:
            raise SystemExit('\n'.join(failures))
        print(f'Boot thread priority checks passed ({len(cases)} cases)')


if __name__ == '__main__':
    main()
