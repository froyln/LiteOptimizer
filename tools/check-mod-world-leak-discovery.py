#!/usr/bin/env python3
"""Run VoxelMap cleanup against isolated fixtures using a Java 8 JAVA_HOME or PATH.

No Minecraft, LiteLoader, or third-party mod artifacts are used.
"""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parents[1]
CLEANER = ROOT / 'src/main/java/dev/froyln/liteoptimizer/memory/ModWorldLeakCleaner.java'
VOXELMAP = 'com.mamiyaotaru.voxelmap'
MISSING_COMPONENT = ('[LiteOptimizer] memory/voxelmap_leak_fix: '
                     'no VoxelMap component with instance World fields found\n')

SOURCES = {
    'net.minecraft.world.World': 'public class World {}',
    'net.minecraft.entity.Entity': 'public class Entity {}',
    'com.mumfrey.liteloader.LiteMod': 'public interface LiteMod {}',
    'com.mumfrey.worldeditcui.LiteModWorldEditCUI': '''
        import com.mumfrey.liteloader.LiteMod;
        import net.minecraft.world.World;
        import net.minecraft.entity.Entity;
        class CuiBase {
            private World previousWorld = new World();
            private Entity previousPlayer = new Entity();
            public boolean released() { return previousWorld == null && previousPlayer == null; }
        }
        public class LiteModWorldEditCUI extends CuiBase implements LiteMod {
            public World lastWorld = new World();
            public Entity lastPlayer = new Entity();
            public static World shared = new World();
        }
    ''',
    'com.mumfrey.liteloader.core.LiteLoader': '''
        import com.mumfrey.liteloader.LiteMod;
        public class LiteLoader {
            private static final LiteLoader INSTANCE = new LiteLoader();
            public static LiteMod mod;
            public static LiteLoader getInstance() { return INSTANCE; }
            public LiteMod[] getLoadedMods() { return new LiteMod[] {mod}; }
        }
    ''',
    'dev.froyln.liteoptimizer.config.Config': '''
        public class Config {
            public static final Log LOG = new Log();
            public static class Log {
                public void debug(String message) { System.err.println(message); }
                public void debug(String message, Throwable error) {
                    debug(message);
                    error.printStackTrace();
                }
            }
        }
    ''',
    f'{VOXELMAP}.interfaces.i': 'public interface i {}',
    f'{VOXELMAP}.interfaces.q': 'public interface q {}',
    f'{VOXELMAP}.interfaces.IMap': 'public interface IMap {}',
    f'{VOXELMAP}.litemod.LiteModVoxelMap': '''
        import com.mumfrey.liteloader.LiteMod;
        public class LiteModVoxelMap implements LiteMod {
            private final Object master;
            public LiteModVoxelMap(Object value) { master = value; }
        }
    ''',
    f'{VOXELMAP}.litemod.Fixture': '''
        import com.mamiyaotaru.voxelmap.interfaces.*;
        import com.mamiyaotaru.voxelmapextra.Unrelated;
        import com.mumfrey.liteloader.core.LiteLoader;
        import com.mumfrey.worldeditcui.LiteModWorldEditCUI;
        import dev.froyln.liteoptimizer.memory.ModWorldLeakCleaner;
        import net.minecraft.world.World;

        public final class Fixture {
            private static final World ORIGINAL = new World();

            private static class MapBase {
                private World inheritedWorld = ORIGINAL;
                static World sharedWorld = ORIGINAL;
                final Object untypedWorld = ORIGINAL;
                World inheritedWorld() { return inheritedWorld; }
            }
            private static class LegacyMap extends MapBase implements i {}
            private static class ObfuscatedMap extends MapBase implements q {}
            private static class NamedMap extends MapBase implements IMap {
                World world = ORIGINAL;
            }
            private static class MaplessHelper implements IMap {
                static World unrelatedWorld = ORIGINAL;
                Object value = ORIGINAL;
            }
            private static class MasterBase {
                private ClientWorld directWorld = new ClientWorld();
                static final ObfuscatedMap staticMap = new ObfuscatedMap();
                final MaplessHelper helper = new MaplessHelper();
                final Unrelated external = new Unrelated(ORIGINAL);
                World directWorld() { return directWorld; }
            }
            private static class ClientWorld extends World {}
            private static class ObfuscatedBase extends MasterBase {
                private final q a = new ObfuscatedMap();
                MapBase map() { return (ObfuscatedMap) a; }
            }
            private static class ObfuscatedMaster extends ObfuscatedBase {}
            private static class NamedMaster extends MasterBase {
                // The declaration can be broader than the actual map type.
                private Object map;
            }
            private static class LegacyMaster extends MasterBase {
                private final i map = new LegacyMap();
            }

            private static void check(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }
            private static void clean(MasterBase master) {
                ModWorldLeakCleaner.clearVoxelMap();
                check(master.directWorld() == null, "inherited direct World field retained");
                check(MasterBase.staticMap.inheritedWorld() == ORIGINAL, "static map was cleaned");
                check(MapBase.sharedWorld == ORIGINAL, "static World field was cleared");
                check(master.helper.value == ORIGINAL, "untyped helper value was cleared");
                check(MaplessHelper.unrelatedWorld == ORIGINAL, "static helper World was cleared");
                check(master.external.world == ORIGINAL, "external component was cleaned");
            }
            private static void checkMap(MapBase map) {
                check(map.inheritedWorld() == null, "inherited map World field retained");
                check(map.untypedWorld == ORIGINAL, "untyped map value was cleared");
            }
            public static void main(String[] args) {
                check("1.8".equals(System.getProperty("java.specification.version")), "Java 8 required");
                switch (args[0]) {
                    case "cui": {
                        ModWorldLeakCleaner.clearWorldEditCui();
                        for (int i = 0; i < 3; i++) {
                            LiteModWorldEditCUI cui = new LiteModWorldEditCUI();
                            LiteLoader.mod = cui;
                            ModWorldLeakCleaner.clearWorldEditCui();
                            check(cui.lastWorld == null && cui.lastPlayer == null, "CUI retained session " + i);
                            check(cui.released(), "CUI inherited references retained");
                            check(LiteModWorldEditCUI.shared != null, "static field cleared");
                        }
                        break;
                    }
                    case "replacement": {
                        LegacyMaster first = new LegacyMaster();
                        LiteLoader.mod = new LiteModVoxelMap(first);
                        clean(first);
                        ObfuscatedMaster second = new ObfuscatedMaster();
                        LiteLoader.mod = new LiteModVoxelMap(second);
                        clean(second);
                        checkMap(second.map());
                        break;
                    }
                    case "late": {
                        ModWorldLeakCleaner.clearVoxelMap();
                        LegacyMaster master = new LegacyMaster();
                        LiteLoader.mod = new LiteModVoxelMap(master);
                        clean(master);
                        break;
                    }
                    case "legacy": {
                        LegacyMaster master = new LegacyMaster();
                        // Match the original discovery path for this preservation case.
                        LiteLoader.mod = new LiteModVoxelMap(master);
                        clean(master);
                        checkMap((LegacyMap) master.map);
                        break;
                    }
                    case "obfuscated": {
                        ObfuscatedMaster master = new ObfuscatedMaster();
                        LiteLoader.mod = new LiteModVoxelMap(master);
                        clean(master);
                        checkMap(master.map());
                        break;
                    }
                    case "named": {
                        NamedMaster master = new NamedMaster();
                        NamedMap map = new NamedMap();
                        master.map = map;
                        LiteLoader.mod = new LiteModVoxelMap(master);
                        clean(master);
                        checkMap(map);
                        check(map.world == null, "declared map World field retained");
                        break;
                    }
                    case "missing": {
                        MasterBase master = new MasterBase();
                        LiteLoader.mod = new LiteModVoxelMap(master);
                        clean(master);
                        break;
                    }
                    default: throw new AssertionError(args[0]);
                }
                System.out.println(args[0] + " OK");
            }
        }
    ''',
    'com.mamiyaotaru.voxelmapextra.Unrelated': '''
        import net.minecraft.world.World;
        public class Unrelated {
            public World world;
            public Unrelated(World world) { this.world = world; }
        }
    ''',
}


