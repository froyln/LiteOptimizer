#!/usr/bin/env python3
"""Exercise the registered FaceBakery and ModelBakery hooks with Java 8 fixtures."""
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
    f'{ASM}.injection.At': 'public @interface At { String value(); }',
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
        'FaceBakery', 'ModelBakery', 'IBakedModel', 'ModelResourceLocation')},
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
        import java.util.*;
        import dev.froyln.liteoptimizer.config.MixinPlugin;
        import dev.froyln.liteoptimizer.memory.BakedQuadDedup;
        import net.minecraft.client.renderer.block.model.*;
        import net.minecraft.client.renderer.texture.TextureAtlasSprite;
        import org.spongepowered.asm.mixin.Mixin;
        import org.spongepowered.asm.mixin.injection.*;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

        public class QuadCheck {
            private static final List<Object> active = new ArrayList<>();
            private static <T> T inject(Class<?> target, String name, String at, T value) throws Exception {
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
                        method.setAccessible(true);
                        method.invoke(mixin, cir);
                        if (cir.isCancelled()) return cir.getReturnValue();
                    }
                }
                return value;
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
                inject(ModelBakery.class, "setupModelRegistry", "HEAD", null);
                TextureAtlasSprite sprite = new TextureAtlasSprite();
                for (int color : new int[] {0xFF7F7F7F, 0xFF999999, 0xFFCCCCCC, 0xFFFFFFFF}) {
                    BakedQuad first = inject(FaceBakery.class, "makeBakedQuad", "RETURN", new BakedQuad(color, sprite));
                    BakedQuad fresh = new BakedQuad(color, sprite);
                    BakedQuad second = inject(FaceBakery.class, "makeBakedQuad", "RETURN", fresh);
                    if (second != first && second != fresh) throw new AssertionError("different vertex data interned");
                    System.out.printf("%08x shared=%b shade=%08x/%08x%n", color, first == second,
                                      first.bakedShade, second.bakedShade);
                }
                inject(ModelBakery.class, "setupModelRegistry", "RETURN", null);
                System.out.println("finished model bake");
                BakedQuadDedup.finish(); // Detect unintended interning when the model hook is disabled.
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


def main():
    version = subprocess.run(['javac', '-version'], check=True, capture_output=True, text=True)
    if not (version.stdout + version.stderr).startswith('javac 1.8.'):
        raise SystemExit('Put a Java 8 JDK on PATH before running this check')
    sources = [JAVA / (name.replace('.', '/') + '.java') for name in (
        f'{MOD}.config.Option', f'{MOD}.config.MixinPlugin', f'{MOD}.memory.BakedQuadDedup', *HOOKS)]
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
                result = subprocess.run(['java', *properties, '-cp', classes, 'fixture.QuadCheck'],
                                        cwd=work, capture_output=True, text=True)
                if (result.returncode, result.stdout, result.stderr) == (0, expected, ''):
                    print(f'{case}: passed (JVM exit 0, stderr empty)')
                else:
                    failures += 1
                    print(f'{case}: failed (JVM exit {result.returncode}, stdout={result.stdout!r}, '
                          f'stderr={result.stderr!r}; expected stdout={expected!r})')
    print(f'{len(CASES) - failures}/{len(CASES)} cases passed')
    return bool(failures)


if __name__ == '__main__':
    raise SystemExit(main())
