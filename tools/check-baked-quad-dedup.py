#!/usr/bin/env python3
"""Exercise the registered face and model bake hooks with Java 8 fixtures."""
import json
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MOD = 'dev.froyln.liteoptimizer'
ASM = 'org.spongepowered.asm.mixin'
MODEL = 'net.minecraft.client.renderer.block.model'
SPRITE = 'net.minecraft.client.renderer.texture.TextureAtlasSprite'
VIEW = 'me.jellysquid.mods.sodium.client.model.quad.ModelQuadView'
REGISTRY = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
HOOKS = [REGISTRY['package'] + '.' + name for name in REGISTRY['client']
         if name.endswith(('FaceBakery', 'FaceBakeryMixin', 'baked_quad_dedup.ModelBakeryMixin'))]

STUBS = {
    f'{ASM}.Mixin': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Mixin { Class<?>[] value(); int priority() default 1000; }
    ''',
    f'{ASM}.injection.At': 'public @interface At { String value(); String target() default ""; }',
    f'{ASM}.injection.Redirect': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Redirect { String method(); At at(); int require() default -1; }
    ''',
    f'{ASM}.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String method(); At[] at(); boolean cancellable() default false; }
    ''',
    f'{ASM}.injection.callback.CallbackInfoReturnable': '''
        public class CallbackInfoReturnable<T> {
            private T result;
            private boolean cancellable, cancelled;
            public CallbackInfoReturnable(T result) { this.result = result; }
            public void allowCancellation(boolean value) { cancellable = value; }
            public boolean isCancelled() { return cancelled; }
            public T getReturnValue() { return result; }
            public void setReturnValue(T value) {
                if (!cancellable) throw new AssertionError("return injection is not cancellable");
                cancelled = true;
                result = value;
            }
        }
    ''',
    f'{ASM}.MixinEnvironment': '''
        public class MixinEnvironment {
            public enum Side { CLIENT }
            public static MixinEnvironment getCurrentEnvironment() { return new MixinEnvironment(); }
            public Side getSide() { return Side.CLIENT; }
        }
    ''',
    f'{ASM}.extensibility.IMixinConfigPlugin': '''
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
    f'{ASM}.extensibility.IMixinInfo': 'public interface IMixinInfo {}',
    'org.spongepowered.asm.lib.tree.ClassNode': 'public class ClassNode {}',
    'net.minecraft.launchwrapper.Launch': 'public class Launch { public static java.io.File minecraftHome; }',
    'net.minecraft.util.registry.IRegistry': 'public interface IRegistry<K, V> {}',
    'net.minecraft.util.EnumFacing': 'public enum EnumFacing { NORTH }',
    SPRITE: 'public class TextureAtlasSprite {}',
    **{f'{MODEL}.{name}': f'public class {name} {{}}' for name in (
        'FaceBakery', 'ModelManager', 'IBakedModel', 'ModelResourceLocation')},
    'net.minecraft.client.resources.IResourceManager': 'public interface IResourceManager {}',
    f'{MODEL}.ModelBakery': '''
        import net.minecraft.util.registry.IRegistry;
        import java.util.function.Supplier;
        public class ModelBakery {
            private final Supplier<IRegistry<ModelResourceLocation, IBakedModel>> bake;
            public ModelBakery(Supplier<IRegistry<ModelResourceLocation, IBakedModel>> bake) { this.bake = bake; }
            public IRegistry<ModelResourceLocation, IBakedModel> setupModelRegistry() { return bake.get(); }
        }
    ''',
    VIEW: 'public interface ModelQuadView { int getColor(int vertex); void setBakedShade(int color); }',
    f'{MOD}.boot.BootScheduler': 'public class BootScheduler { public static void enterBootPriority() {} }',
    f'{MOD}.dev.ParityOptions': '''
        public class ParityOptions {
            public enum FileMode { PARITY, HARNESS }
            public static FileMode applyAndGetMode(java.io.File file) { throw new AssertionError(); }
            public static String worldToLoad() { throw new AssertionError(); }
            public static boolean stateCheckEnabled() { throw new AssertionError(); }
        }
    ''',
    f'{MOD}.config.Config': '''
        public class Config {
            public static final Config LOG = new Config();
            public static void load(java.io.File file) { throw new AssertionError(); }
            private static boolean enabled(Option option) {
                return Boolean.parseBoolean(System.getProperty(option.key, Boolean.toString(option.defaultValue)));
            }
            public static boolean isActive(Option option) {
                return enabled(option) && (option.pillar == null || enabled(option.pillar));
            }
            public void info(String message, Object... args) {
                if (message.startsWith("baked_quad_dedup:"))
                    System.out.println(String.format(message.replace("{}", "%d"), args));
            }
            public void warn(String message, Object... args) { throw new AssertionError(message); }
        }
    ''',
    f'{MODEL}.BakedQuad': '''
        import net.minecraft.client.renderer.texture.TextureAtlasSprite;
        import net.minecraft.util.EnumFacing;
        import me.jellysquid.mods.sodium.client.model.quad.ModelQuadView;
        public class BakedQuad VIEW_IMPLEMENTS {
            private final int[] vertexData;
            private final TextureAtlasSprite sprite;
            public int bakedShade;
            public BakedQuad(int color, TextureAtlasSprite sprite) {
                this.vertexData = new int[] {color};
                this.sprite = sprite;
            }
            public int[] getVertexData() { return vertexData; }
            public int getTintIndex() { return -1; }
            public EnumFacing getFace() { return EnumFacing.NORTH; }
            public TextureAtlasSprite getSprite() { return sprite; }
            public int getColor(int vertex) { return vertexData[vertex]; }
            public void setBakedShade(int color) { bakedShade = color; }
        }
    ''',
    'fixture.QuadCheck': '''
        import java.lang.reflect.Method;
        import java.lang.reflect.InvocationTargetException;
        import java.util.*;
        import java.util.concurrent.*;
        import java.util.function.Supplier;
        import dev.froyln.liteoptimizer.config.MixinPlugin;
        import net.minecraft.client.renderer.block.model.*;
        import net.minecraft.client.renderer.texture.TextureAtlasSprite;
        import net.minecraft.util.registry.IRegistry;
        import org.spongepowered.asm.mixin.Mixin;
        import org.spongepowered.asm.mixin.injection.*;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

        public class QuadCheck {
            private static final List<Object> active = new ArrayList<>();
            private static final String RELOAD = "onResourceManagerReload(Lnet/minecraft/client/resources/IResourceManager;)V";
            private static final String BAKE = "Lnet/minecraft/client/renderer/block/model/ModelBakery;setupModelRegistry()Lnet/minecraft/util/registry/IRegistry;";
            private static final IRegistry<ModelResourceLocation, IBakedModel> REGISTRY =
                new IRegistry<ModelResourceLocation, IBakedModel>() {};
            private static final TextureAtlasSprite SPRITE = new TextureAtlasSprite();

            private static Object invoke(Object mixin, Method method, Object argument) {
                try {
                    method.setAccessible(true);
                    return method.invoke(mixin, argument);
                } catch (InvocationTargetException e) {
                    if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
                    if (e.getCause() instanceof Error) throw (Error) e.getCause();
                    throw new AssertionError(e.getCause());
                } catch (ReflectiveOperationException e) {
                    throw new AssertionError(e);
                }
            }

            private static <T> T inject(Class<?> target, String name, String at, T value) {
                for (Object mixin : active) {
                    Class<?> type = mixin.getClass().getSuperclass();
                    if (!Arrays.asList(type.getAnnotation(Mixin.class).value()).contains(target)) continue;
                    for (Method method : type.getDeclaredMethods()) {
                        Inject hook = method.getAnnotation(Inject.class);
                        if (hook == null || !hook.method().equals(name) ||
                            Arrays.stream(hook.at()).noneMatch(point -> point.value().equals(at))) continue;
                        // A cancellable RETURN handler exits the target before later injections.
                        CallbackInfoReturnable<T> cir = new CallbackInfoReturnable<>(value);
                        cir.allowCancellation(hook.cancellable());
                        invoke(mixin, method, cir);
                        if (cir.isCancelled()) return cir.getReturnValue();
                    }
                }
                return value;
            }
            private static Object reload(Supplier<IRegistry<ModelResourceLocation, IBakedModel>> action) {
                ModelBakery bakery = new ModelBakery(action);
                for (Object mixin : active) {
                    Class<?> type = mixin.getClass().getSuperclass();
                    if (!Arrays.asList(type.getAnnotation(Mixin.class).value()).contains(ModelManager.class)) continue;
                    for (Method method : type.getDeclaredMethods()) {
                        Redirect hook = method.getAnnotation(Redirect.class);
                        if (hook == null || !hook.method().equals(RELOAD) ||
                            !hook.at().value().equals("INVOKE") || !hook.at().target().equals(BAKE)) continue;
                        return invoke(mixin, method, bakery);
                    }
                }
                // Also simulate the old HEAD/RETURN hooks for regression runs against the pre-fix code.
                inject(ModelBakery.class, "setupModelRegistry", "HEAD", null);
                Object result = bakery.setupModelRegistry();
                return inject(ModelBakery.class, "setupModelRegistry", "RETURN", result);
            }

            private static BakedQuad face(BakedQuad quad) {
                return inject(FaceBakery.class, "makeBakedQuad", "RETURN", quad);
            }

            private static BakedQuad quad() { return new BakedQuad(0xFFFFFFFF, SPRITE); }

            private static void passthrough() {
                BakedQuad a = quad(), b = quad();
                if (face(a) != a || face(b) != b) throw new AssertionError("out-of-scope quad replaced");
            }

            private static BakedQuad canonical() {
                BakedQuad first = quad();
                if (face(first) != first || face(quad()) != first) throw new AssertionError("bake table not isolated");
                return first;
            }

            private static void normal() {
                if (reload(() -> { canonical(); return REGISTRY; }) != REGISTRY)
                    throw new AssertionError("wrong bake result");
                passthrough();
                if (reload(() -> { canonical(); return REGISTRY; }) != REGISTRY)
                    throw new AssertionError("wrong second bake result");
            }

            private static void failBake() {
                RuntimeException failure = new RuntimeException("failed bake");
                try {
                    reload(() -> { canonical(); throw failure; });
                    throw new AssertionError("bake exception swallowed");
                } catch (RuntimeException e) {
                    if (e != failure) throw new AssertionError("bake exception replaced", e);
                }
            }

            private static void throwing() {
                failBake();
                passthrough();
                reload(() -> { canonical(); return REGISTRY; });
            }

            private static void nested() {
                reload(() -> {
                    BakedQuad outer = canonical();
                    failBake();
                    reload(() -> { canonical(); return REGISTRY; });
                    if (face(quad()) != outer) throw new AssertionError("outer bake not restored");
                    return REGISTRY;
                });
                passthrough();
            }

            private static void await(CyclicBarrier barrier) {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new AssertionError("bakes did not overlap", e);
                }
            }

            private static void concurrent() throws Exception {
                CyclicBarrier barrier = new CyclicBarrier(2);
                ExecutorService pool = Executors.newSingleThreadExecutor();
                try {
                    Future<?> other = pool.submit(() -> {
                        await(barrier); // First bake has inserted its quad.
                        try {
                            passthrough(); // An off-thread call without a bake must not join it.
                            reload(() -> { canonical(); return REGISTRY; });
                        } finally {
                            await(barrier);
                        }
                    });
                    reload(() -> {
                        BakedQuad first = canonical();
                        await(barrier);
                        await(barrier);
                        if (face(quad()) != first) throw new AssertionError("concurrent bake replaced first table");
                        return REGISTRY;
                    });
                    other.get(5, TimeUnit.SECONDS);
                } finally {
                    pool.shutdownNow();
                }
                passthrough();
            }

            public static void main(String[] args) throws Exception {
                MixinPlugin plugin = new MixinPlugin();
                for (Object candidate : new Object[] {HOOK_INSTANCES}) {
                    Class<?> type = candidate.getClass().getSuperclass();
                    Class<?> target = type.getAnnotation(Mixin.class).value()[0];
                    if (plugin.shouldApplyMixin(target.getName(), type.getName())) active.add(candidate);
                }
                // Match Mixin's descending priority order for hooks at the same return point.
                active.sort(Comparator.comparingInt(mixin ->
                    -mixin.getClass().getSuperclass().getAnnotation(Mixin.class).priority()));
                if (Boolean.getBoolean("fixture.disableDedupAfterSelection")) {
                    System.setProperty("baked_quad_dedup", "false");
                }
                if (args.length > 0) {
                    switch (args[0]) {
                        case "outside": passthrough(); break;
                        case "normal": normal(); break;
                        case "throwing": throwing(); break;
                        case "nested": nested(); break;
                        case "concurrent": concurrent(); break;
                        default: throw new AssertionError(args[0]);
                    }
                    return;
                }
                reload(() -> {
                    for (int color : new int[] {0xFF7F7F7F, 0xFF999999, 0xFFCCCCCC, 0xFFFFFFFF}) {
                        BakedQuad first = face(new BakedQuad(color, SPRITE));
                        BakedQuad fresh = new BakedQuad(color, SPRITE);
                        BakedQuad second = face(fresh);
                        if (second != first && second != fresh) throw new AssertionError("different vertex data interned");
                        System.out.printf("%08x shared=%b shade=%08x/%08x%n", color, first == second,
                                          first.bakedShade, second.bakedShade);
                    }
                    return REGISTRY;
                });
                System.out.println("finished model bake");
            }
        }
    '''.replace('HOOK_INSTANCES', ', '.join(f'new {name}() {{}}' for name in HOOKS)),
}