def jdk(tool):
    home = os.environ.get('JAVA_HOME')
    return str(Path(home) / 'bin' / tool) if home else tool


class VoxelMapDiscoveryTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        scratch = tempfile.TemporaryDirectory(prefix='mod-world-leak-discovery-')
        cls.addClassCleanup(scratch.cleanup)
        cls.classes = Path(scratch.name) / 'classes'
        cls.classes.mkdir()
        sources = [CLEANER]
        for name, body in SOURCES.items():
            source = Path(scratch.name) / (name.replace('.', '/') + '.java')
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text(f'package {name.rpartition(".")[0]};\n{body}', encoding='utf-8')
            sources.append(source)
        result = subprocess.run([jdk('javac'), '-proc:none', '-classpath', cls.classes,
                                 '-d', cls.classes, *sources], capture_output=True, text=True)
        if (result.returncode, result.stdout, result.stderr) != (0, '', ''):
            raise AssertionError(f'javac: {result.returncode}; {result.stdout}{result.stderr}')

    def check_cleanup(self, scenario, debug=''):
        result = subprocess.run([jdk('java'), '-cp', self.classes,
                                 f'{VOXELMAP}.litemod.Fixture', scenario],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout, f'{scenario} OK\n')
        self.assertEqual(result.stderr, debug)

    def test_current_cui_instance(self):
        self.check_cleanup('cui')

    def test_current_voxelmap_instance(self):
        self.check_cleanup('replacement')
        self.check_cleanup('late')

    def test_original_interface_and_inherited_world_fields(self):
        self.check_cleanup('legacy')

    def test_renamed_obfuscated_interface_and_inherited_components(self):
        self.check_cleanup('obfuscated')

    def test_unobfuscated_runtime_map_under_broad_declaration(self):
        self.check_cleanup('named')

    def test_missing_components_log_debug_and_leave_decoys_alone(self):
        self.check_cleanup('missing', MISSING_COMPONENT)


if __name__ == '__main__':
    unittest.main()
