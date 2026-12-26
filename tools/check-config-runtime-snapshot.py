#!/usr/bin/env python3
"""Exercise restart-required option edits through the real Config and mixin plugin."""
from importlib import import_module
import json
import os
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MOD = 'dev.froyln.liteoptimizer'
MIXIN = 'org.spongepowered.asm.mixin'
CONFIG_PATH = 'liteconfig/common/liteoptimizer.json'
STUBS = {
    'net.minecraft.launchwrapper.Launch': 'public class Launch { public static java.io.File minecraftHome; }',
    'org.apache.logging.log4j.LogManager': 'public class LogManager { public static Logger getLogger(String name) { return new Logger(); } }',
    'org.apache.logging.log4j.Logger': '''
        public class Logger {
            public void info(String text, Object... args) {}
            public void warn(String text, Object... args) {
                for (Object arg : args) text = text.replaceFirst("\\\\{\\\\}", java.util.regex.Matcher.quoteReplacement(arg.toString()));
                System.err.println(text);
            }
        }
    ''',
    'org.spongepowered.asm.lib.tree.ClassNode': 'public class ClassNode {}',
    f'{MIXIN}.MixinEnvironment': '''
        public class MixinEnvironment {
            public enum Side { CLIENT, SERVER, UNKNOWN }
            public static MixinEnvironment getCurrentEnvironment() { return new MixinEnvironment(); }
            public Side getSide() { return Side.SERVER; }
        }
    ''',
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
    'check.Session': '''
        import java.io.File;
        import java.nio.file.Files;
        import java.util.Arrays;
        import dev.froyln.liteoptimizer.config.*;
        import net.minecraft.launchwrapper.Launch;

        public class Session {
            private static final String ROOT = "dev.froyln.liteoptimizer.mixin.";
            private static final String PARTICLES = ROOT + "render.async_particles.";
            private static final Option ASYNC = Option.ASYNC_PARTICLES;

            private static void require(boolean ok, String message) {
                if (!ok) throw new AssertionError(message);
            }

            private static void late(MixinPlugin plugin, boolean expected, String message) {
                require(plugin.shouldApplyMixin("Particle", PARTICLES + "ParticleFastRenderMixin") == expected, message);
                require(Config.isActive(ASYNC) == expected, "runtime active check disagrees with mixin gate");
            }

            public static void main(String[] args) throws Exception {
                Launch.minecraftHome = new File("game");
                File file = new File(Launch.minecraftHome, "liteconfig/common/liteoptimizer.json");
                MixinPlugin plugin = new MixinPlugin();
                plugin.onLoad(ROOT); // uses public Config.load
                byte[] original = Files.readAllBytes(file.toPath());
                switch (args[0]) {
                    case "enable":
                        require(!Config.isActive(Option.BLOCK_ENTITY_RENDERING), "storage batching must be opt-in");
                        Config.setEnabled(Option.BLOCK_ENTITY_RENDERING, true);
                        require(!Config.isActive(Option.BLOCK_ENTITY_RENDERING), "storage batching changed before restart");
                        require(!Config.isEnabled(ASYNC), "startup request must be off");
                        require(!plugin.shouldApplyMixin("BufferBuilder", PARTICLES + "BufferBuilderAccessor"), "early accessor installed");
                        require(!plugin.shouldApplyMixin("ParticleManager", PARTICLES + "ParticleManagerAsyncMixin"), "early manager mixin installed");
                        Config.setEnabled(ASYNC, true);
                        require(Config.isEnabled(ASYNC), "GUI must see pending enable");
                        require(Arrays.equals(original, Files.readAllBytes(file.toPath())), "edit writes before Apply");
                        Config.save();
                        late(plugin, false, "saving an enable changed a late mixin gate");
                        break;
                    case "disable-pillar":
                        require(plugin.shouldApplyMixin("ModelBox", ROOT + "render.block_entity_rendering.ModelBoxAccessor"), "storage accessor missing after restart");
                        require(Config.isEnabled(ASYNC) && Config.isActive(ASYNC), "restart did not apply saved enable");
                        require(plugin.shouldApplyMixin("BufferBuilder", PARTICLES + "BufferBuilderAccessor"), "restart did not install accessor");
                        Config.setEnabled(Option.RENDER, false);
                        require(!Config.isEnabled(Option.RENDER) && Config.isEnabled(ASYNC), "pillar edit must not overwrite child request");
                        Config.save();
                        late(plugin, true, "saving a disabled pillar changed a late mixin gate");
                        require(Config.isActive(Option.RENDER), "applied pillar changed mid-session");
                        break;
                    case "restart-pillar":
                        require(!Config.isActive(Option.BLOCK_ENTITY_RENDERING), "storage batching ignored render pillar");
                        require(!Config.isEnabled(Option.RENDER) && Config.isEnabled(ASYNC), "restart lost saved pillar/child values");
                        late(plugin, false, "restart ignored disabled pillar");
                        Config.setEnabled(Option.RENDER, true);
                        late(plugin, false, "re-enabling the pillar before a restart changed the gate");
                        require(Arrays.equals(original, Files.readAllBytes(file.toPath())), "unsaved pillar edit changed disk");
                        break;
                    case "disable-option":
                        Option opt = Option.EQUIPMENT_CHANGE_CHECK;
                        require(!Config.isEnabled(opt) && !Config.isActive(opt), "explicit false was not respected");
                        require(Config.isEnabled(Option.WORLD) && Config.isActive(Option.WORLD), "disabling child must not disable pillar");
                        require(!plugin.shouldApplyMixin("EntityEquipment", ROOT + "world.equipment_change_check.EntityLivingBaseMixin"), "disabled option mixin applied");
                        Config.setEnabled(opt, true);
                        require(Config.isEnabled(opt) && !Config.isActive(opt), "re-enabling before restart mutated snapshot");
                        require(!plugin.shouldApplyMixin("EntityEquipment", ROOT + "world.equipment_change_check.EntityLivingBaseMixin"), "re-enabling before restart changed mixin gate");
                        require(Arrays.equals(original, Files.readAllBytes(file.toPath())), "unsaved option edit changed disk");
                        break;
                    default:
                        throw new AssertionError(args[0]);
                }
                System.out.println(args[0] + " OK");
            }
        }
    ''',
}