CASES = (
    ('render-off', {'render': False}, False, True),
    ('sodium-off', {'sodium': False}, False, True),
    ('both-enabled', {}, True, True),
    ('dedup-off', {'baked_quad_dedup': False}, True, False),
    ('dedup-disabled-after-selection', {'fixture.disableDedupAfterSelection': True}, True, False),
    ('memory-off', {'memory': False}, True, False),
    ('both-disabled', {'sodium': False, 'baked_quad_dedup': False}, False, False),
)


SCOPE_CASES = (
    ('outside', ''),
    ('normal', 'baked_quad_dedup: 2 quads baked, 1 unique (1 shared)\n' * 2),
    ('throwing', 'baked_quad_dedup: 2 quads baked, 1 unique (1 shared)\n' * 2),
    ('nested', 'baked_quad_dedup: 2 quads baked, 1 unique (1 shared)\n' * 2
     + 'baked_quad_dedup: 3 quads baked, 1 unique (2 shared)\n'),
    ('concurrent', 'baked_quad_dedup: 2 quads baked, 1 unique (1 shared)\n'
     'baked_quad_dedup: 3 quads baked, 1 unique (2 shared)\n'),
)


def check_case(case, expected, work, classes, properties, args=()):
    result = subprocess.run(['java', *properties, '-cp', classes, 'fixture.QuadCheck', *args],
                            cwd=work, capture_output=True, text=True, timeout=20)
    if (result.returncode, result.stdout, result.stderr) == (0, expected, ''):
        print(f'{case}: passed (JVM exit 0, stderr empty)')
        return 0
    print(f'{case}: failed (JVM exit {result.returncode}, stdout={result.stdout!r}, '
          f'stderr={result.stderr!r}; expected stdout={expected!r})')
    return 1


