#!/usr/bin/env python3
"""Check 1.12.2 loadWorld bytecode and run the cleanup hooks headlessly (no Mixin launch).

Use JAVA_HOME for the JDK and GRADLE_USER_HOME for the existing ForgeGradle cache.
No artifacts are downloaded; the vanilla client and stable/39 mapped jar must be cached.
"""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
MEMORY = 'dev.froyln.liteoptimizer.mixin.memory'
MIXINS = [
    f'{MEMORY}.voxelmap_leak_fix.MinecraftVoxelMapLeakMixin',
    f'{MEMORY}.worldeditcui_leak_fix.MinecraftWorldEditCuiLeakMixin',
]
INJECTION = 'org.spongepowered.asm.mixin.injection'
VANILLA_SHA1 = '0f275bc1547d01fa5f56ba34bdc87d981ee12daf'

STUBS = {
    'javax.annotation.Nullable': 'public @interface Nullable {}',
    'net.minecraft.client.Minecraft': 'public class Minecraft {}',
    'net.minecraft.client.multiplayer.WorldClient': 'public class WorldClient {}',
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    f'{INJECTION}.At': '''
        public @interface At {
            enum Shift { NONE, BEFORE, AFTER, BY }
            String value();
            String target() default "";
            Shift shift() default Shift.NONE;
        }
    ''',
    f'{INJECTION}.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String[] method(); At at(); }
    ''',
    f'{INJECTION}.callback.CallbackInfo': 'public class CallbackInfo {}',
    'dev.froyln.liteoptimizer.memory.ModWorldLeakCleaner': '''
        public class ModWorldLeakCleaner {
            public static int voxel, cui;
            public static void clearVoxelMap() { voxel++; }
            public static void clearWorldEditCui() { cui++; }
        }
    ''',
    'fixture.LoadWorldCheck': '''
        import java.lang.reflect.Method;
        import java.util.Arrays;
        import net.minecraft.client.multiplayer.WorldClient;
        import org.spongepowered.asm.mixin.injection.At;
        import org.spongepowered.asm.mixin.injection.Inject;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
        import dev.froyln.liteoptimizer.memory.ModWorldLeakCleaner;
        import dev.froyln.liteoptimizer.mixin.memory.voxelmap_leak_fix.MinecraftVoxelMapLeakMixin;
        import dev.froyln.liteoptimizer.mixin.memory.worldeditcui_leak_fix.MinecraftWorldEditCuiLeakMixin;

        public final class LoadWorldCheck {
            private WorldClient world;
            private Object player;
            private int gcCalls;

            private LoadWorldCheck(boolean hasWorld) {
                if (hasWorld) {
                    world = new WorldClient();
                    player = new Object();
                }
            }

            private static void dispatch(Object mixin, String site, WorldClient next, String message)
                    throws ReflectiveOperationException {
                for (Method hook : mixin.getClass().getSuperclass().getDeclaredMethods()) {
                    Inject inject = hook.getAnnotation(Inject.class);
                    if (inject == null || !Arrays.asList(inject.method()).contains(
                            "loadWorld(Lnet/minecraft/client/multiplayer/WorldClient;Ljava/lang/String;)V")) {
                        continue;
                    }
                    At at = inject.at();
                    String point = at.value();
                    if ("INVOKE".equals(point) && "Ljava/lang/System;gc()V".equals(at.target())) {
                        if (at.shift() != At.Shift.NONE && at.shift() != At.Shift.AFTER) {
                            throw new AssertionError("Unsupported INVOKE shift: " + at.shift());
                        }
                        point = at.shift() == At.Shift.AFTER ? "AFTER_GC" : "BEFORE_GC";
                    }
                    if (site.equals(point)) {
                        hook.setAccessible(true);
                        hook.invoke(mixin, next, message, new CallbackInfo());
                    }
                }
            }

            private void dispatch(String site, WorldClient next, String message)
                    throws ReflectiveOperationException {
                dispatch(new MinecraftVoxelMapLeakMixin() {}, site, next, message);
                dispatch(new MinecraftWorldEditCuiLeakMixin() {}, site, next, message);
            }

            private void loadWorld(WorldClient next) throws ReflectiveOperationException {
                loadWorld(next, "");
            }

            private void loadWorld(WorldClient next, String message) throws ReflectiveOperationException {
                // Model the checked vanilla field writes, converging branches and final return.
                world = next;
                if (next == null) player = null;
                else if (player == null) player = new Object();
                dispatch("BEFORE_GC", next, message);
                gcCalls++;
                System.out.printf("GC calls=%d world=%s player=%s voxel=%d cui=%d%n", gcCalls,
                        world != null, player != null, ModWorldLeakCleaner.voxel, ModWorldLeakCleaner.cui);
                dispatch("AFTER_GC", next, message);
                dispatch("TAIL", next, message);
                System.out.printf("return calls=%d world=%s player=%s voxel=%d cui=%d%n", gcCalls,
                        world != null, player != null, ModWorldLeakCleaner.voxel, ModWorldLeakCleaner.cui);
            }

            public static void main(String[] args) throws ReflectiveOperationException {
                LoadWorldCheck check = new LoadWorldCheck(Boolean.parseBoolean(args[0]));
                WorldClient next = Boolean.parseBoolean(args[1]) ? new WorldClient() : null;
                if (Boolean.parseBoolean(args[2])) check.loadWorld(next);
                else check.loadWorld(next, "fixture");
                if (check.world != next) throw new AssertionError("world assignment changed");
            }
        }
    ''',
}


def jdk(name):
    home = os.environ.get('JAVA_HOME')
    return str(Path(home) / 'bin' / name) if home else name


def disassemble(jar, cls):
    output = subprocess.check_output([jdk('javap'), '-p', '-c', '-classpath', jar, cls], text=True)
    methods = {}
    for signature, block in re.findall(r'^  (public void [^\n]+);\n    Code:\n((?: +\d+:.*\n)+)',
                                      output, re.MULTILINE):
        methods[signature] = {
            int(offset): ' '.join(re.sub(r'#\d+\s*', '', code).split())
            for offset, code in re.findall(r'^\s*(\d+): (.*)$', block, re.MULTILINE)
        }
    return methods


class VanillaBytecodeTest(unittest.TestCase):
    def test_cached_vanilla_and_mapped_load_world(self):
        gradle = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle'))
        cache = gradle / 'caches/minecraft/net/minecraft/minecraft/1.12.2'
        vanilla = cache / 'minecraft-1.12.2.jar'
        self.assertEqual(hashlib.sha1(vanilla.read_bytes()).hexdigest(), VANILLA_SHA1)
        for jar, cls, method, world, player_field in (
            (vanilla, 'bib', 'a', 'bsb', 'h:Lbud;'),
            (cache / 'stable/39/minecraftBin-1.12.2.jar', 'net.minecraft.client.Minecraft',
             'loadWorld', 'net.minecraft.client.multiplayer.WorldClient',
             'player:Lnet/minecraft/client/entity/EntityPlayerSP;'),
        ):
            with self.subTest(jar=jar):
                methods = disassemble(jar, cls)
                wrapper = methods[f'public void {method}({world})']
                desc = world.replace('.', '/')
                self.assertEqual(wrapper[5], f'invokevirtual // Method {method}:(L{desc};Ljava/lang/String;)V')
                self.assertEqual(wrapper[8], 'return')
                body = methods[f'public void {method}({world}, java.lang.String)']
                world_field = 'f' if cls == 'bib' else 'world'
                expected = {
                    141: 'aload_0', 142: 'aload_1', 143: f'putfield // Field {world_field}:L{desc};',
                    183: 'aload_1', 184: 'ifnull 370', 367: 'goto 384',
                    379: 'aload_0', 380: 'aconst_null', 381: f'putfield // Field {player_field}',
                    384: 'invokestatic // Method java/lang/System.gc:()V', 392: 'return',
                }
                self.assertEqual({offset: body[offset] for offset in expected}, expected)
                self.assertEqual([offset for offset, op in body.items() if 'java/lang/System.gc:()V' in op], [384])
                self.assertEqual([offset for offset, op in body.items() if op == 'return'], [392])


class HookOrderTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        scratch = tempfile.TemporaryDirectory(prefix='world-leak-cleanup-')
        cls.addClassCleanup(scratch.cleanup)
        cls.classes = Path(scratch.name)
        sources = [ROOT / 'src/main/java' / (name.replace('.', '/') + '.java') for name in MIXINS]
        for name, body in STUBS.items():
            source = cls.classes / (name.replace('.', '/') + '.java')
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text(f'package {name.rpartition(".")[0]};\n{body}', encoding='utf-8')
            sources.append(source)
        subprocess.run([jdk('javac'), '-proc:none', '-d', cls.classes, *sources], check=True)

    def check_path(self, has_world, next_world, wrapper=False):
        args = [str(value).lower() for value in (has_world, next_world, wrapper)]
        result = subprocess.run([jdk('java'), '-cp', self.classes, 'fixture.LoadWorldCheck', *args],
                                capture_output=True, text=True)
        live = str(next_world).lower()
        count = int(not next_world)
        state = f'calls=1 world={live} player={live} voxel={count} cui={count}\n'
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stderr, '')
        self.assertEqual(result.stdout, f'GC {state}return {state}')

    def test_disconnect(self):
        self.check_path(True, False)

    def test_disconnect_via_wrapper(self):
        self.check_path(True, False, wrapper=True)

    def test_null_without_previous_world_keeps_existing_null_guard(self):
        self.check_path(False, False)

    def test_initial_load(self):
        self.check_path(False, True)

    def test_replace_world(self):
        self.check_path(True, True)

    def test_non_null_via_wrapper(self):
        self.check_path(False, True, wrapper=True)


if __name__ == '__main__':
    unittest.main()