def main():
    deps = import_module('check-dependencies')
    java, javac = deps.jdk_commands()
    gson = deps.binary_jar('com.google.code.gson/gson/2.8.0')
    with tempfile.TemporaryDirectory(prefix='lite-config-snapshot-') as tmp:
        scratch = Path(tmp)
        sources = [JAVA / (name.replace('.', '/') + '.java') for name in (
            f'{MOD}.config.ConfigFiles', f'{MOD}.config.Config', f'{MOD}.config.MixinPlugin', f'{MOD}.config.Option',
            f'{MOD}.boot.BootScheduler', f'{MOD}.dev.ParityOptions')]
        for name, declaration in STUBS.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
            sources.append(path)
        classes = scratch / 'classes'
        classes.mkdir()
        subprocess.run([javac, '-source', '8', '-target', '8', '-cp', gson, '-d', classes, *sources],
                       cwd=scratch, check=True)
        file = scratch / 'game' / CONFIG_PATH
        file.parent.mkdir(parents=True)
        file.write_text('{"async_particles": false, "block_entity_rendering": false}', encoding='utf-8')
        # A reader holding the original inode must never see an in-place rewrite.
        previous = scratch / 'original.json'
        os.link(file, previous)
        baseline = None
        failures = []
        for case in ('enable', 'disable-pillar', 'restart-pillar', 'disable-option'):
            if case == 'disable-option':
                file.write_text('{"equipment_change_check": false}', encoding='utf-8')
            result = subprocess.run([java, '-cp', os.pathsep.join(map(str, (classes, gson))), 'check.Session', case],
                                    cwd=scratch, capture_output=True, text=True, timeout=20)
            print(f'{case}: exit {result.returncode}; stdout={result.stdout!r}; stderr={result.stderr!r}')
            expected = (0, f'{case} OK\n', '')
            if (result.returncode, result.stdout, result.stderr) != expected:
                failures.append(case)
            assert previous.read_text() == '{"async_particles": false, "block_entity_rendering": false}'
            assert not list(file.parent.glob('.liteoptimizer-*.tmp'))
            values = json.loads(file.read_text(encoding='utf-8'))
            help_entries = values.pop('_help')
            assert set(values) == set(help_entries) and all(type(value) is bool for value in values.values()), case
            schema = (set(values), help_entries)
            if baseline is None:
                baseline = schema
            assert schema == baseline, case
            assert values['async_particles'] is True, case
            assert values['equipment_change_check'] is (case != 'disable-option'), case
            assert values['render'] is (case in ('enable', 'disable-option')), case
        if failures:
            raise SystemExit('Failed checks: ' + ', '.join(failures))
        print('Config runtime snapshot checks passed (4 sessions)')


if __name__ == '__main__':
    main()