def main():
    version = subprocess.run(['javac', '-version'], check=True, capture_output=True, text=True)
    if not (version.stdout + version.stderr).startswith('javac 1.8.'):
        raise SystemExit('Put a Java 8 JDK on PATH before running this check')
    sources = [JAVA / (name.replace('.', '/') + '.java') for name in (
        f'{MOD}.config.Option', f'{MOD}.config.MixinPlugin', f'{MOD}.memory.BakedQuadDedup', f'{MOD}.memory.ModelBakeScope', *HOOKS)]
    failures = 0
    with tempfile.TemporaryDirectory(prefix='baked-quad-dedup-') as tmp:
        work = Path(tmp)
        for name, declaration in STUBS.items():
            stub = work / (name.replace('.', '/') + '.java')
            stub.parent.mkdir(parents=True, exist_ok=True)
            stub.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
            sources.append(stub)
        quad = work / (f'{MODEL}.BakedQuad'.replace('.', '/') + '.java')
        template = quad.read_text(encoding='utf-8')
        for sodium in (False, True):
            # In vanilla, the concrete quad has no Sodium interface at all.
            quad.write_text(template.replace('VIEW_IMPLEMENTS', 'implements ModelQuadView' if sodium else ''),
                            encoding='utf-8')
            classes = work / 'classes'
            classes.mkdir(exist_ok=True)
            subprocess.run(['javac', '-proc:none', '-d', classes, *sources], cwd=work, check=True)
            for case, flags, has_sodium, dedup in CASES:
                if sodium != has_sodium:
                    continue
                expected = ''
                for color in ('ff7f7f7f', 'ff999999', 'ffcccccc', 'ffffffff'):
                    shade = color if sodium and color != 'ffffffff' else '00000000'
                    expected += f'{color} shared={str(dedup).lower()} shade={shade}/{shade}\n'
                if dedup:
                    expected += 'baked_quad_dedup: 8 quads baked, 4 unique (4 shared)\n'
                expected += 'finished model bake\n'
                properties = [f'-D{key}={str(value).lower()}' for key, value in flags.items()]
                failures += check_case(case, expected, work, classes, properties)
            if not sodium:
                for case, expected in SCOPE_CASES:
                    failures += check_case(case, expected, work, classes, ['-Dsodium=false'], [case])
    total = len(CASES) + len(SCOPE_CASES)
    print(f'{total - failures}/{total} cases passed')
    return bool(failures)


if __name__ == '__main__':
    raise SystemExit(main())
