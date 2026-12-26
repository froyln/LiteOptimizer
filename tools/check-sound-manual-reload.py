#!/usr/bin/env python3
"""Exercise the F3+T redirect and vanilla-shaped sound resource acquisition with Java 8."""
import json
import os
from pathlib import Path
import runpy
import subprocess
import tempfile

CHECK = runpy.run_path(str(Path(__file__).with_name('check-sound-reload-availability.py')))
ROOT, MOD, MIXIN, RESOURCES = (CHECK[name] for name in ('ROOT', 'MOD', 'MIXIN', 'RESOURCES'))
STUBS = dict(CHECK['STUBS'])
STUBS.update({
    'net.minecraft.client.Minecraft': '''
        public class Minecraft {
            public Runnable reload;
            public void refreshResources() { reload.run(); }
            private boolean processKeyF3(int key) { return false; }
        }
    ''',
    f'{RESOURCES}.IResourcePack': '''
        import java.io.*;
        import net.minecraft.util.ResourceLocation;
        public interface IResourcePack {
            InputStream getInputStream(ResourceLocation id) throws IOException;
        }
    ''',
    f'{RESOURCES}.FallbackResourceManager': '''
        import java.io.*;
        import java.util.List;
        import net.minecraft.util.ResourceLocation;
        public abstract class FallbackResourceManager implements IResourceManager {
            public abstract IResource getResource(ResourceLocation id) throws IOException;
            public abstract List<IResource> getAllResources(ResourceLocation id) throws IOException;
            protected InputStream getInputStream(ResourceLocation id, IResourcePack pack) throws IOException {
                return pack.getInputStream(id);
            }
        }
    ''',
    'check.SoundManualCheck': r'''
        import java.io.*;
        import java.lang.reflect.*;
        import java.nio.charset.StandardCharsets;
        import java.util.*;
        import dev.froyln.liteoptimizer.boot.SoundReloadOptimizer;
        import net.minecraft.client.Minecraft;
        import net.minecraft.client.resources.*;
        import net.minecraft.util.ResourceLocation;
        import org.spongepowered.asm.mixin.injection.Redirect;

        public final class SoundManualCheck {
            static final String MIXIN = "dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload.";
            static final ResourceLocation JSON = new ResourceLocation("demo", "sounds.json");
            static final ResourceLocation OGG = new ResourceLocation("demo", "sounds/tone.ogg");
            static final ResourceLocation TEXTURE = new ResourceLocation("demo", "textures/texture.png");
            static final byte[] DEFINITIONS = "{\"test\":{\"sounds\":[\"demo:tone\"]}}".getBytes(StandardCharsets.UTF_8);
            static final String LOCATION = "Lnet/minecraft/util/ResourceLocation;";
            static final String F = "Lnet/minecraft/client/resources/FallbackResourceManager;";
            static final String OPEN = "getInputStream(" + LOCATION
                + "Lnet/minecraft/client/resources/IResourcePack;)Ljava/io/InputStream;";

            // Plain Java fixtures invoke the exact redirect callbacks. When absent (RED), use vanilla's calls.
            static final Method MANUAL = redirect("MinecraftSoundManualReloadMixin", "Lnet/minecraft/client/Minecraft;refreshResources()V",
                1, "processKeyF3(I)Z");
            static final Method ACQUIRE = redirect("FallbackResourceManagerSoundIoMixin", F + OPEN, 4,
                "getAllResources(" + LOCATION + ")Ljava/util/List;",
                "getResource(" + LOCATION + ")Lnet/minecraft/client/resources/IResource;");

            static Method redirect(String mixin, String target, int count, String... methods) {
                try {
                    for (Method method : Class.forName(MIXIN + mixin).getDeclaredMethods()) {
                        Redirect hook = method.getAnnotation(Redirect.class);
                        if (hook != null) {
                            expect(hook.at().value().equals("INVOKE") && hook.at().target().equals(target)
                                && Arrays.equals(hook.method(), methods) && hook.require() == count && hook.allow() == count,
                                "unexpected redirect target in " + mixin);
                            method.setAccessible(true);
                            return method;
                        }
                    }
                    throw new AssertionError("missing redirect annotation in " + mixin);
                } catch (ClassNotFoundException e) {
                    return null;
                }
            }
            static Object fixture(Method redirect, String className) {
                if (redirect == null) return null;
                try {
                    Class<?> type = className == null ? redirect.getDeclaringClass() : Class.forName(className);
                    return type.newInstance();
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
            static final Object IO_MIXIN = fixture(ACQUIRE, "check.IoMixinFixture");
            static final Object MANUAL_MIXIN = fixture(MANUAL, null);

            static Object call(Method method, Object receiver, Object... args) throws IOException {
                try {
                    return method.invoke(receiver, args);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof IOException) throw (IOException) cause;
                    if (cause instanceof RuntimeException) throw (RuntimeException) cause;
                    if (cause instanceof Error) throw (Error) cause;
                    throw new AssertionError(cause);
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }
            static void expect(boolean ok, String message) {
                if (!ok) throw new AssertionError(message);
            }

            static final class Tracked extends ByteArrayInputStream {
                int closes;
                Tracked(byte[] bytes) { super(bytes); }
                public void close() { closes++; }
            }
            static final class Pack implements IResourcePack {
                final String name;
                final Fallback owner;
                Pack(String name, Fallback owner) { this.name = name; this.owner = owner; }
                public InputStream getInputStream(ResourceLocation id) throws IOException {
                    String key = name + ":" + id;
                    if (key.equals(owner.failure)) throw new FileNotFoundException(key);
                    Tracked stream = new Tracked(JSON.equals(id) ? DEFINITIONS : new byte[]{1});
                    owner.streams.add(stream);
                    return stream;
                }
            }
            static final class Fallback extends FallbackResourceManager {
                final Pack first = new Pack("first", this), last = new Pack("last", this);
                final List<Tracked> streams = new ArrayList<>();
                String failure;
                boolean probeUnrelated;
                int probes;
                public Set<String> getResourceDomains() { return Collections.singleton("demo"); }
                InputStream open(ResourceLocation id, Pack pack, ResourceLocation requested) throws IOException {
                    return ACQUIRE == null ? getInputStream(id, pack)
                        : (InputStream) call(ACQUIRE, IO_MIXIN, this, id, pack, requested);
                }
                IResource resource(Pack pack, ResourceLocation id) throws IOException {
                    InputStream meta = open(new ResourceLocation(id + ".mcmeta"), pack, id);
                    InputStream data = open(id, pack, id);
                    return new IResource() {
                        public String getResourcePackName() { return pack.name; }
                        public InputStream getInputStream() { return data; }
                        public void close() throws IOException { data.close(); meta.close(); }
                    };
                }
                public List<IResource> getAllResources(ResourceLocation id) throws IOException {
                    probes++;
                    if (probeUnrelated) {
                        try {
                            getResource(TEXTURE);
                            throw new AssertionError("nested texture acquisition did not throw");
                        } catch (FileNotFoundException e) {
                            expect(e.getMessage().equals(failure), "nested texture exception changed");
                        }
                    }
                    List<IResource> result = new ArrayList<>();
                    result.add(resource(first, id));
                    result.add(resource(last, id));
                    return result;
                }
                public IResource getResource(ResourceLocation id) throws IOException {
                    probes++;
                    return resource(last, id);
                }
                void expectCloses(int opened, int closes, String label) {
                    List<Integer> observed = new ArrayList<>();
                    for (Tracked stream : streams) observed.add(stream.closes);
                    expect(observed.equals(Collections.nCopies(opened, closes)), label + ": close counts=" + observed);
                    streams.clear();
                }
            }
            static void manual(boolean throwsBeforeSound) throws IOException {
                Fallback resources = new Fallback();
                expect(!SoundReloadOptimizer.shouldSkipReload(resources, true), "initial reload skipped");
                SoundReloadOptimizer.markReloadSucceeded();
                expect(SoundReloadOptimizer.shouldSkipReload(resources, true), "unchanged automatic reload did not skip");
                final int probes = resources.probes;
                Minecraft mc = new Minecraft();
                RuntimeException failure = new IllegalStateException("manual refresh fails before sound");
                int[] restarts = {0};
                mc.reload = () -> {
                    if (throwsBeforeSound) throw failure;
                    if (!SoundReloadOptimizer.shouldSkipReload(resources, true)) {
                        restarts[0]++;
                        SoundReloadOptimizer.markReloadSucceeded();
                    }
                };
                try {
                    if (MANUAL == null) mc.refreshResources();
                    else call(MANUAL, MANUAL_MIXIN, mc);
                    expect(!throwsBeforeSound, "manual refresh lost exception");
                } catch (RuntimeException e) {
                    if (!throwsBeforeSound || e != failure) throw e;
                }
                expect(restarts[0] == (throwsBeforeSound ? 0 : 1) && resources.probes == probes,
                    "manual refresh: restarts=" + restarts[0] + ", fingerprint lookups=" + (resources.probes - probes));
                mc.reload = () -> {
                    boolean skipped = SoundReloadOptimizer.shouldSkipReload(resources, true);
                    expect(skipped == throwsBeforeSound, "ordinary refresh after manual did not use normal fingerprint path");
                    if (!skipped) SoundReloadOptimizer.markReloadSucceeded();
                };
                mc.refreshResources();
                expect(resources.probes > probes && SoundReloadOptimizer.shouldSkipReload(resources, true),
                    "normal fast path did not recover");
            }
            static void acquisition(String failure, int opened) {
                Fallback resources = new Fallback();
                expect(!SoundReloadOptimizer.shouldSkipReload(resources, true), "initial reload skipped");
                SoundReloadOptimizer.markReloadSucceeded();
                expect(SoundReloadOptimizer.shouldSkipReload(resources, true), "stable reload did not skip");
                resources.streams.clear();
                resources.failure = failure;
                boolean skipped = SoundReloadOptimizer.shouldSkipReload(resources, true);
                resources.expectCloses(opened, 1, failure);
                expect(!skipped && !SoundReloadOptimizer.shouldSkipReload(resources, true),
                    "acquisition FileNotFoundException must not be cached as absence");
                resources.expectCloses(opened, 1, "repeated " + failure);
                resources.failure = null;
                expect(!SoundReloadOptimizer.shouldSkipReload(resources, true), "failed acquisition did not invalidate snapshot");
                SoundReloadOptimizer.markReloadSucceeded();
                resources.expectCloses(6, 1, "recovery ownership");
                expect(SoundReloadOptimizer.shouldSkipReload(resources, true), "recovered stable reload did not skip");
            }
            static void ownership() {
                Fallback resources = new Fallback();
                expect(!SoundReloadOptimizer.shouldSkipReload(resources, true), "initial reload skipped");
                SoundReloadOptimizer.markReloadSucceeded();
                expect(SoundReloadOptimizer.shouldSkipReload(resources, true), "stable reload did not skip");
                resources.expectCloses(12, 1, "returned ownership");
            }
            static void failedReload() {
                Fallback resources = new Fallback();
                expect(!SoundReloadOptimizer.shouldSkipReload(resources, true), "initial reload skipped");
                expect(!SoundReloadOptimizer.shouldSkipReload(resources, true), "aborted reload must not skip next reload");
                SoundReloadOptimizer.markReloadSucceeded();
                expect(SoundReloadOptimizer.shouldSkipReload(resources, true), "completed reload should skip next reload");
            }
            static void unscoped() throws IOException {
                Fallback resources = new Fallback();
                resources.failure = "last:" + TEXTURE;
                try {
                    resources.getResource(TEXTURE);
                    throw new AssertionError("texture acquisition did not throw");
                } catch (FileNotFoundException e) {
                    expect(e.getMessage().equals(resources.failure), "unscoped exception changed");
                }
                resources.expectCloses(1, 0, "out-of-scope texture acquisition");
                resources.failure = "last:" + OGG;
                try {
                    resources.getResource(OGG);
                    throw new AssertionError("unscoped sound acquisition did not throw");
                } catch (FileNotFoundException e) {
                    expect(e.getMessage().equals(resources.failure), "unscoped sound exception changed");
                }
                resources.expectCloses(1, 0, "out-of-scope sound acquisition");
            }
            static void unrelatedDuringProbe() {
                Fallback resources = new Fallback();
                resources.probeUnrelated = true;
                resources.failure = "last:" + TEXTURE;
                expect(!SoundReloadOptimizer.shouldSkipReload(resources, true), "initial reload skipped");
                SoundReloadOptimizer.markReloadSucceeded();
                expect(resources.streams.size() == 7 && resources.streams.get(0).closes == 0,
                    "unrelated texture metadata was intercepted");
                resources.streams.remove(0).close();
                resources.expectCloses(6, 1, "sound ownership with intervening texture lookup");
                expect(SoundReloadOptimizer.shouldSkipReload(resources, true), "texture failure tainted the sound snapshot");
            }
            public static void main(String[] args) throws IOException {
                switch (args[0]) {
                    case "manual": manual(false); break;
                    case "exception": manual(true); break;
                    case "first-metadata": acquisition("first:" + JSON + ".mcmeta", 0); break;
                    case "first-data": acquisition("first:" + JSON, 1); break;
                    case "later-metadata": acquisition("last:" + JSON + ".mcmeta", 2); break;
                    case "later-data": acquisition("last:" + JSON, 3); break;
                    case "ogg-metadata": acquisition("last:" + OGG + ".mcmeta", 4); break;
                    case "ogg-data": acquisition("last:" + OGG, 5); break;
                    case "ownership": ownership(); break;
                    case "failed-reload": failedReload(); break;
                    case "unscoped": unscoped(); break;
                    case "unrelated-during-probe": unrelatedDuringProbe(); break;
                    default: throw new AssertionError(args[0]);
                }
            }
        }
    ''',
})


