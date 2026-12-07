#!/usr/bin/env python3
"""Exercise the TESR cancellation hook against obfuscated names without launching Minecraft."""
from pathlib import Path
import subprocess
import tempfile

SOURCE = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer'
MOD = 'dev.froyln.liteoptimizer'
KEY = 'liteoptimizer.bench.skiptesr'
SOURCES = {
    'net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher': '''
        public class TileEntityRendererDispatcher {}
    ''',
    'net.minecraft.tileentity.TileEntity': '''
        import java.util.HashMap;
        import java.util.Map;
        import net.minecraft.util.ResourceLocation;
        public class TileEntity {
            private static final Map<Class<? extends TileEntity>, ResourceLocation> REGISTRY = new HashMap<>();
            public static void register(Class<? extends TileEntity> type, String id) {
                REGISTRY.put(type, new ResourceLocation(id));
            }
            public static ResourceLocation getKey(Class<? extends TileEntity> type) {
                return REGISTRY.get(type);
            }
        }
    ''',
    'net.minecraft.util.ResourceLocation': '''
        import java.util.Locale;
        public final class ResourceLocation {
            private final String id;
            public ResourceLocation(String raw) {
                id = (raw.indexOf(':') < 0 ? "minecraft:" + raw : raw).toLowerCase(Locale.ROOT);
            }
            @Override public String toString() { return id; }
            @Override public int hashCode() { return id.hashCode(); }
            @Override public boolean equals(Object other) {
                return other instanceof ResourceLocation && id.equals(((ResourceLocation) other).id);
            }
        }
    ''',
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?> value(); }',
    'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); }',
    'org.spongepowered.asm.mixin.injection.Inject': '''
        public @interface Inject { String method(); At at(); boolean cancellable(); }
    ''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': '''
        public class CallbackInfo {
            private boolean cancelled;
            public void cancel() { cancelled = true; }
            public boolean isCancelled() { return cancelled; }
        }
    ''',
    f'{MOD}.dev.SkipTesrCheck': '''
        import java.io.File;
        import java.lang.reflect.Method;
        import net.minecraft.tileentity.TileEntity;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
        import dev.froyln.liteoptimizer.mixin.dev.bench.TileEntityRendererSkipMixin;

        public final class SkipTesrCheck {
            private static final String KEY = "liteoptimizer.bench.skiptesr";
            private static class avl extends TileEntity {} // chest
            private static class awc extends TileEntity {} // sign
            private static class avh extends TileEntity {} // beacon
            private static class ModChest extends TileEntity {}
            private static class ModRenderer extends TileEntity {}
            private static class Unregistered extends TileEntity {}

            public static void main(String[] args) throws Exception {
                if (args.length > 1) {
                    String forwarded = "minecraft:chest;minecraft:sign";
                    if (!ParityOptions.apply(new File(args[1]))) {
                        throw new AssertionError("valid parity settings were rejected");
                    }
                    if (!forwarded.equals(System.getProperty(KEY))) {
                        throw new AssertionError("ParityOptions did not forward skiptesr unchanged");
                    }
                }
                TileEntity.register(avl.class, "minecraft:chest");
                TileEntity.register(awc.class, "minecraft:sign");
                TileEntity.register(avh.class, "minecraft:beacon");
                TileEntity.register(ModChest.class, "some_mod:chest");
                TileEntity.register(ModRenderer.class, "some_mod:ritual_table");
                TileEntityRendererSkipMixin hook = new TileEntityRendererSkipMixin() {};
                Method skip = TileEntityRendererSkipMixin.class.getDeclaredMethod(
                    "liteoptimizer$skip", TileEntity.class, float.class, int.class, CallbackInfo.class);
                skip.setAccessible(true);
                TileEntity[] entities = {new avl(), new awc(), new avh(), new ModChest(),
                    new ModRenderer(), new Unregistered()};
                StringBuilder cancelled = new StringBuilder();
                for (TileEntity tile : entities) {
                    CallbackInfo callback = new CallbackInfo();
                    skip.invoke(hook, tile, 0F, 0, callback);
                    cancelled.append(callback.isCancelled() ? '1' : '0');
                }
                if (!args[0].contentEquals(cancelled)) {
                    throw new AssertionError("expected cancellations " + args[0] + ", got " + cancelled);
                }
            }
        }
    ''',
}

with tempfile.TemporaryDirectory(prefix='bench-skiptesr-') as tmp:
    scratch = Path(tmp)
    sources = [SOURCE / 'dev/ParityOptions.java',
               SOURCE / 'mixin/dev/bench/TileEntityRendererSkipMixin.java']
    helper = SOURCE / 'dev/BenchTileEntityFilter.java'
    if helper.is_file():
        sources.append(helper)
    for name, declaration in SOURCES.items():
        path = scratch / (name.replace('.', '/') + '.java')
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
        sources.append(path)
    subprocess.run(['javac', '-d', scratch, *sources], cwd=scratch, check=True)

    parity_file = scratch / 'run.properties'
    parity_file.write_text('liteoptimizer.parity=17\n'
                           'liteoptimizer.parity.world=_parity\n'
                           'liteoptimizer.parity.ticks=600\n'
                           'liteoptimizer.parity.label=skip-test\n'
                           f'{KEY}=minecraft:chest;minecraft:sign\n', encoding='ascii')
    java = ['java', '-ea', '-cp', scratch]
    hook = f'{MOD}.dev.SkipTesrCheck'
    cases = [
        ('unset', [hook, '000000'], ''),
        ('blank', [f'-D{KEY}= ', hook, '000000'], ''),
        ('Prism-safe registry IDs', [f'-D{KEY}=minecraft:chest;minecraft:sign', hook, '110000'], ''),
        ('comma and semicolon with namespaced underscores',
         [f'-D{KEY}= minecraft:beacon,; some_mod:ritual_table ;', hook, '001010'], ''),
        ('legacy vanilla aliases with commas', [f'-D{KEY}=TileEntityChest,TileEntitySign', hook, '110000'], ''),
        ('no class-name or partial-ID matches', [f'-D{KEY}=avl;minecraft:ches', hook, '000000'], ''),
        ('parity file forwarding and cancellation', [hook, '110000', parity_file], ''),
        ('existing parity options self-check', [f'{MOD}.dev.ParityOptions'], 'ParityOptions self-check OK\n'),
    ]
    failures = 0
    for label, args, stdout in cases:
        result = subprocess.run(java + args, cwd=scratch, capture_output=True, text=True)
        if (result.returncode, result.stdout, result.stderr) == (0, stdout, ''):
            print(f'{label}: passed (JVM exit 0)')
        else:
            failures += 1
            print(f'{label}: failed (JVM exit {result.returncode}, stdout={result.stdout!r})')
            print(result.stderr, end='')
    print(f'{len(cases) - failures}/{len(cases)} cases passed')
    raise SystemExit(bool(failures))
