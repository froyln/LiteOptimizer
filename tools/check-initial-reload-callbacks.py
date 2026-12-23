#!/usr/bin/env python3
"""Check bytecode bindings and drive compiled hook bodies with headless fixtures.

The sound fixture counts reload calls; it does not parse packs, start OpenAL,
or prove that Minecraft's asynchronous Sound Library Loader has finished.
"""

import os
from pathlib import Path
import re
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "src/main/java/dev/froyln/liteoptimizer"
CACHE = Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches"
LL = (CACHE / "modules-2/files-2.1/com.mumfrey/liteloader/1.12.2-SNAPSHOT"
      / "e3197d8d8a4f60576bf9af88b654d2e94b8c56ea/liteloader-1.12.2-SNAPSHOT.jar")
LL_MCP = (CACHE / "minecraft/deobfedDeps/deobf/com/mumfrey/liteloader/1.12.2-SNAPSHOT"
          / "liteloader-1.12.2-SNAPSHOT.jar")
MC = CACHE / "minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar"
MIXIN = (CACHE / "modules-2/files-2.1/org.spongepowered/mixin/0.7.4-SNAPSHOT"
         / "d22c5b223b3ff950cd165446dbc88afb162a8b6e/mixin-0.7.4-SNAPSHOT.jar")
JAVA_BIN = Path(os.environ.get("JAVA8_HOME", "/usr/lib/jvm/java-8-openjdk")) / "bin"


