#!/usr/bin/env python3
"""Exercise the SoundHandler reload HEAD hook with Java 8, without starting Minecraft."""
from pathlib import Path
import os
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
MOD = 'dev.froyln.liteoptimizer'
MIXIN = f'{MOD}.mixin.boot.fast_resource_reload'
AUDIO = 'net.minecraft.client.audio'
RESOURCES = 'net.minecraft.client.resources'
INJECTION = 'org.spongepowered.asm.mixin.injection'

STUBS = {
    'net.minecraft.client.Minecraft': 'public class Minecraft { public void refreshResources() {} }',
    'net.minecraft.util.ResourceLocation': '''
        public final class ResourceLocation {
            private final String id;
            public ResourceLocation(String name) { id = name.contains(":") ? name : "minecraft:" + name; }
            public ResourceLocation(String domain, String path) { this(domain + ":" + path); }
            public String toString() { return id; }
            public int hashCode() { return id.hashCode(); }
            public boolean equals(Object other) {
                return other instanceof ResourceLocation && id.equals(other.toString());
            }
        }
    ''',
    f'{RESOURCES}.IResource': '''
        public interface IResource extends java.io.Closeable {
            String getResourcePackName();
            java.io.InputStream getInputStream();
        }
    ''',
    f'{RESOURCES}.IResourceManager': '''
        import net.minecraft.util.ResourceLocation;
        public interface IResourceManager {
            java.util.Set<String> getResourceDomains();
            java.util.List<IResource> getAllResources(ResourceLocation id) throws java.io.IOException;
            IResource getResource(ResourceLocation id) throws java.io.IOException;
        }
    ''',
    f'{AUDIO}.SoundHandler': '''
        public class SoundHandler {
            public void onResourceManagerReload(net.minecraft.client.resources.IResourceManager resources) {}
        }
    ''',
    f'{AUDIO}.SoundManager': 'public class SoundManager { public boolean loaded; }',
    f'{MOD}.boot.SoundReloadBridge': f'''
        public final class SoundReloadBridge {{
            public static boolean isSoundSystemLoaded({AUDIO}.SoundManager manager) {{ return manager.loaded; }}
        }}
    ''',
    f'{MOD}.config.Config': '''
        public final class Config {
            public static final Log LOG = new Log();
            public static class Log { public void info(String message) {} }
        }
    ''',
    'org.apache.commons.io.IOUtils': '''
        public final class IOUtils {
            public static void closeQuietly(java.io.Closeable stream) {
                try { if (stream != null) stream.close(); } catch (java.io.IOException ignored) {}
            }
        }
    ''',
    'org.spongepowered.asm.mixin.Final': 'public @interface Final {}',
    'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    f'{INJECTION}.At': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface At { String value(); String target() default ""; }
    ''',
    f'{INJECTION}.Redirect': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Redirect {
            String[] method(); At at(); int require() default -1; int allow() default -1;
        }
    ''',
    f'{INJECTION}.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String method(); At at(); boolean cancellable() default false; }
    ''',
    f'{INJECTION}.callback.CallbackInfo': '''
        public final class CallbackInfo {
            public boolean cancelled;
            public void cancel() { cancelled = true; }
        }
    ''',
    f'{AUDIO}.Sound': '''
        import net.minecraft.util.ResourceLocation;
        public final class Sound {
            public enum Type { FILE, SOUND_EVENT }
            private final String name;
            private final Type type;
            Sound(String name, Type type) { this.name = name; this.type = type; }
            public Type getType() { return type; }
            public ResourceLocation getSoundAsOggLocation() {
                String id = new ResourceLocation(name).toString();
                int colon = id.indexOf(':');
                return new ResourceLocation(id.substring(0, colon), "sounds/" + id.substring(colon + 1) + ".ogg");
            }
        }
    ''',
    f'{AUDIO}.SoundList': '''
        public final class SoundList {
            private final java.util.List<Sound> sounds;
            SoundList(java.util.List<Sound> sounds) { this.sounds = sounds; }
            public java.util.List<Sound> getSounds() { return sounds; }
        }
    ''',
    f'{AUDIO}.SoundListSerializer': '''
        import java.lang.reflect.Type;
        import java.util.ArrayList;
        import java.util.List;
        import com.google.gson.*;
        public final class SoundListSerializer implements JsonDeserializer<SoundList> {
            public SoundList deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
                List<Sound> sounds = new ArrayList<>();
                for (JsonElement entry : json.getAsJsonObject().getAsJsonArray("sounds")) {
                    if (entry.isJsonPrimitive()) {
                        sounds.add(new Sound(entry.getAsString(), Sound.Type.FILE));
                    } else {
                        JsonObject sound = entry.getAsJsonObject();
                        String typeName = sound.get("type").getAsString();
                        if (!"event".equals(typeName) && !"file".equals(typeName)) {
                            throw new NullPointerException("Invalid type"); // Vanilla's Validate.notNull.
                        }
                        sounds.add(new Sound(sound.get("name").getAsString(),
                            "event".equals(typeName) ? Sound.Type.SOUND_EVENT : Sound.Type.FILE));
                    }
                }
                return new SoundList(sounds);
            }
        }
    ''',
    'check.SoundReloadCheck': r'''
        import java.io.*;
        import java.lang.reflect.*;
        import java.nio.charset.StandardCharsets;
        import java.util.*;
        import dev.froyln.liteoptimizer.boot.SoundReloadOptimizer;
        import dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload.SoundHandlerFastReloadMixin;
        import net.minecraft.client.audio.*;
        import net.minecraft.client.resources.*;
        import net.minecraft.util.ResourceLocation;
        import org.spongepowered.asm.mixin.injection.Inject;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

        public final class SoundReloadCheck extends SoundHandlerFastReloadMixin {
            static final ResourceLocation JSON = new ResourceLocation("demo", "sounds.json");
            static final ResourceLocation OGG = new ResourceLocation("demo", "sounds/voices/new.ogg");
            static final ResourceLocation STRING_OGG = new ResourceLocation("demo", "sounds/voices/other.ogg");
            static final ResourceLocation EVENT_AS_OGG = new ResourceLocation("demo", "sounds/alias.ogg");
            static final Pack DEFINITIONS = new Pack("definitions");
            static final Pack AUDIO = new Pack("audio-only");
            static final Pack OTHER = new Pack("other-audio-only");
            static {
                DEFINITIONS.put(JSON, ("{\"test\":{\"sounds\":[{\"name\":\"demo:voices/new\",\"type\":\"file\"},"
                    + "\"demo:voices/other\",{\"name\":\"demo:alias\",\"type\":\"event\"}]}}").getBytes(StandardCharsets.UTF_8));
                AUDIO.put(OGG, new byte[]{1});
                OTHER.put(STRING_OGG, new byte[]{2});
            }
            static final class Pack extends HashMap<ResourceLocation, byte[]> {
                final String name;
                Pack(String name) { this.name = name; }
            }
            static final class Manager implements IResourceManager {
                final List<Pack> packs = new ArrayList<>(Collections.singletonList(DEFINITIONS));
                ResourceLocation fail;
                int open, doubleCloses;
                boolean failRead, fatalRead, secondDefinition;
                public Set<String> getResourceDomains() { return Collections.singleton("demo"); }
                private IResource resource(Pack pack, ResourceLocation id, boolean first) {
                    final InputStream bytes = new ByteArrayInputStream(pack.get(id));
                    final InputStream in = new FilterInputStream(bytes) {
                        boolean closed;
                        public int read(byte[] b, int off, int len) throws IOException {
                            if (first && fatalRead) throw new AssertionError("fatal definition read");
                            if (first && failRead) throw new IOException("definition read failed");
                            return super.read(b, off, len);
                        }
                        public void close() throws IOException {
                            if (closed) doubleCloses++;
                            closed = true;
                            super.close();
                        }
                    };
                    open++;
                    return new IResource() {
                        boolean closed;
                        public String getResourcePackName() { return pack.name; }
                        public InputStream getInputStream() { return in; }
                        public void close() throws IOException {
                            if (!closed) { closed = true; open--; in.close(); }
                        }
                    };
                }
                public List<IResource> getAllResources(ResourceLocation id) throws IOException {
                    if (id.equals(fail)) throw new IOException("definition lookup failed");
                    List<IResource> found = new ArrayList<>();
                    for (Pack pack : packs) if (pack.containsKey(id)) found.add(resource(pack, id, found.isEmpty()));
                    if (secondDefinition && id.equals(JSON)) found.add(resource(DEFINITIONS, id, false));
                    if (found.isEmpty()) throw new FileNotFoundException(id.toString());
                    return found;
                }
                public IResource getResource(ResourceLocation id) throws IOException {
                    if (id.equals(EVENT_AS_OGG)) throw new IOException("event reference is not an OGG dependency");
                    if (id.equals(fail)) throw new IOException("audio lookup failed");
                    for (int i = packs.size() - 1; i >= 0; i--) {
                        Pack pack = packs.get(i);
                        if (pack.containsKey(id)) return resource(pack, id, false);
                    }
                    throw new FileNotFoundException(id.toString());
                }
                boolean available(ResourceLocation id) {
                    try (IResource sound = getResource(id)) { return sound.getInputStream() != null; }
                    catch (IOException e) { return false; }
                }
            }
            final Manager resources = new Manager();
            final SoundManager sound = new SoundManager();
            final Method hook;
            final Method commitHook;
            int registrations;
            boolean playable, stringPlayable;
            SoundReloadCheck() throws Exception {
                SoundReloadOptimizer.invalidate();
                SoundHandler.class.getMethod("onResourceManagerReload", IResourceManager.class);
                hook = SoundHandlerFastReloadMixin.class.getDeclaredMethod("liteoptimizer$skipUnchangedSoundReload",
                    IResourceManager.class, CallbackInfo.class);
                Inject injection = hook.getAnnotation(Inject.class);
                expect(injection.method().equals("onResourceManagerReload") && injection.at().value().equals("HEAD")
                    && injection.cancellable(), "not the cancellable reload HEAD hook");
                hook.setAccessible(true);
                commitHook = SoundHandlerFastReloadMixin.class.getDeclaredMethod("liteoptimizer$commitSoundReload",
                    IResourceManager.class, CallbackInfo.class);
                Inject commitInjection = commitHook.getAnnotation(Inject.class);
                expect(commitInjection.method().equals("onResourceManagerReload") && commitInjection.at().value().equals("RETURN")
                    && !commitInjection.cancellable(), "not the reload RETURN commit hook");
                commitHook.setAccessible(true);
                Field manager = SoundHandlerFastReloadMixin.class.getDeclaredField("sndManager");
                manager.setAccessible(true);
                manager.set(this, sound);
            }
            void reload(boolean cancelled, int count, boolean file, boolean string, String message) throws Exception {
                reload(cancelled, count, file, string, true, message);
            }
            void reload(boolean cancelled, int count, boolean file, boolean string, boolean commit, String message) throws Exception {
                CallbackInfo callback = new CallbackInfo();
                hook.invoke(this, resources, callback);
                if (!callback.cancelled) {
                    registrations++;
                    // Model vanilla's registration after the HEAD hook; test the hook, not audio playback.
                    playable = !JSON.equals(resources.fail) && resources.available(OGG);
                    stringPlayable = !JSON.equals(resources.fail) && resources.available(STRING_OGG);
                    if (commit) {
                        commitHook.invoke(this, resources, callback);
                    }
                }
                expect(callback.cancelled == cancelled && registrations == count && playable == file
                    && stringPlayable == string && resources.open == 0, message + " (cancelled=" + callback.cancelled
                    + ", registrations=" + registrations + ", playable=" + playable + ", stringPlayable="
                    + stringPlayable + ", open=" + resources.open + ")");
            }
            static void expect(boolean condition, String message) {
                if (!condition) throw new AssertionError(message);
            }
            static void assertReadFailure(boolean fatal) throws Exception {
                SoundReloadCheck check = new SoundReloadCheck();
                check.resources.secondDefinition = true;
                check.resources.fatalRead = fatal;
                check.resources.failRead = !fatal;
                CallbackInfo callback = new CallbackInfo();
                boolean propagated = false;
                try {
                    check.hook.invoke(check, check.resources, callback);
                } catch (InvocationTargetException e) {
                    if (!(e.getCause() instanceof AssertionError)
                        || !"fatal definition read".equals(e.getCause().getMessage())) throw e;
                    propagated = true;
                }
                expect(propagated == fatal && !callback.cancelled && check.resources.open == 0
                    && check.resources.doubleCloses == 0, "read failure: fatal=" + fatal + ", propagated="
                    + propagated + ", cancelled=" + callback.cancelled + ", open=" + check.resources.open
                    + ", double closes=" + check.resources.doubleCloses);
            }
            public static void main(String[] args) throws Exception {
                if (args.length != 0) {
                    if (args[0].equals("invalid-type")) {
                        SoundReloadCheck check = new SoundReloadCheck();
                        byte[] valid = DEFINITIONS.get(JSON);
                        DEFINITIONS.put(JSON, new String(valid, StandardCharsets.UTF_8)
                            .replace("\"type\":\"file\"", "\"type\":\"unknown\"").getBytes(StandardCharsets.UTF_8));
                        check.reload(false, 1, false, false, "invalid sound type must fall back to vanilla");
                    } else {
                        assertReadFailure(args[0].equals("fatal"));
                    }
                    return;
                }
                SoundReloadCheck check = new SoundReloadCheck();
                check.reload(false, 1, false, false, "initial missing files must take vanilla registration");
                check.sound.loaded = true;
                check.reload(true, 1, false, false, "stable missing files must keep the fast path");
                check.resources.packs.add(AUDIO);
                check.reload(false, 2, true, false, "unchanged sounds.json with newly available OGG must take vanilla registration");
                check.reload(true, 2, true, false, "stable available file must keep the fast path");
                check.resources.packs.add(OTHER);
                check.reload(false, 3, true, true, "newly available string-form sound must take vanilla registration");
                check.resources.packs.remove(AUDIO);
                check.reload(false, 4, false, true, "removed file must take vanilla registration");
                check.resources.fail = STRING_OGG;
                check.reload(false, 5, false, false, "audio probe I/O failure must fall back");
                check.resources.fail = null;
                check.reload(false, 6, false, true, "audio probe I/O failure must invalidate the snapshot");
                check.reload(true, 6, false, true, "successful reload must restore the fast path");
                check.resources.fail = JSON;
                check.reload(false, 7, false, false, "definition I/O failure must fall back");
                check.resources.fail = null;
                check.reload(false, 8, false, true, "definition I/O failure must invalidate the snapshot");
                byte[] oldDefinition = DEFINITIONS.get(JSON);
                byte[] changedDefinition = Arrays.copyOf(oldDefinition, oldDefinition.length + 1);
                changedDefinition[oldDefinition.length] = '\n';
                DEFINITIONS.put(JSON, changedDefinition);
                check.reload(false, 9, false, true, "changed definition bytes must take vanilla registration");
                check.sound.loaded = false;
                check.reload(false, 10, false, true, "unloaded sound engine must take vanilla registration");
                check.sound.loaded = true;
                Pack replacement = new Pack("replacement");
                replacement.put(STRING_OGG, new byte[]{3});
                check.resources.packs.add(replacement);
                check.reload(false, 11, false, true, "changed audio provider must refresh cached sounds");
                check.reload(true, 11, false, true, "stable replacement must keep the fast path");
                check.resources.packs.remove(replacement);
                check.reload(false, 12, false, true, "restoring the previous audio provider must reload");
                Pack throwingPack = new Pack("after-throw");
                throwingPack.put(OGG, new byte[]{4});
                check.resources.packs.add(throwingPack);
                check.reload(false, 13, true, true, false, "failed reload skips RETURN hook");
                check.reload(false, 14, true, true, true, "failed reload must not commit fingerprint");
                check.reload(true, 14, true, true, true, "subsequent successful reload restores fast path");
            }
        }
    ''',
}


def main():
    gson_cache = Path.home() / '.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson/2.8.0'
    gson = Path(os.environ['GSON_JAR']).resolve() if 'GSON_JAR' in os.environ else next(
        gson_cache.glob('*/gson-2.8.0.jar'), None)
    if gson is None or not gson.is_file():
        raise SystemExit('Set GSON_JAR to a Gson 2.8.0 jar (no Gradle invocation is needed).')
    with tempfile.TemporaryDirectory(prefix='sound-reload-') as tmp:
        scratch = Path(tmp)
        sources = [ROOT / 'src/main/java' / (name.replace('.', '/') + '.java') for name in (
            f'{MOD}.boot.SoundReloadOptimizer', f'{MIXIN}.SoundHandlerFastReloadMixin')]
        for name, declaration in STUBS.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}', encoding='utf-8')
            sources.append(path)
        compile_result = subprocess.run(['javac', '-cp', str(gson), '-d', tmp, *sources], cwd=scratch)
        if compile_result.returncode:
            raise SystemExit(compile_result.returncode)
        failures = []
        for scenario in ([], ['io'], ['fatal'], ['invalid-type']):
            result = subprocess.run(['java', '-cp', f'{tmp}{os.pathsep}{gson}', 'check.SoundReloadCheck', *scenario],
                                    cwd=scratch, capture_output=True, text=True)
            if (result.returncode, result.stdout, result.stderr) != (0, '', ''):
                failures.append(f'{scenario or "availability"}: JVM exit {result.returncode}, '
                                f'stdout={result.stdout!r}\n{result.stderr}')
        if failures:
            raise SystemExit('\n'.join(failures))
    print('Sound reload: 22 HEAD/RETURN-hook checks passed (JVM exit 0, no stdout or stderr)')


if __name__ == '__main__':
    main()
