#!/usr/bin/env python3
"""Run real GPU cleanup hooks with an isolated Minecraft/GL fixture (Java 8 on PATH)."""
from pathlib import Path
import subprocess
import tempfile

SOURCE = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer'
MOD = 'dev.froyln.liteoptimizer'
HOOKS = MOD + '.mixin.memory.gpu_resource_cleanup'
MIXIN = 'org.spongepowered.asm.mixin'
INJECTION = MIXIN + '.injection'
RENDERER = 'net.minecraft.client.renderer'
TEXTURE = RENDERER + '.texture'
SOURCES = {
    MIXIN + '.Mixin': 'public @interface Mixin { Class<?>[] value() default {}; String[] targets() default {}; }',
    MIXIN + '.Shadow': 'public @interface Shadow {}',
    INJECTION + '.ModifyArg': 'public @interface ModifyArg { String method(); int index(); At at(); }',
    INJECTION + '.At': 'public @interface At { String value(); String target() default ""; }',
    **{INJECTION + '.' + annotation: '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface %s { String method(); At at(); }
    ''' % annotation for annotation in ('Inject', 'Redirect')},
    INJECTION + '.callback.CallbackInfo': 'public class CallbackInfo {}',
    INJECTION + '.callback.CallbackInfoReturnable': '''
        public class CallbackInfoReturnable<T> extends CallbackInfo {
            private final int value;
            public CallbackInfoReturnable(int value) { this.value = value; }
            public int getReturnValueI() { return value; }
        }
    ''',
    'net.minecraft.util.ResourceLocation': 'public class ResourceLocation {}',
    MIXIN + '.gen.Accessor': 'public @interface Accessor { String value(); }',
    RENDERER + '.BannerTextures': 'public class BannerTextures { public static class Cache {} }',
    TEXTURE + '.LayeredColorMaskTexture': 'public class LayeredColorMaskTexture extends AbstractTexture {}',
    TEXTURE + '.DynamicTexture': 'public class DynamicTexture extends AbstractTexture {}',
    'net.minecraft.client.gui.MapItemRenderer': 'public class MapItemRenderer {}',
    'net.minecraft.client.gui.GuiMainMenu': 'public class GuiMainMenu {}',
    'net.minecraft.client.gui.GuiScreen': 'public class GuiScreen { public net.minecraft.client.Minecraft mc = new net.minecraft.client.Minecraft(); }',
    'net.minecraft.client.Minecraft': '''
        import net.minecraft.client.renderer.texture.TextureManager;
        public class Minecraft {
            final TextureManager textures = new TextureManager();
            public TextureManager getTextureManager() { return textures; }
        }
    ''',
    'net.minecraft.client.shader.Framebuffer': 'public class Framebuffer {}',
    MOD + '.config.Config': '''
        import java.util.ArrayList;
        import java.util.List;
        public class Config {
            public static final Config LOG = new Config();
            public static final List<String> REAP = new ArrayList<>();
            public void debug(String msg, int freed, long total) { REAP.add(freed + "/" + total); }
        }
    ''',
    RENDERER + '.OpenGlHelper': '''
        import fixture.GpuCheck;
        public class OpenGlHelper {
            public static boolean framebufferSupported = true;
            public static boolean fboEnable = true;
            public static boolean isFramebufferEnabled() { return framebufferSupported && fboEnable; }
            public static void glDeleteRenderbuffers(int id) {
                if (framebufferSupported) GpuCheck.delete("rbo", id);
            }
            public static void glDeleteFramebuffers(int id) {
                if (framebufferSupported) GpuCheck.delete("fbo", id);
            }
            public static void glDeleteBuffers(int id) { GpuCheck.delete("vbo", id); }
        }
    ''',
    TEXTURE + '.ITickable': 'public interface ITickable {}',
    TEXTURE + '.ITextureObject': 'public interface ITextureObject { int getGlTextureId(); }',
    TEXTURE + '.TextureUtil': '''
        import fixture.GpuCheck;
        public class TextureUtil {
            public static final AbstractTexture MISSING_TEXTURE = new DynamicTexture();
            public static void deleteTexture(int id) { GpuCheck.delete("tex", id); }
        }
    ''',
    TEXTURE + '.AbstractTexture': f'''
        import fixture.GpuCheck;
        import {HOOKS}.AbstractTextureCleanupMixin;
        import {INJECTION}.callback.*;
        public class AbstractTexture extends AbstractTextureCleanupMixin implements ITextureObject {{
            public AbstractTexture() {{ glTextureId = -1; }}
            public int getGlTextureId() {{
                if (glTextureId == -1) glTextureId = GpuCheck.allocateTexture();
                GpuCheck.inject(AbstractTextureCleanupMixin.class, this, "getGlTextureId", "RETURN",
                    new CallbackInfoReturnable<Integer>(glTextureId));
                return glTextureId;
            }}
            public void deleteGlTexture() {{
                GpuCheck.inject(AbstractTextureCleanupMixin.class, this, "deleteGlTexture", "HEAD",
                    new CallbackInfo());
                if (glTextureId != -1) {{
                    TextureUtil.deleteTexture(glTextureId);
                    glTextureId = -1;
                }}
            }}
        }}
    ''',
    TEXTURE + '.TextureManager': f'''
        import java.util.*;
        import fixture.GpuCheck;
        import net.minecraft.util.ResourceLocation;
        import {HOOKS}.TextureManagerLeakMixin;
        public class TextureManager extends TextureManagerLeakMixin implements {HOOKS}.TextureMapAccessor {{
            private final List<ITickable> ticks = new ArrayList<>();
            public List<ITickable> liteoptimizer$getTickables() {{ return ticks; }}
            public Map<ResourceLocation, ITextureObject> liteoptimizer$getTextures() {{ return textures; }}
            private final Map<ResourceLocation, ITextureObject> textures = new HashMap<>();
            public ITextureObject getTexture(ResourceLocation key) {{ return textures.get(key); }}
            public void loadTexture(ResourceLocation key, ITextureObject texture) {{
                GpuCheck.redirect(this, "loadTexture", "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
                    () -> textures.put(key, texture), textures, key, texture);
            }}
            public void deleteTexture(ResourceLocation key) {{
                ITextureObject texture = (ITextureObject) GpuCheck.redirect(this, "deleteTexture",
                    "Lnet/minecraft/client/renderer/texture/TextureManager;getTexture(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraft/client/renderer/texture/ITextureObject;",
                    () -> getTexture(key), this, key);
                if (texture != null) TextureUtil.deleteTexture(texture.getGlTextureId());
            }}
        }}
    ''',
    'fixture.GpuCheck': '''
        import java.lang.reflect.*;
        import java.util.*;
        import java.util.function.Supplier;
        import net.minecraft.client.renderer.OpenGlHelper;
        import net.minecraft.client.renderer.texture.*;
        import net.minecraft.util.ResourceLocation;
        import org.spongepowered.asm.mixin.injection.*;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
        import dev.froyln.liteoptimizer.config.Config;
        import dev.froyln.liteoptimizer.memory.GpuResourceTracker.Handle;
        import dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup.*;

        public class GpuCheck {
            private static final List<String> deletes = new ArrayList<>();
            private static final Set<String> live = new TreeSet<>();
            private static final Thread render = Thread.currentThread();
            private static int nextTexture = 41;
            private static final ResourceLocation KEY = new ResourceLocation();

            public static int allocateTexture() { int id = nextTexture++; allocate("tex", id); return id; }
            private static void allocate(String kind, int id) {
                if (!live.add(kind + id)) throw new AssertionError("already allocated: " + kind + id);
            }
            public static void delete(String kind, int id) {
                if (Thread.currentThread() != render) throw new AssertionError("off-thread GL deletion");
                deletes.add(kind + id);
                live.remove(kind + id);
            }
            private static void expect(Object expected, Object actual) {
                if (!expected.equals(actual)) throw new AssertionError("expected " + expected + ", got " + actual);
            }
            private static void state(String calls, String allocated, String reaped) {
                String expected = calls + " / " + allocated + " / " + reaped;
                expect(expected, deletes + " / " + live + " / " + Config.REAP);
            }
            private static Object invoke(Method hook, Object owner, Object... args) {
                try {
                    hook.setAccessible(true);
                    return hook.invoke(owner, args);
                } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
            }
            public static void inject(Class<?> type, Object owner, String method, String at, Object... args) {
                for (Method hook : type.getDeclaredMethods()) {
                    Inject i = hook.getAnnotation(Inject.class);
                    if (i != null && i.method().equals(method) && i.at().value().equals(at)) invoke(hook, owner, args);
                }
            }
            public static Object redirect(TextureManager owner, String method, String target,
                                          Supplier<Object> vanilla, Object... args) {
                for (Method hook : TextureManagerLeakMixin.class.getDeclaredMethods()) {
                    Redirect r = hook.getAnnotation(Redirect.class);
                    if (r != null && r.method().equals(method) && r.at().value().equals("INVOKE")
                        && r.at().target().equals(target)) return invoke(hook, owner, args);
                }
                return vanilla.get();
            }
            // Force only the reference-queue event, not GL deletion, so tests never rely on GC timing.
            private static List<Handle> handles(Class<?> type, Object owner) throws Exception {
                List<Handle> found = new ArrayList<>();
                for (Field field : type.getDeclaredFields()) {
                    if (field.getType() != Handle.class) continue;
                    field.setAccessible(true);
                    Handle handle = (Handle) field.get(owner);
                    if (handle != null) found.add(handle);
                }
                return found;
            }
            private static void orphan(List<Handle> handles) { handles.forEach(Handle::enqueue); }
            private static void drain() {
                inject(MinecraftGpuDrainMixin.class, new MinecraftGpuDrainMixin() {}, "runGameLoop", "HEAD",
                    new CallbackInfo());
            }
            private static void reuse(String scenario) throws Exception {
                TextureManager manager = new TextureManager();
                AbstractTexture old = new AbstractTexture(), replacement = new AbstractTexture();
                int id = old.getGlTextureId();
                List<Handle> oldHandles = handles(AbstractTextureCleanupMixin.class, old);
                expect(1, oldHandles.size());
                manager.loadTexture(KEY, old);
                manager.deleteTexture(KEY);
                expect(old, manager.getTexture(KEY));
                state("[tex41]", "[]", "[]");

                nextTexture = id;
                AbstractTexture reused = scenario.equals("replacement-reuse") ? replacement : new AbstractTexture();
                expect(id, reused.getGlTextureId());
                if (reused != replacement) expect(42, replacement.getGlTextureId());
                if (scenario.equals("texture-orphan")) {
                    orphan(oldHandles);
                    drain();
                }
                manager.loadTexture(KEY, replacement);
                expect(replacement, manager.getTexture(KEY));
                if (!scenario.equals("texture-orphan")) orphan(oldHandles);
                drain();
                state("[tex41]", reused == replacement ? "[tex41]" : "[tex41, tex42]", "[]");
            }
            private static void missingDelete() {
                TextureManager manager = new TextureManager();
                manager.loadTexture(KEY, TextureUtil.MISSING_TEXTURE);
                int id = TextureUtil.MISSING_TEXTURE.getGlTextureId();
                manager.deleteTexture(KEY);
                expect(id, TextureUtil.MISSING_TEXTURE.getGlTextureId());
                state("[]", "[tex41]", "[]");
            }
            private static void sharedReplacement() {
                TextureManager manager = new TextureManager();
                ResourceLocation alias = new ResourceLocation();
                AbstractTexture shared = new AbstractTexture();
                int id = shared.getGlTextureId();
                manager.loadTexture(KEY, shared);
                manager.loadTexture(alias, shared);
                manager.loadTexture(KEY, new AbstractTexture());
                expect(id, manager.getTexture(alias).getGlTextureId());
                state("[]", "[tex41]", "[]");
                manager.loadTexture(alias, new AbstractTexture());
                state("[tex41]", "[]", "[]");
            }
            private static void replacement() throws Exception {
                TextureManager manager = new TextureManager();
                AbstractTexture old = new AbstractTexture(), replacement = new AbstractTexture();
                old.getGlTextureId();
                List<Handle> oldHandles = handles(AbstractTextureCleanupMixin.class, old);
                replacement.getGlTextureId();
                manager.loadTexture(KEY, old);
                manager.loadTexture(KEY, old);
                state("[]", "[tex41, tex42]", "[]");
                manager.loadTexture(KEY, replacement);
                manager.loadTexture(KEY, replacement);
                orphan(oldHandles);
                drain();
                expect(replacement, manager.getTexture(KEY));
                state("[tex41]", "[tex42]", "[]");
            }
            private static void nonAbstractDelete() {
                TextureManager manager = new TextureManager();
                ITextureObject texture = () -> 7;
                allocate("tex", 7);
                manager.deleteTexture(KEY);
                manager.loadTexture(KEY, texture);
                manager.deleteTexture(KEY);
                expect(texture, manager.getTexture(KEY));
                state("[tex7]", "[]", "[]");
            }
            private static class Frame extends FramebufferCleanupMixin {
                Frame() { framebufferObject = framebufferTexture = depthBuffer = -1; }
                void create() {
                    if (OpenGlHelper.isFramebufferEnabled()) {
                        framebufferObject = 11; framebufferTexture = 12; depthBuffer = 13;
                        allocate("fbo", 11); allocate("tex", 12); allocate("rbo", 13);
                    }
                    inject(FramebufferCleanupMixin.class, this, "createFramebuffer", "RETURN", 1, 1, new CallbackInfo());
                }
                void delete() {
                    inject(FramebufferCleanupMixin.class, this, "deleteFramebuffer", "HEAD", new CallbackInfo());
                    if (OpenGlHelper.isFramebufferEnabled()) {
                        if (depthBuffer >= 0) { OpenGlHelper.glDeleteRenderbuffers(depthBuffer); depthBuffer = -1; }
                        if (framebufferTexture >= 0) { TextureUtil.deleteTexture(framebufferTexture); framebufferTexture = -1; }
                        if (framebufferObject >= 0) { OpenGlHelper.glDeleteFramebuffers(framebufferObject); framebufferObject = -1; }
                    }
                    inject(FramebufferCleanupMixin.class, this, "deleteFramebuffer", "RETURN", new CallbackInfo());
                }
            }
            private static void frame(String scenario) throws Exception {
                Frame frame = new Frame();
                if (scenario.equals("unsupported")) OpenGlHelper.framebufferSupported = false;
                frame.create();
                List<Handle> registered = handles(FramebufferCleanupMixin.class, frame);
                if (scenario.equals("unsupported")) {
                    expect(0, registered.size());
                    frame.delete();
                    drain();
                    state("[]", "[]", "[]");
                    return;
                }
                expect(3, registered.size());
                switch (scenario) {
                    case "disabled-explicit-orphan":
                        OpenGlHelper.fboEnable = false;
                        frame.delete();
                        state("[]", "[fbo11, rbo13, tex12]", "[]");
                        // A disabled vanilla delete leaves its ids unchanged and must not cancel ownership.
                        expect(Arrays.asList(11, 12, 13), Arrays.asList(frame.framebufferObject, frame.framebufferTexture, frame.depthBuffer));
                        // fall through to the same render-thread drain
                    case "disabled-orphan":
                    case "enabled-orphan":
                        OpenGlHelper.fboEnable = scenario.equals("enabled-orphan");
                        orphan(registered);
                        drain();
                        Collections.sort(deletes); // ReferenceQueue ordering is unspecified.
                        state("[fbo11, rbo13, tex12]", "[]", "[3/3]");
                        break;
                    case "enabled-explicit":
                        frame.delete();
                        frame.delete();
                        orphan(registered);
                        drain();
                        expect(Arrays.asList(-1, -1, -1), Arrays.asList(frame.framebufferObject, frame.framebufferTexture, frame.depthBuffer));
                        state("[rbo13, tex12, fbo11]", "[]", "[]");
                        break;
                    default: throw new AssertionError(scenario);
                }
                int count = deletes.size();
                drain();
                OpenGlHelper.fboEnable = true;
                drain();
                expect(count, deletes.size());
            }
            static void counters() throws Exception {
                MapTextureNameMixin instance = new MapTextureNameMixin() {};
                Method name = MapTextureNameMixin.class.getDeclaredMethod("liteoptimizer$mapTextureName", String.class);
                Map<String, Integer> counters = new HashMap<>();
                Set<String> locations = new HashSet<>();
                for (int i = 0; i < 1000; i++) {
                    String base = (String) invoke(name, instance, "map/map_" + i);
                    locations.add(base + "_" + counters.merge(base, 1, Integer::sum));
                }
                expect(1, counters.size());
                expect(1000, locations.size());
            }
            static void tickables() {
                class Animated extends AbstractTexture implements ITickable {}
                TextureManager manager = new TextureManager();
                List<ITickable> ticks = manager.liteoptimizer$getTickables();
                ResourceLocation alias = new ResourceLocation();
                for (int i = 0; i < 100; i++) {
                    Animated texture = new Animated();
                    for (ResourceLocation key : new ResourceLocation[]{KEY, alias, KEY}) {
                        manager.loadTexture(key, texture);
                        redirect(manager, "loadTickableTexture", "Ljava/util/List;add(Ljava/lang/Object;)Z",
                                () -> ticks.add(texture), ticks, texture);
                    }
                    manager.loadTexture(KEY, new AbstractTexture());
                    expect(1, ticks.size());
                    if (ticks.get(0) != texture) throw new AssertionError("wrong tick target");
                    manager.loadTexture(alias, new AbstractTexture());
                    expect(0, ticks.size());
                }
            }
            static void maps() throws Exception {
                TextureManager manager = new TextureManager();
                MapItemRendererMixin renderer = new MapItemRendererMixin() {};
                Method release = MapItemRendererMixin.class.getDeclaredMethod("liteoptimizer$releaseMapTexture",
                        TextureManager.class, ResourceLocation.class);
                ResourceLocation alias = new ResourceLocation();
                class AnimatedMap extends DynamicTexture implements ITickable {}
                List<ITickable> ticks = manager.liteoptimizer$getTickables();
                for (int i = 0; i < 100; i++) {
                    AnimatedMap texture = new AnimatedMap();
                    ticks.add(texture);
                    texture.getGlTextureId();
                    manager.loadTexture(KEY, texture);
                    manager.loadTexture(alias, texture);
                    invoke(release, renderer, manager, KEY);
                    if (manager.getTexture(KEY) != null) throw new AssertionError("map pixels retained");
                    expect(1, live.size());
                    expect(1, ticks.size());
                    invoke(release, renderer, manager, alias);
                    expect(0, live.size());
                    expect(0, ticks.size());
                    expect(0, manager.liteoptimizer$getTextures().size());
                }
                expect(100, deletes.size());
                manager.loadTexture(KEY, TextureUtil.MISSING_TEXTURE);
                int missing = TextureUtil.MISSING_TEXTURE.getGlTextureId();
                invoke(release, renderer, manager, KEY);
                expect(missing, TextureUtil.MISSING_TEXTURE.getGlTextureId());
                expect(0, manager.liteoptimizer$getTextures().size());
            }
            static void patterns() throws Exception {
                TextureManager manager = new TextureManager();
                BannerTextureMixin renderer = new BannerTextureMixin() {};
                Method release = BannerTextureMixin.class.getDeclaredMethod("liteoptimizer$releasePattern",
                        TextureManager.class, ResourceLocation.class);
                ResourceLocation alias = new ResourceLocation();
                for (int i = 0; i < 100; i++) {
                    LayeredColorMaskTexture texture = new LayeredColorMaskTexture();
                    texture.getGlTextureId();
                    manager.loadTexture(KEY, texture);
                    manager.loadTexture(alias, texture);
                    invoke(release, renderer, manager, KEY);
                    if (manager.getTexture(KEY) != null) throw new AssertionError("pattern layers retained");
                    expect(1, live.size());
                    invoke(release, renderer, manager, alias);
                    expect(0, live.size());
                    expect(0, manager.liteoptimizer$getTextures().size());
                }
                expect(100, deletes.size());
                manager.loadTexture(KEY, TextureUtil.MISSING_TEXTURE);
                int missing = TextureUtil.MISSING_TEXTURE.getGlTextureId();
                invoke(release, renderer, manager, KEY);
                expect(missing, TextureUtil.MISSING_TEXTURE.getGlTextureId());
                expect(0, manager.liteoptimizer$getTextures().size());
            }
            static void menu() throws Exception {
                MenuBackgroundMixin menu = new MenuBackgroundMixin() {};
                TextureManager manager = menu.mc.getTextureManager();
                Field viewport = MenuBackgroundMixin.class.getDeclaredField("viewportTexture");
                Field key = MenuBackgroundMixin.class.getDeclaredField("backgroundTexture");
                viewport.setAccessible(true);
                key.setAccessible(true);
                for (int i = 0; i < 100; i++) {
                    DynamicTexture texture = new DynamicTexture();
                    texture.getGlTextureId();
                    viewport.set(menu, texture);
                    key.set(menu, KEY);
                    manager.loadTexture(KEY, texture);
                    if (i == 99) manager.loadTexture(new ResourceLocation(), texture);
                    if (i % 2 == 0) inject(MenuBackgroundMixin.class, menu, "initGui", "HEAD", new CallbackInfo());
                    inject(MenuBackgroundMixin.class, menu, "onGuiClosed", "RETURN", new CallbackInfo());
                    if (manager.getTexture(KEY) != null || viewport.get(menu) != null)
                        throw new AssertionError("menu background retained");
                }
                expect(99, deletes.size());
                expect(1, live.size());
                DynamicTexture stale = new DynamicTexture();
                DynamicTexture replacement = new DynamicTexture();
                stale.getGlTextureId();
                replacement.getGlTextureId();
                viewport.set(menu, stale);
                key.set(menu, KEY);
                manager.loadTexture(KEY, replacement);
                inject(MenuBackgroundMixin.class, menu, "onGuiClosed", "RETURN", new CallbackInfo());
                if (viewport.get(menu) != null || key.get(menu) != null)
                    throw new AssertionError("stale menu background fields retained");
                if (manager.getTexture(KEY) != replacement)
                    throw new AssertionError("replacement texture removed");
                expect(99, deletes.size());
                expect(3, live.size());
            }
            static void zeroHandle() throws Exception {
                expect(true, dev.froyln.liteoptimizer.memory.GpuResourceTracker.track(
                    new Object(), dev.froyln.liteoptimizer.memory.GpuResourceTracker.KIND_TEXTURE, 0) == null);
                AbstractTexture zeroTex = new AbstractTexture();
                Field texId = AbstractTextureCleanupMixin.class.getDeclaredField("glTextureId");
                texId.setAccessible(true);
                texId.setInt(zeroTex, 0);
                inject(AbstractTextureCleanupMixin.class, zeroTex, "getGlTextureId", "RETURN",
                    new org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Integer>(0));
                expect(0, handles(AbstractTextureCleanupMixin.class, zeroTex).size());
                Frame zeroFrame = new Frame();
                zeroFrame.framebufferObject = zeroFrame.framebufferTexture = zeroFrame.depthBuffer = 0;
                inject(FramebufferCleanupMixin.class, zeroFrame, "createFramebuffer", "RETURN", 1, 1, new CallbackInfo());
                expect(0, handles(FramebufferCleanupMixin.class, zeroFrame).size());
                drain();
                state("[]", "[]", "[]");
            }
            // A texture deleted behind its owner's back: its ID now belongs to someone else, tracked or not.
            static void stolenId() throws Exception {
                for (boolean tracked : new boolean[]{true, false}) {
                    AbstractTexture old = new AbstractTexture(), next = new AbstractTexture();
                    int id = old.getGlTextureId();
                    List<Handle> oldHandles = handles(AbstractTextureCleanupMixin.class, old);
                    live.remove("tex" + id);
                    if (tracked) {
                        nextTexture = id;
                        expect(id, next.getGlTextureId());
                    } else {
                        allocate("tex", id);
                        dev.froyln.liteoptimizer.memory.GpuResourceTracker.forget(
                            dev.froyln.liteoptimizer.memory.GpuResourceTracker.KIND_TEXTURE, id);
                    }
                    orphan(oldHandles);
                    drain();
                    expect(true, live.contains("tex" + id));
                    if (tracked) {
                        orphan(handles(AbstractTextureCleanupMixin.class, next));
                        drain();
                        expect(false, live.contains("tex" + id));
                    }
                }
            }
            public static void main(String[] args) throws Exception {
                switch (args[0]) {
                    case "stolen-id": stolenId(); break;
                    case "zero-handle": zeroHandle(); break;
                    case "replacement-reuse": case "unrelated-reuse": case "texture-orphan": reuse(args[0]); break;
                    case "missing": missingDelete(); break;
                    case "counters": counters(); break;
                    case "patterns": patterns(); break;
                    case "tickables": tickables(); break;
                    case "maps": maps(); break;
                    case "menu": menu(); break;
                    case "shared": sharedReplacement(); break;
                    case "replacement": replacement(); break;
                    case "non-abstract-delete": nonAbstractDelete(); break;
                    default: frame(args[0]);
                }
            }
        }
    ''',
}

with tempfile.TemporaryDirectory(prefix='gpu-resource-cleanup-') as tmp:
    scratch = Path(tmp)
    sources = [SOURCE / 'memory' / f'GpuResource{name}.java' for name in ('Tracker', 'Cleaner')]
    sources.append(SOURCE / 'mixin/memory/gpu_resource_cleanup/TextureMapAccessor.java')
    sources.append(SOURCE / 'memory/CachedTextureCleanup.java')
    sources.extend(SOURCE / 'mixin/memory/gpu_resource_cleanup' / f'{name}Mixin.java' for name in
                   ('BannerTexture', 'MapTextureName', 'MapItemRenderer', 'MenuBackground', 'TextureManagerLeak', 'AbstractTextureCleanup', 'FramebufferCleanup', 'MinecraftGpuDrain'))
    for name, declaration in SOURCES.items():
        path = scratch / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
        sources.append(path)
    subprocess.run(['javac', '-proc:none', '-d', scratch, *sources], cwd=scratch, check=True)
    cases = ('stolen-id', 'tickables', 'counters', 'patterns', 'maps', 'menu', 'missing', 'shared', 'replacement-reuse', 'unrelated-reuse', 'texture-orphan', 'replacement', 'non-abstract-delete', 'zero-handle',
             'disabled-explicit-orphan', 'disabled-orphan', 'enabled-orphan', 'enabled-explicit', 'unsupported')
    failures = 0
    for case in cases:
        result = subprocess.run(['java', '-ea', '-cp', scratch, 'fixture.GpuCheck', case],
                                cwd=scratch, capture_output=True, text=True)
        if (result.returncode, result.stdout, result.stderr) == (0, '', ''):
            print(f'{case}: passed (JVM exit 0)')
        else:
            failures += 1
            print(f'{case}: failed (JVM exit {result.returncode}, stdout={result.stdout!r})')
            print(result.stderr, end='')
    print(f'{len(cases) - failures}/{len(cases)} cases passed')
    raise SystemExit(bool(failures))