def main():
    gson_cache = Path.home() / '.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson/2.8.0'
    gson = Path(os.environ['GSON_JAR']).resolve() if 'GSON_JAR' in os.environ else next(
        gson_cache.glob('*/gson-2.8.0.jar'), None)
    if gson is None or not gson.is_file():
        raise SystemExit('Set GSON_JAR to a Gson 2.8.0 jar (no Gradle invocation is needed).')
    hooks = ('MinecraftSoundManualReloadMixin', 'FallbackResourceManagerSoundIoMixin')
    names = (f'{MOD}.boot.SoundReloadOptimizer', *(f'{MIXIN}.{hook}' for hook in hooks))
    sources = [ROOT / 'src/main/java' / (name.replace('.', '/') + '.java') for name in names]
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    failures = []
    for source, hook in zip(sources[1:], hooks):
        if source.is_file() and config['client'].count(f'boot.fast_resource_reload.{hook}') != 1:
            failures.append(f'{hook}: expected one client registration')
    stubs = dict(STUBS)
    if sources[2].is_file():
        stubs['check.IoMixinFixture'] = f'''
            import java.io.*;
            import net.minecraft.util.ResourceLocation;
            import {RESOURCES}.IResourcePack;
            public final class IoMixinFixture extends {MIXIN}.{hooks[1]} {{
                protected InputStream getInputStream(ResourceLocation id, IResourcePack pack) throws IOException {{
                    return pack.getInputStream(id);
                }}
            }}
        '''
    with tempfile.TemporaryDirectory(prefix='sound-manual-reload-') as tmp:
        scratch = Path(tmp)
        sources = [source for source in sources if source.is_file()]
        # Only compile fixtures used by this check; the availability script owns the SoundHandler test.
        for name, declaration in stubs.items():
            if name == 'check.SoundReloadCheck':
                continue
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}', encoding='utf-8')
            sources.append(path)
        compile_result = subprocess.run(['javac', '-cp', str(gson), '-d', tmp, *sources], cwd=scratch)
        if compile_result.returncode:
            raise SystemExit(compile_result.returncode)
        scenarios = ('manual', 'exception', 'first-metadata', 'first-data', 'later-metadata',
                     'later-data', 'ogg-metadata', 'ogg-data', 'ownership', 'failed-reload', 'unscoped', 'unrelated-during-probe')
        for scenario in scenarios:
            result = subprocess.run(['java', '-cp', f'{tmp}{os.pathsep}{gson}', 'check.SoundManualCheck', scenario],
                                    cwd=scratch, capture_output=True, text=True)
            if (result.returncode, result.stdout, result.stderr) != (0, '', ''):
                failures.append(f'{scenario}: JVM exit {result.returncode}, stdout={result.stdout!r}\n{result.stderr}')
    if failures:
        raise SystemExit('\n'.join(failures))
    print(f'Sound manual reload: {len(scenarios)} checks passed (JVM exit 0, no stdout or stderr)')


if __name__ == '__main__':
    main()
