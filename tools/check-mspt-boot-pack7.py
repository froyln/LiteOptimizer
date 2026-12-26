#!/usr/bin/env python3
"""Verify Pack 7 (Server MSPT & Cold Boot): ChunkPosSet, ModelBakeryPreloader,
and Option/Mixin/UI/locale wiring (all 65 Option entries defaulting true)."""
from importlib import import_module
import json
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
RESOURCES = ROOT / 'src/main/resources'
MOD = 'dev.froyln.liteoptimizer'

STUBS = {
    'dev.froyln.liteoptimizer.config.Option': 'public enum Option { RESOURCE_PACK_CACHE; }',
    'dev.froyln.liteoptimizer.config.Config': '''
        public final class Config {
            public static boolean isActive(Option o) { return true; }
        }
    ''',
    'net.minecraft.util.math.ChunkPos': '''
        public class ChunkPos {
            public final int x, z;
            public ChunkPos(int x, int z) { this.x = x; this.z = z; }
            public static long asLong(int x, int z) { return ((long) x & 4294967295L) | (((long) z & 4294967295L) << 32); }
            @Override public int hashCode() { return 31 * x + z; }
            @Override public boolean equals(Object o) { return o instanceof ChunkPos && ((ChunkPos) o).x == x && ((ChunkPos) o).z == z; }
        }
    ''',
    'net.minecraft.util.ResourceLocation': '''
        public class ResourceLocation {
            private final String ns, path;
            public ResourceLocation(String ns, String path) { this.ns = ns; this.path = path; }
            public String getNamespace() { return ns; }
            public String getPath() { return path; }
            @Override public String toString() { return ns + ":" + path; }
            @Override public int hashCode() { return toString().hashCode(); }
            @Override public boolean equals(Object o) { return o instanceof ResourceLocation && toString().equals(o.toString()); }
        }
    ''',
    'net.minecraft.client.resources.IResource': '''
        import java.io.Closeable;
        import java.io.InputStream;
        public interface IResource extends Closeable {
            InputStream getInputStream();
        }
    ''',
    'net.minecraft.client.resources.IResourceManager': '''
        import java.io.IOException;
        import java.util.List;
        import net.minecraft.util.ResourceLocation;
        public interface IResourceManager {
            IResource getResource(ResourceLocation loc) throws IOException;
            List<IResource> getAllResources(ResourceLocation loc) throws IOException;
        }
    ''',
    'net.minecraft.client.renderer.block.model.ModelBlockDefinition': '''
        import java.io.BufferedReader;
        import java.io.IOException;
        import java.io.Reader;
        import java.util.ArrayList;
        import java.util.List;
        public class ModelBlockDefinition {
            public final String text;
            public final List<ModelBlockDefinition> merged;
            public ModelBlockDefinition(String text) { this.text = text; this.merged = null; }
            public ModelBlockDefinition(List<ModelBlockDefinition> defs) { this.text = null; this.merged = new ArrayList<ModelBlockDefinition>(defs); }
            public static ModelBlockDefinition parseFromReader(Reader r) {
                try {
                    String s = new BufferedReader(r).readLine();
                    if (s == null || !s.startsWith("OK:")) throw new RuntimeException("bad json");
                    return new ModelBlockDefinition(s);
                } catch (IOException e) { throw new RuntimeException(e); }
            }
        }
    ''',
    'net.minecraft.client.renderer.block.model.ModelBlock': '''
        import java.io.BufferedReader;
        import java.io.IOException;
        import java.io.Reader;
        import java.util.ArrayList;
        import java.util.Collection;
        import java.util.List;
        import net.minecraft.util.ResourceLocation;
        public class ModelBlock {
            public String name;
            private final ResourceLocation parent;
            private final List<ResourceLocation> overrides;
            public ModelBlock(ResourceLocation parent, List<ResourceLocation> overrides) {
                this.parent = parent; this.overrides = overrides;
            }
            public ResourceLocation getParentLocation() { return parent; }
            public Collection<ResourceLocation> getOverrideLocations() { return overrides; }
            public static ModelBlock deserialize(Reader r) {
                try {
                    String s = new BufferedReader(r).readLine();
                    if (s == null || !s.startsWith("MODEL")) throw new RuntimeException("bad model");
                    String[] parts = s.split(";");
                    ResourceLocation parent = null;
                    List<ResourceLocation> ovs = new ArrayList<ResourceLocation>();
                    for (int i = 1; i < parts.length; i++) {
                        if (parts[i].startsWith("parent=")) {
                            String[] np = parts[i].substring(7).split(":");
                            parent = new ResourceLocation(np[0], np[1]);
                        } else if (parts[i].startsWith("ov=")) {
                            String[] np = parts[i].substring(3).split(":");
                            ovs.add(new ResourceLocation(np[0], np[1]));
                        }
                    }
                    return new ModelBlock(parent, ovs);
                } catch (IOException e) { throw new RuntimeException(e); }
            }
        }
    ''',
    'check.Pack7Check': '''
        import dev.froyln.liteoptimizer.boot.BootScheduler;
        import dev.froyln.liteoptimizer.boot.ModelBakeryPreloader;
        import dev.froyln.liteoptimizer.world.ChunkPosSet;
        import java.io.ByteArrayInputStream;
        import java.io.IOException;
        import java.io.InputStream;
        import java.nio.charset.StandardCharsets;
        import java.util.ArrayList;
        import java.util.Arrays;
        import java.util.HashMap;
        import java.util.LinkedHashSet;
        import java.util.List;
        import java.util.Map;
        import java.util.concurrent.atomic.AtomicInteger;
        import net.minecraft.client.renderer.block.model.ModelBlock;
        import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
        import net.minecraft.client.resources.IResource;
        import net.minecraft.client.resources.IResourceManager;
        import net.minecraft.util.ResourceLocation;
        import net.minecraft.util.math.ChunkPos;

        public class Pack7Check {
            static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

            static void checkChunkPosSet() {
                ChunkPosSet set = new ChunkPosSet();
                LinkedHashSet<ChunkPos> ref = new LinkedHashSet<ChunkPos>();
                ChunkPos p1 = set.intern(3, -5);
                check(p1 == set.intern(3, -5), "intern must reuse canonical instance");
                check(set.add(p1) && ref.add(p1), "add p1");
                check(!set.add(new ChunkPos(3, -5)) && !ref.add(new ChunkPos(3, -5)), "dup rejected");
                ChunkPos p2 = set.intern(-10, 42);
                ChunkPos p3 = set.intern(7, 8);
                set.add(p2); ref.add(p2);
                set.add(p3); ref.add(p3);
                check(set.size() == 3 && set.contains(new ChunkPos(-10, 42)), "contains/size");
                check(new ArrayList<ChunkPos>(set).equals(new ArrayList<ChunkPos>(ref)), "insertion order");
                check(set.remove(new ChunkPos(-10, 42)) && ref.remove(p2), "remove middle");
                check(new ArrayList<ChunkPos>(set).equals(new ArrayList<ChunkPos>(ref)), "order after remove");
                for (int i = 0; i < 4200; i++) {
                    set.intern(i, i + 1);
                }
                set.clear();
                check(set.isEmpty() && set.size() == 0, "cleared");
                // Canonical cache should have cleared once >= 4096
                ChunkPos afterClear = set.intern(3, -5);
                check(afterClear != p1, "canonical cache cleared at cap");
                System.out.println("PASS ChunkPosSet");
            }

            static IResource trackedRes(final String payload, final AtomicInteger openCount) {
                openCount.incrementAndGet();
                return new IResource() {
                    private boolean closed;
                    public InputStream getInputStream() { return new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8)); }
                    public void close() { if (!closed) { closed = true; openCount.decrementAndGet(); } }
                };
            }

            static void checkModelPreloader() {
                final AtomicInteger openCount = new AtomicInteger();
                final Map<ResourceLocation, List<String>> defs = new HashMap<ResourceLocation, List<String>>();
                defs.put(new ResourceLocation("mc", "blockstates/stone.json"), Arrays.asList("OK:base", "OK:pack"));
                defs.put(new ResourceLocation("mc", "blockstates/bad.json"), Arrays.asList("BAD:json"));
                final Map<ResourceLocation, String> models = new HashMap<ResourceLocation, String>();
                models.put(new ResourceLocation("mc", "models/block/leaf.json"), "MODEL;parent=mc:block/mid;ov=mc:item/alt");
                models.put(new ResourceLocation("mc", "models/block/mid.json"), "MODEL;parent=mc:block/root");
                models.put(new ResourceLocation("mc", "models/block/root.json"), "MODEL;parent=mc:builtin/generated");
                models.put(new ResourceLocation("mc", "models/item/alt.json"), "MODEL");
                models.put(new ResourceLocation("mc", "models/block/broken.json"), "BAD");

                IResourceManager rm = new IResourceManager() {
                    public IResource getResource(ResourceLocation loc) throws IOException {
                        String p = models.get(loc);
                        if (p == null) throw new IOException("missing " + loc);
                        return trackedRes(p, openCount);
                    }
                    public List<IResource> getAllResources(ResourceLocation loc) throws IOException {
                        List<String> list = defs.get(loc);
                        if (list == null) throw new IOException("missing " + loc);
                        List<IResource> out = new ArrayList<IResource>();
                        for (String s : list) out.add(trackedRes(s, openCount));
                        return out;
                    }
                };

                ModelBakeryPreloader pre = new ModelBakeryPreloader();
                pre.preloadBlockStates(rm, Arrays.asList(
                    new ResourceLocation("mc", "blockstates/stone.json"),
                    new ResourceLocation("mc", "blockstates/bad.json"),
                    new ResourceLocation("mc", "blockstates/missing.json")
                ));
                ModelBlockDefinition stone = pre.takeBlockDefinition(new ResourceLocation("mc", "blockstates/stone.json"));
                check(stone != null && stone.merged.size() == 2, "multi-pack blockstate merged");
                check(pre.takeBlockDefinition(new ResourceLocation("mc", "blockstates/stone.json")) == null, "take removes entry");
                check(pre.takeBlockDefinition(new ResourceLocation("mc", "blockstates/bad.json")) == null, "malformed omitted");
                check(openCount.get() == 0, "blockstate resources closed");

                pre.preloadModels(rm, Arrays.asList(
                    new ResourceLocation("mc", "block/leaf"),
                    new ResourceLocation("mc", "block/broken"),
                    new ResourceLocation("mc", "builtin/generated")
                ));
                ModelBlock leaf = pre.takeModel(new ResourceLocation("mc", "block/leaf"));
                ModelBlock mid = pre.takeModel(new ResourceLocation("mc", "block/mid"));
                ModelBlock root = pre.takeModel(new ResourceLocation("mc", "block/root"));
                ModelBlock alt = pre.takeModel(new ResourceLocation("mc", "item/alt"));
                check(leaf != null && "mc:block/leaf".equals(leaf.name), "leaf preloaded & named");
                check(mid != null && root != null && alt != null, "parent chain and override wave preloaded");
                check(pre.takeModel(new ResourceLocation("mc", "block/broken")) == null, "broken model omitted");
                check(openCount.get() == 0, "model resources closed");

                // Rejected execution fallback when boot pool is shut down
                BootScheduler.shutdownBootPool();
                BootScheduler.getBootPool().shutdown();
                pre.preloadModels(rm, Arrays.asList(new ResourceLocation("mc", "block/leaf")));
                check(pre.takeModel(new ResourceLocation("mc", "block/leaf")) != null, "rejected fallback succeeded");
                BootScheduler.shutdownBootPool();
                pre.clear();
                System.out.println("PASS ModelBakeryPreloader");
            }

            public static void main(String[] args) {
                checkChunkPosSet();
                checkModelPreloader();
            }
        }
    ''',
}


