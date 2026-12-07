#!/usr/bin/env python3
"""Exercise both public renderer lookup paths with Java 8 stubs, including registered cache hooks."""
import json
import subprocess
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
CONFIG = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
PREFIX = 'render.bad_optimizations.'
MIXINS = CONFIG['package'] + '.'
REGISTERED = set(CONFIG['mixins'] + CONFIG['client'] + CONFIG.get('server', []))
ASM = 'org.spongepowered.asm.mixin'
CALLBACK = ASM + '.injection.callback.CallbackInfoReturnable'
ENTITY = 'net.minecraft.entity.Entity'
TILE = 'net.minecraft.tileentity.TileEntity'
MANAGER = 'net.minecraft.client.renderer.entity.RenderManager'
DISPATCHER = 'net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher'
RENDER = MANAGER.rsplit('.', 1)[0] + '.Render'
TESR = DISPATCHER.rsplit('.', 1)[0] + '.TileEntitySpecialRenderer'
SOURCES = {}
HOOK_SOURCES = []


# Only the class-lookup portions of the target APIs are modeled. As in vanilla, both
# memoize superclass results in the live registry; tile lookup also accepts null.
def registry(target, base, renderer, hook_name, field, lookup, selector, guard, extra):
    package, simple_target = target.rsplit('.', 1)
    kind = base.rsplit('.', 1)[1]
    result = renderer.rsplit('.', 1)[1]
    hook = PREFIX + hook_name
    if hook in REGISTERED:
        hook_type = MIXINS + hook
        HOOK_SOURCES.append(ROOT / 'src/main/java' / (hook_type.replace('.', '/') + '.java'))
        hook_init = f'new fixture.Head(new {hook_type}() {{}}, {simple_target}.class, "{field}", {field}, "{selector}")'
    else:
        hook_init = 'null'
    SOURCES[base] = f'public class {kind} {{}}'
    SOURCES[renderer] = f'import {base}; public class {result}<T extends {kind}> {{}}'
    SOURCES[target] = f'''
        import java.util.HashMap;
        import java.util.Map;
        import {base};
        import {CALLBACK};
        public class {simple_target} {{
            public final Map<Class<? extends {kind}>, {result}<? extends {kind}>> {field} = new HashMap<>();
            private final fixture.Head head = {hook_init};

            @SuppressWarnings("unchecked")
            public <T extends {kind}> {result}<T> {lookup}(Class<? extends {kind}> type) {{
                if (head != null) {{
                    CallbackInfoReturnable<{result}<T>> callback = head.call(type);
                    if (callback.isCancelled()) return callback.getReturnValue();
                }}
                {guard}
                {result}<? extends {kind}> renderer = {field}.get(type);
                if (renderer == null && type != {kind}.class) {{
                    renderer = {lookup}(type.getSuperclass().asSubclass({kind}.class));
                    {field}.put(type, renderer);
                }}
                return ({result}<T>) renderer;
            }}
            {extra}
        }}
    '''


registry(MANAGER, ENTITY, RENDER, 'RenderManagerCacheMixin', 'entityRenderMap',
         'getEntityClassRenderObject', 'getEntityClassRenderObject', '', '''
            public Map<Class<? extends Entity>, Render<? extends Entity>> getEntityRenderMap() {
                return entityRenderMap;
            }
         ''')
registry(DISPATCHER, TILE, TESR, 'TileEntityRendererCacheMixin', 'renderers',
         'getRenderer', 'getRenderer(Ljava/lang/Class;)L' + TESR.replace('.', '/') + ';',
         'if (type == null) return null;', '''
            public <T extends TileEntity> TileEntitySpecialRenderer<T> getRenderer(TileEntity tile) {
                return tile == null ? null : getRenderer(tile.getClass());
            }
         ''')