def run(tool, *args):
    return subprocess.run([str(JAVA_BIN / tool), *map(str, args)], check=True,
                          text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout


def ordered(disassembly, *tokens):
    for token in tokens:
        start = disassembly.find(token)
        if start < 0:
            raise AssertionError("Missing or out-of-order bytecode token: " + token)
        disassembly = disassembly[start + len(token):]


def method(disassembly, header):
    return disassembly.split(header, 1)[1].split("\n\n", 1)[0]


def inject_binding(disassembly, header, annotation="Inject"):
    annotations = "Lorg/spongepowered/asm/mixin/injection/"
    constants = dict(re.findall(r"(?m)^\s*#(\d+) = (?:Utf8|Integer) +(.+)$", disassembly))
    code, visible = method(disassembly, header).split("RuntimeVisibleAnnotations:", 1)
    # Java 8 javap prints constant-pool references instead of the annotation values.
    entries = re.findall(r"(?m)^\s*\d+: #\d+(\(.+\))$", visible)
    selected = re.findall(r"(?m)^\s*\d+: #(\d+)\(.+\)$", visible)
    return code, [re.sub(r"(s?)#(\d+)",
                         lambda ref: ('"' + constants[ref[2]] + '"') if ref[1] else constants[ref[2]], entry)
                  for index, entry in zip(selected, entries) if constants[index] == annotations + annotation + ";"]


def verify_binding():
    client = "com.mumfrey.liteloader.client."
    core = "com.mumfrey.liteloader.core."

    def disassemble(cls, jar=LL):
        return run("javap", "-p", "-c", "-classpath", jar, cls)

    minecraft_class = disassemble("net.minecraft.client.Minecraft", MC)
    minecraft = method(minecraft_class, "private void init() throws")
    ordered(minecraft, "class net/minecraft/client/audio/SoundHandler",
            "Field soundHandler:", "IReloadableResourceManager.registerReloadListener:",
            "class net/minecraft/client/renderer/block/model/ModelManager",
            "Field modelManager:", "IReloadableResourceManager.registerReloadListener:",
            "class net/minecraft/client/renderer/EntityRenderer", "return")
    manager = disassemble("net.minecraft.client.resources.SimpleReloadableResourceManager", MC)
    ordered(method(manager, "void registerReloadListener("), "List.add:",
            "IResourceManagerReloadListener.onResourceManagerReload:")
    ordered(method(minecraft_class, "boolean processKeyF3(int);"), "debug.reload_resourcepacks.message",
            "Method refreshResources:()V")
    ordered(method(minecraft_class, "public void refreshResources();"), "IReloadableResourceManager.reloadResources:")
    ordered(method(manager, "void reloadResources("), "Method notifyReloadListeners:")
    mixin = run("javap", "-p", "-v", "-classpath", LL, client + "mixin.MixinMinecraft")
    code, binding = inject_binding(mixin, "private void init(")
    ordered(code, "LiteLoaderTweaker.init:", "LiteLoaderTweaker.postInit:")
    assert binding == ['(method=["init()V"],at=[@Lorg/spongepowered/asm/mixin/injection/At;'
                       '(value="NEW",target="net/minecraft/client/renderer/EntityRenderer")])'], binding
    code, binding = inject_binding(mixin, "private void onStartupComplete(")
    ordered(code, "LiteLoaderEventBrokerClient.onStartupComplete:")
    assert binding == ['(method=["init()V"],at=[@Lorg/spongepowered/asm/mixin/injection/At;'
                       '(value="RETURN")])'], binding
    loader = disassemble(core + "LiteLoader")
    ordered(method(loader, "private void onPostInit();"), "postInitCoreProviders:", "loadAndInitMods:")
    ordered(disassemble(core + "LiteLoaderMods"), "initMods();", "LiteMod.init:(Ljava/io/File;)V")
    provider = disassemble(client + "LiteLoaderCoreProviderClient")
    ordered(provider, "SoundHandlerReloadInhibitor.inhibit:()Z", "Resources.registerResourcePack:")
    for jar in (LL, LL_MCP):
        broker = method(disassemble(client + "LiteLoaderEventBrokerClient", jar),
                        "public void onStartupComplete();")
        ordered(broker, "iconst_0", "Resources.refreshResources:(Z)V", "InitCompleteListener.onInitCompleted:",
                "LiteLoaderEventBroker.onStartupComplete:()V")
    ordered(method(disassemble(core + "LiteLoaderEventBroker"), "protected void onStartupComplete();"),
            "LiteLoader.onStartupComplete:()V")
    ordered(method(loader, "void onStartupComplete();"), "CoreProvider.onStartupComplete:()V")
    ordered(method(provider, "public void onStartupComplete();"), "SoundHandlerReloadInhibitor.isInhibited:()Z",
            "iconst_1", "SoundHandlerReloadInhibitor.unInhibit:(Z)Z")
    inhibitor = disassemble(client + "SoundHandlerReloadInhibitor")
    for jar in (LL, LL_MCP):
        provider = method(disassemble(client + "LiteLoaderCoreProviderClient", jar),
                          "public void onStartupComplete();")
        assert provider.count("SoundHandlerReloadInhibitor.unInhibit:(Z)Z") == 1
        assert "private net.minecraft.client.audio.SoundHandler soundHandler;" in disassemble(
            client + "SoundHandlerReloadInhibitor", jar)
        assert "protected final com.mumfrey.liteloader.client.GameEngineClient engineClient;" in disassemble(
            client + "LiteLoaderEventBrokerClient", jar)
    ordered(method(inhibitor, "public boolean inhibit();"), "List.indexOf:", "List.remove:")
    ordered(method(inhibitor, "public boolean unInhibit(boolean);"), "List.add:", "iload_1",
            "SoundHandler.func_110549_a:")
    ordered(method(disassemble(client + "ResourcesClient"), "public void refreshResources(boolean);"),
            "Field pendingResourceReload:Z", "iload_1", "Minecraft.func_110436_a:()V")
    print("PASS cached Minecraft and LiteLoader callback bindings")


def verify_compiled_manager_hooks(classes):
    mixin = "dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload.SimpleReloadableResourceManagerMixin"
    disassembly = run("javap", "-p", "-v", "-classpath", classes, mixin)
    target = ("Lnet/minecraft/client/resources/IResourceManagerReloadListener;"
              "onResourceManagerReload(Lnet/minecraft/client/resources/IResourceManager;)V")
    for hook, entry in (("deferInitialReload", "registerReloadListener"),
                        ("trackReload", "notifyReloadListeners")):
        _, binding = inject_binding(disassembly, f"private void liteoptimizer${hook}(", "Redirect")
        assert len(binding) == 1, binding
        ordered(binding[0], f'method=["{entry}"]', 'value="INVOKE"', f'target="{target}"')
    print("PASS compiled resource manager hook bindings (no live mixin application)")


def fixture(directory, fqcn, body):
    package, name = fqcn.rsplit(".", 1)
    path = directory / (fqcn.replace(".", "/") + ".java")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(f"package {package};\n{body}\n")
    return path


FIXTURES = {
    "net.minecraft.client.Minecraft": "public class Minecraft {}",
    "com.mumfrey.liteloader.util.log.LiteLoaderLogger": """
        public class LiteLoaderLogger {
            public static void info(String message, Object... args) {}
            public static void warning(String message, Object... args) {
                throw new AssertionError(message);
            }
        }
    """,
    "com.mumfrey.liteloader.client.ProbeInhibitor": """
        import net.minecraft.client.audio.SoundHandler;
        import net.minecraft.client.resources.SimpleReloadableResourceManager;
        public class ProbeInhibitor {
            public static SoundHandlerReloadInhibitor create(SimpleReloadableResourceManager manager, SoundHandler sound) {
                return new SoundHandlerReloadInhibitor(manager, sound);
            }
        }
    """,
    "net.minecraft.client.resources.IResourceManager": "public interface IResourceManager {}",
    "net.minecraft.client.resources.IReloadableResourceManager":
        "public interface IReloadableResourceManager extends IResourceManager {}",
    "net.minecraft.client.resources.SimpleReloadableResourceManager":
        """import java.util.*;
        import com.mumfrey.liteloader.client.ducks.IReloadable;
        public class SimpleReloadableResourceManager implements IReloadableResourceManager, IReloadable {
            public final List<IResourceManagerReloadListener> listeners = new ArrayList<>();
            public List<IResourceManagerReloadListener> getReloadListeners() { return listeners; }
        }""",
    "net.minecraft.client.resources.IResourceManagerReloadListener":
        "public interface IResourceManagerReloadListener { void onResourceManagerReload(IResourceManager manager); }",
    "net.minecraft.util.registry.IRegistry": "public interface IRegistry<K, V> {}",
    "net.minecraft.block.state.IBlockState": "public interface IBlockState {}",
    "net.minecraft.util.EnumFacing": "public enum EnumFacing { DOWN, UP, NORTH, SOUTH, WEST, EAST }",
    "net.minecraft.client.renderer.texture.TextureAtlasSprite": "public class TextureAtlasSprite {}",
    "net.minecraft.client.renderer.texture.TextureMap": """
        public class TextureMap {
            private final TextureAtlasSprite missing = new TextureAtlasSprite();
            public TextureAtlasSprite getMissingSprite() { return missing; }
        }
    """,
    "net.minecraft.client.renderer.block.model.BakedQuad": "public class BakedQuad {}",
    "net.minecraft.client.renderer.block.model.IBakedModel": """
        import java.util.List;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.client.renderer.texture.TextureAtlasSprite;
        import net.minecraft.util.EnumFacing;
        public interface IBakedModel {
            List<BakedQuad> getQuads(IBlockState state, EnumFacing face, long seed);
            TextureAtlasSprite getParticleTexture();
        }
    """,
    "net.minecraft.client.renderer.block.model.ItemCameraTransforms":
        "public class ItemCameraTransforms { public static final ItemCameraTransforms DEFAULT = new ItemCameraTransforms(); }",
    "net.minecraft.client.renderer.block.model.ItemOverrideList":
        "public class ItemOverrideList { public static final ItemOverrideList NONE = new ItemOverrideList(); }",
    "net.minecraft.client.renderer.block.model.SimpleBakedModel": """
        import java.util.*;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.client.renderer.texture.TextureAtlasSprite;
        import net.minecraft.util.EnumFacing;
        public class SimpleBakedModel implements IBakedModel {
            private final List<BakedQuad> general;
            private final Map<EnumFacing, List<BakedQuad>> faces;
            private final TextureAtlasSprite sprite;
            public SimpleBakedModel(List<BakedQuad> general, Map<EnumFacing, List<BakedQuad>> faces,
                    boolean ambient, boolean gui3d, TextureAtlasSprite sprite,
                    ItemCameraTransforms transforms, ItemOverrideList overrides) {
                this.general = general;
                this.faces = faces;
                this.sprite = sprite;
            }
            public List<BakedQuad> getQuads(IBlockState state, EnumFacing face, long seed) {
                return face == null ? general : faces.get(face);
            }
            public TextureAtlasSprite getParticleTexture() { return sprite; }
        }
    """,
    "net.minecraft.client.renderer.block.model.ModelResourceLocation": "public class ModelResourceLocation {}",
    "dev.froyln.liteoptimizer.config.Config": """public class Config {
        public static final Logger LOG = new Logger();
        public static class Logger {
            public void info(String text, Object... args) {}
        }
    }""",
    "net.minecraft.client.audio.SoundHandler": """
        import net.minecraft.client.resources.*;
        public class SoundHandler implements IResourceManagerReloadListener {
            public int reloads;
            public void onResourceManagerReload(IResourceManager manager) { reloads++; }
        }
    """,
    "net.minecraft.client.renderer.block.model.ModelManager": """
        import dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload.ModelManagerDeferMixin;
        import net.minecraft.client.renderer.texture.TextureMap;
        import net.minecraft.client.resources.*;
        import net.minecraft.util.registry.IRegistry;
        import java.util.Collections;
        public class ModelManager extends ModelManagerDeferMixin implements IResourceManagerReloadListener {
            public IBakedModel model;
            public IRegistry<ModelResourceLocation, IBakedModel> registry;
            public int reloads;
            private final TextureMap textures = new TextureMap();
            public TextureMap getTextureMap() { return textures; }
            public void onResourceManagerReload(IResourceManager manager) {
                reloads++;
                model = new SimpleBakedModel(Collections.emptyList(), Collections.emptyMap(), false, false,
                    textures.getMissingSprite(), ItemCameraTransforms.DEFAULT, ItemOverrideList.NONE);
                registry = new IRegistry<ModelResourceLocation, IBakedModel>() {};
            }
        }
    """,
}

for cls in ("renderer.RenderItem", "renderer.BlockRendererDispatcher",
            "renderer.RenderGlobal", "util.SearchTreeManager"):
    name = cls.rsplit(".", 1)[1]
    FIXTURES["net.minecraft.client." + cls] = f"""
        import net.minecraft.client.resources.*;
        public class {name} implements IResourceManagerReloadListener {{
            public int reloads;
            public void onResourceManagerReload(IResourceManager manager) {{ reloads++; }}
        }}
    """


HARNESS = r"""
import java.lang.reflect.*;
import java.util.*;
import dev.froyln.liteoptimizer.boot.BootReloadDeferrer;
import com.mumfrey.liteloader.client.ProbeInhibitor;
import com.mumfrey.liteloader.client.SoundHandlerReloadInhibitor;
import dev.froyln.liteoptimizer.mixin.boot.defer_initial_reload.*;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.*;
import net.minecraft.client.resources.*;
import net.minecraft.util.EnumFacing;
import org.spongepowered.asm.mixin.injection.callback.*;

public class CallbackProbe {
    // Invoke the compiled handler bodies, not a second implementation of the deferrer.
    static final Object before = new MinecraftInitDeferBeforeMixin() {};
    static final Object after = new MinecraftInitDeferAfterMixin() {};
    static final Object managerHook = new SimpleReloadableResourceManagerMixin() {};
    static final CallbackInfo ci = new CallbackInfo("startup", false);
    static int failures;

    static Method handler(Object hook, String name) {
        for (Method method : hook.getClass().getSuperclass().getDeclaredMethods()) {
            if (method.getName().equals("liteoptimizer$" + name)) {
                method.setAccessible(true);
                return method;
            }
        }
        return null;
    }

    public static Object call(Object hook, String name, Object... arguments) throws Exception {
        Method method = handler(hook, name);
        if (method == null) throw new AssertionError("Missing handler " + name);
        return method.invoke(hook, arguments);
    }

    static void shadow(Object hook, String name, Object value) throws Exception {
        Field field = hook.getClass().getSuperclass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(hook, value);
    }

    static void check(boolean result, String text) {
        if (!result) { System.err.println("FAIL " + text); failures++; }
    }

    static CallbackInfoReturnable<IBakedModel> getModelHook(ModelManager models, ModelResourceLocation location) throws Exception {
        shadow(models, "modelRegistry", models.registry);
        shadow(models, "defaultModel", models.model);
        CallbackInfoReturnable<IBakedModel> cir = new CallbackInfoReturnable<>("getModel", true);
        call(models, "guardBeforeFirstReload", location, cir);
        return cir;
    }

    static void trial(boolean inhibit, boolean pendingRefresh) throws Exception {
        String caseName = " (inhibit=" + inhibit + ", pendingRefresh=" + pendingRefresh + ")";
        SimpleReloadableResourceManager manager = new SimpleReloadableResourceManager();
        SoundHandler sound = new SoundHandler();
        SoundHandlerReloadInhibitor inhibitor = ProbeInhibitor.create(manager, sound);
        ModelManager models = new ModelManager();
        RenderItem items = new RenderItem();
        List<IResourceManagerReloadListener> listeners = manager.listeners;
        List<IResourceManagerReloadListener> originalOrder = Arrays.asList(sound, models, items);

        call(before, "beginDefer", ci);
        for (IResourceManagerReloadListener listener : originalOrder) {
            listeners.add(listener);
            call(managerHook, "deferInitialReload", listener, manager);
        }
        check(sound.reloads == 1,
                "Minecraft registers and eagerly reloads sound before inhibition" + caseName);
        check(models.reloads == 0 && models.model == null && items.reloads == 0,
                "initial model/item work remains deferred" + caseName);
        // LiteLoaderCoreProviderClient.onPostInit runs before LiteLoaderMods.initMods.
        if (inhibit) check(inhibitor.inhibit() && !listeners.contains(sound), "LiteLoader removes listener" + caseName);
        ModelResourceLocation location = new ModelResourceLocation();
        CallbackInfoReturnable<IBakedModel> early = getModelHook(models, location);
        IBakedModel model = early.getReturnValue();
        check(early.isCancelled() && model != null, "LiteMod.init can obtain a non-null model" + caseName);
        if (model != null) {
            check(model == getModelHook(models, null).getReturnValue(), "early lookup reuses fallback" + caseName);
            check(model.getParticleTexture() == models.getTextureMap().getMissingSprite(),
                    "fallback exposes the atlas missing sprite" + caseName);
            check(model.getQuads(null, null, 0).isEmpty(), "fallback has no unculled quads" + caseName);
            for (EnumFacing face : EnumFacing.values()) {
                check(model.getQuads(null, face, 0).isEmpty(), "fallback has no quads on " + face + caseName);
            }
        }

        call(before, "beforeStartupComplete", ci); // Priority 900 RETURN precedes LiteLoader's 1000.
        // ResourcesClient.refreshResources(false) only reloads if a refresh is pending.
        if (pendingRefresh) notifyListeners(manager);
        int callbackSoundReloads = pendingRefresh && !inhibit ? 2 : 1;
        check(sound.reloads == callbackSoundReloads,
                "onInitCompleted sees eager sound plus only an applicable ordinary notification" + caseName);
        check(models.reloads == (pendingRefresh ? 1 : 0) && items.reloads == models.reloads,
                "only a pending refresh bakes models before callback" + caseName);

        int reloadsBeforeUninhibit = sound.reloads;
        // Drive LiteLoader's actual cached inhibitor, not a redirect or a reimplementation.
        if (inhibit) {
            check(inhibitor.unInhibit(true), "ordinary startup uninhibit succeeds" + caseName);
            check(!inhibitor.isInhibited() && listeners.equals(originalOrder), "listener is restored at its index" + caseName);
        }
        int reloadsBeforeFlush = sound.reloads;
        check(reloadsBeforeFlush == reloadsBeforeUninhibit + (inhibit ? 1 : 0),
                "ordinary startup uninhibit reload is preserved" + caseName);
        shadow(after, "resourceManager", manager);
        call(after, "endDefer", ci);
        check(sound.reloads == reloadsBeforeFlush, "mod safety flush does not repeat sound" + caseName);
        check(models.reloads == 1 && items.reloads == 1, "model/item work runs exactly once at startup" + caseName);
        check(models.model != null && models.model != model && !getModelHook(models, location).isCancelled(),
                "normal model lookups resume after the first bake" + caseName);

        int startupSoundReloads = sound.reloads;
        notifyListeners(manager);
        check(sound.reloads == startupSoundReloads + 1 && models.reloads == 2 && items.reloads == 2,
                "later ordinary refresh still notifies sound and models" + caseName);
        // F3+T reaches this same resource-manager path, checked against cached Minecraft bytecode.
        notifyListeners(manager);
        check(sound.reloads == startupSoundReloads + 2 && models.reloads == 3 && items.reloads == 3,
                "F3+T full refresh still notifies sound and models" + caseName);
        check(inhibitor.inhibit() && inhibitor.unInhibit(false) && listeners.equals(originalOrder)
                && sound.reloads == startupSoundReloads + 2,
                "later uninhibit(false) only restores the listener" + caseName);
        check(inhibitor.inhibit() && inhibitor.unInhibit(true) && listeners.equals(originalOrder)
                && sound.reloads == startupSoundReloads + 3,
                "later uninhibit(true) still reloads sound" + caseName);
    }

    static void notifyListeners(SimpleReloadableResourceManager manager) throws Exception {
        for (IResourceManagerReloadListener listener : manager.listeners) {
            call(managerHook, "trackReload", listener, manager);
        }
    }

    public static void main(String[] args) throws Exception {
        BootReloadDeferrer.beginInit();
        ModelManager done = new ModelManager();
        BootReloadDeferrer.shouldDefer(done);
        BootReloadDeferrer.markReloaded(done);
        RuntimeException failure = new RuntimeException();
        BootReloadDeferrer.shouldDefer(new ModelManager() {
            public void onResourceManagerReload(IResourceManager manager) { throw failure; }
        });
        try {
            BootReloadDeferrer.endInit(null);
            throw new AssertionError("lost reload failure");
        } catch (RuntimeException ex) {
            if (ex != failure) throw ex;
        }
        for (String name : Arrays.asList("DEFERRED", "RELOADED")) {
            Field field = BootReloadDeferrer.class.getDeclaredField(name);
            field.setAccessible(true);
            if (!((Collection<?>) field.get(null)).isEmpty()) throw new AssertionError(name + " retained listeners");
        }
        trial(true, true);
        trial(false, true);
        trial(true, false);
        trial(false, false);
        if (failures != 0) throw new AssertionError(failures + " failed checks");
        System.out.println("PASS 4 headless startup scenarios (inhibition and pending refresh matrix)");
    }
}
"""


def main():
    if 'version "1.8.' not in run("java", "-version"):
        raise SystemExit("Set JAVA8_HOME to a Java 8 JDK")
    verify_binding()
    production = [SOURCE / "boot/BootReloadDeferrer.java",
                  *sorted((SOURCE / "mixin/boot/defer_initial_reload").glob("*.java"))]
    with tempfile.TemporaryDirectory(prefix="initial-reload-callbacks-") as tmp:
        tmp = Path(tmp)
        (tmp / "compile").mkdir()
        (tmp / "test").mkdir()
        config = fixture(tmp, "dev.froyln.liteoptimizer.config.Config", FIXTURES["dev.froyln.liteoptimizer.config.Config"])
        run("javac", "-proc:none", "-cp", os.pathsep.join(map(str, (MC, LL_MCP, MIXIN))),
            "-d", tmp / "compile", config, *production)
        verify_compiled_manager_hooks(tmp / "compile")
        stubs = [fixture(tmp, cls, body) for cls, body in FIXTURES.items()]
        harness = fixture(tmp, "probe.CallbackProbe", HARNESS)
        cp = os.pathsep.join(map(str, (tmp / "test", MIXIN, LL_MCP)))
        run("javac", "-proc:none", "-cp", cp, "-d", tmp / "test", *stubs, *production, harness)
        print(run("java", "-cp", cp, "probe.CallbackProbe"), end="")


if __name__ == "__main__":
    try:
        main()
    except subprocess.CalledProcessError as error:
        raise SystemExit(error.stdout) from None