def check_wiring_and_locales():
    opt_text = (JAVA / 'dev/froyln/liteoptimizer/config/Option.java').read_text(encoding='utf-8')
    entries = re.findall(r'^\s+[A-Z0-9_]+\("([^"]+)",\s*(?:[A-Z]+|null),\s*(true|false),', opt_text, re.MULTILINE)
    assert len(entries) >= 65, f'Expected at least 65 Option entries, found {len(entries)}'
    false_opts = [k for k, v in entries if v == 'false']
    assert not false_opts, f'Options still defaulting false: {false_opts}'

    mj = json.loads((RESOURCES / 'mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    assert 'world.fast_mob_spawning.WorldEntitySpawnerMixin' in mj['mixins']
    assert 'world.fast_random_ticks.WorldServerRandomTickMixin' in mj['mixins']
    assert 'boot.parallel_model_load.ModelBakeryParallelMixin' in mj['client']

    pages = (JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text(encoding='utf-8')
    for enum_name, key in (
        ('FAST_MOB_SPAWNING', 'fast_mob_spawning'),
        ('FAST_RANDOM_TICKS', 'fast_random_ticks'),
        ('PARALLEL_MODEL_LOAD', 'parallel_model_load'),
    ):
        assert f'Option.{enum_name}' in pages, f'Missing UI toggle for {enum_name}'
        for locale in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
            txt = (RESOURCES / 'assets/sodium/lang' / locale).read_text(encoding='utf-8')
            assert f'liteoptimizer.options.{key}.name=' in txt, f'Missing {key}.name in {locale}'
            assert f'liteoptimizer.options.{key}.tooltip=' in txt, f'Missing {key}.tooltip in {locale}'
    print(f'PASS Pack 7 wiring & locales: {len(entries)}/{len(entries)} Option defaults true, 3 mixins, 3 UI toggles, 3 locales')


def main():
    deps = import_module('check-dependencies')
    java, javac = deps.jdk_commands()
    fastutil = deps.binary_jar('it.unimi.dsi/fastutil/7.1.0')
    commons_io = deps.binary_jar('commons-io/commons-io/2.5')
    with tempfile.TemporaryDirectory(prefix='lite-pack7-') as tmp:
        scratch = Path(tmp)
        sources = [
            JAVA / 'dev/froyln/liteoptimizer/world/ChunkPosSet.java',
            JAVA / 'dev/froyln/liteoptimizer/boot/BootScheduler.java',
            JAVA / 'dev/froyln/liteoptimizer/boot/ModelBakeryPreloader.java',
        ]
        for name, decl in STUBS.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
            sources.append(path)
        classes = scratch / 'classes'
        classes.mkdir()
        cp_compile = f'{fastutil}:{commons_io}'
        subprocess.run([javac, '-source', '8', '-target', '8', '-cp', cp_compile, '-d', classes, *sources], cwd=scratch, check=True)
        cp_run = f'{classes}:{fastutil}:{commons_io}'
        res = subprocess.run([java, '-cp', cp_run, 'check.Pack7Check'], cwd=scratch, capture_output=True, text=True, timeout=30)
        print(res.stdout, end='')
        if res.stderr:
            print(res.stderr, end='')
        if res.returncode != 0:
            raise SystemExit(f'Pack7Check failed with exit {res.returncode}')
    check_wiring_and_locales()
    print('Pack 7 (Server MSPT & Cold Boot) checks passed')


if __name__ == '__main__':
    main()