RUNTIME = 'import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) '
SOURCES.update({
    ASM + '.Mixin': RUNTIME + 'public @interface Mixin { Class<?> value(); }',
    ASM + '.Shadow': 'public @interface Shadow {}',
    ASM + '.Final': 'public @interface Final {}',
    ASM + '.injection.At': 'public @interface At { String value(); }',
    ASM + '.injection.Inject': RUNTIME + '''
        public @interface Inject { String method(); At at(); boolean cancellable(); }
    ''',
    CALLBACK: '''
        public class CallbackInfoReturnable<T> {
            private boolean cancelled;
            private T value;
            public void setReturnValue(T value) { this.value = value; cancelled = true; }
            public boolean isCancelled() { return cancelled; }
            public T getReturnValue() { return value; }
        }
    ''',
    'fixture.Head': f'''
        import java.lang.reflect.Method;
        import {ASM}.Mixin;
        import {ASM}.injection.Inject;
        import {CALLBACK};
        public final class Head {{
            private final Object hook;
            private final Method method;
            public Head(Object hook, Class<?> target, String field, Object registry, String selector) {{
                this.hook = hook;
                Class<?> mixin = hook.getClass().getSuperclass();
                if (mixin.getAnnotation(Mixin.class).value() != target) throw new AssertionError("wrong target");
                try {{
                    mixin.getField(field).set(hook, registry);
                }} catch (ReflectiveOperationException e) {{
                    throw new AssertionError(e);
                }}
                Method found = null;
                for (Method candidate : mixin.getDeclaredMethods()) {{
                    Inject inject = candidate.getAnnotation(Inject.class);
                    if (inject != null && inject.method().equals(selector) && inject.at().value().equals("HEAD")
                            && inject.cancellable()) {{
                        if (found != null) throw new AssertionError("multiple lookup hooks");
                        found = candidate;
                    }}
                }}
                if (found == null) throw new AssertionError("missing lookup hook for " + selector);
                method = found;
                method.setAccessible(true);
            }}
            public <T> CallbackInfoReturnable<T> call(Class<?> type) {{
                CallbackInfoReturnable<T> callback = new CallbackInfoReturnable<>();
                try {{
                    method.invoke(hook, type, callback);
                }} catch (ReflectiveOperationException e) {{
                    throw new AssertionError(e);
                }}
                return callback;
            }}
        }}
    ''',
    'fixture.RegistryCheck': f'''
        import java.util.Map;
        import java.util.function.Function;
        import {ENTITY};
        import {TILE};
        import {MANAGER};
        import {RENDER};
        import {DISPATCHER};
        import {TESR};
        public final class RegistryCheck {{
            private static class Mob extends Entity {{}}
            private static class ChildMob extends Mob {{}}
            private static class OtherMob extends Entity {{}}
            private static class NewMob extends Entity {{}}
            private static class Chest extends TileEntity {{}}
            private static class ChildChest extends Chest {{}}
            private static class OtherTile extends TileEntity {{}}
            private static class NewTile extends TileEntity {{}}

            private static void same(Object expected, Object actual, String message) {{
                if (actual != expected) throw new AssertionError(message);
            }}

            private static <T, R> void check(String mode, Map<Class<? extends T>, R> map,
                    Function<Class<? extends T>, R> lookup, Class<? extends T> exact, Class<? extends T> child,
                    Class<? extends T> other, Class<? extends T> added, R initial, R replacement, R unrelated,
                    R fallback) {{
                map.put(exact, initial);
                same(initial, lookup.apply(exact), "prime registered renderer");
                switch (mode) {{
                    case "replace": {{
                        int size = map.size();
                        map.put(exact, replacement);
                        if (map.size() != size) throw new AssertionError("replacement changed size");
                        same(replacement, lookup.apply(exact), "same-size replacement returned stale renderer");
                        break;
                    }}
                    case "swap": {{
                        map.put(other, unrelated);
                        same(unrelated, lookup.apply(other), "prime unrelated renderer");
                        int size = map.size();
                        map.remove(other);
                        map.put(added, unrelated);
                        if (map.size() != size) throw new AssertionError("key swap changed size");
                        same(initial, lookup.apply(exact), "key swap changed untouched renderer");
                        same(unrelated, lookup.apply(added), "new unrelated registration not visible");
                        same(fallback, lookup.apply(other), "removed key returned stale renderer after same-size swap");
                        break;
                    }}
                    case "fallback":
                        same(initial, lookup.apply(child), "inheritance");
                        same(fallback, lookup.apply(other), "miss");
                        break;
                    default: throw new AssertionError(mode);
                }}
            }}

            public static void main(String[] args) {{
                if (args[0].equals("entity")) {{
                    RenderManager target = new RenderManager();
                    Render<Entity> fallback = new Render<>();
                    target.getEntityRenderMap().put(Entity.class, fallback);
                    check(args[1], target.getEntityRenderMap(), target::getEntityClassRenderObject,
                            Mob.class, ChildMob.class, OtherMob.class, NewMob.class,
                            new Render<Mob>(), new Render<Mob>(), new Render<OtherMob>(), fallback);
                    if (args[1].equals("fallback")) {{
                        try {{
                            target.getEntityClassRenderObject(null);
                            throw new AssertionError("null entity class did not throw");
                        }} catch (NullPointerException expected) {{ /* vanilla requires a class */ }}
                    }}
                }} else {{
                    TileEntityRendererDispatcher target = new TileEntityRendererDispatcher();
                    check(args[1], target.renderers, target::getRenderer, Chest.class, ChildChest.class,
                            OtherTile.class, NewTile.class, new TileEntitySpecialRenderer<Chest>(),
                            new TileEntitySpecialRenderer<Chest>(), new TileEntitySpecialRenderer<OtherTile>(), null);
                    if (args[1].equals("fallback")) {{
                        same(null, target.getRenderer((Class<? extends TileEntity>) null), "null tile class");
                        same(null, target.getRenderer((TileEntity) null), "null tile instance");
                        same(target.getRenderer(Chest.class), target.getRenderer(new ChildChest()), "instance lookup");
                    }}
                }}
            }}
        }}
    ''',
})


def main():
    cases = [(kind, mode) for kind in ('entity', 'tile') for mode in ('replace', 'swap', 'fallback')]
    preserved = {'EntityRendererLightmapMixin', 'GuiToastMixin'}
    active_client = {name[len(PREFIX):] for name in CONFIG['client'] if name.startswith(PREFIX)}
    registration_ok = preserved <= active_client
    print(f'unrelated client micro-optimization registrations: {"passed" if registration_ok else "failed"}')
    with tempfile.TemporaryDirectory(prefix='renderer-registry-') as tmp:
        scratch = Path(tmp)
        sources = list(HOOK_SOURCES)
        for name, declaration in SOURCES.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
            sources.append(path)
        subprocess.run(['javac', '-source', '8', '-target', '8', '-d', tmp, *sources], cwd=tmp, check=True)
        passed = int(registration_ok)
        for kind, mode in cases:
            run = subprocess.run(['java', '-cp', tmp, 'fixture.RegistryCheck', kind, mode],
                                 cwd=tmp, capture_output=True, text=True)
            ok = (run.returncode, run.stdout, run.stderr) == (0, '', '')
            passed += int(ok)
            print(f'{kind} {mode}: {"passed" if ok else "failed"} (JVM exit {run.returncode})')
            if not ok:
                print(f'stdout={run.stdout!r}\nstderr={run.stderr}', end='\n')
    total = len(cases) + 1
    print(f'{passed}/{total} cases passed')
    return int(passed != total)


if __name__ == '__main__':
    raise SystemExit(main())
