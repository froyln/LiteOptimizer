#!/usr/bin/env python3
"""Verify block_entity_rendering mixins and meshing helpers on Java 8."""
from importlib import import_module
import json
from pathlib import Path
import subprocess
import tempfile

dependencies = import_module('check-dependencies')
java, javac = dependencies.jdk_commands()
ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'


def write_stubs(work, stubs):
    paths = []
    for name, decl in stubs.items():
        p = work / (name.replace('.', '/') + '.java')
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
        paths.append(str(p))
    return paths


def check_chest_mixin():
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    assert 'render.block_entity_rendering.ChestMixin' in config['client'], (
        'ChestMixin missing from mixins.liteoptimizer.json client list'
    )
    stubs = {
        'org.spongepowered.asm.mixin.Mixin': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Mixin { Class<?>[] value(); }
        ''',
        'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); String target() default ""; }',
        'org.spongepowered.asm.mixin.injection.Inject': '''
            @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
            public @interface Inject { String[] method(); At at(); boolean cancellable() default false; }
        ''',
        'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': 'public class CallbackInfo {}',
        'net.minecraft.tileentity.TileEntity': 'public class TileEntity {}',
        'net.minecraft.tileentity.TileEntityChest': 'public class TileEntityChest extends TileEntity {}',
        'dev.froyln.liteoptimizer.render.BlockEntityMesh': '''
            import java.util.*;
            import net.minecraft.tileentity.TileEntity;
            public class BlockEntityMesh {
                public static final List<TileEntity> invalidated = new ArrayList<>();
                public static void invalidate(TileEntity te) { invalidated.add(te); }
            }
        ''',
        'fixture.ChestMixinCheck': '''
            import java.lang.reflect.*;
            import dev.froyln.liteoptimizer.mixin.render.block_entity_rendering.ChestMixin;
            import dev.froyln.liteoptimizer.render.BlockEntityMesh;
            import net.minecraft.tileentity.TileEntityChest;
            import org.spongepowered.asm.mixin.Mixin;
            import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
            public class ChestMixinCheck extends ChestMixin {
                public static void main(String[] args) throws Exception {
                    if (ChestMixin.class.getAnnotation(Mixin.class).value()[0] != TileEntityChest.class) {
                        throw new AssertionError("ChestMixin must target TileEntityChest");
                    }
                    ChestMixinCheck instance = new ChestMixinCheck();
                    Method m = ChestMixin.class.getDeclaredMethod("liteoptimizer$invalidateNeighborChest", CallbackInfo.class);
                    m.setAccessible(true);
                    m.invoke(instance, new CallbackInfo());
                    if (BlockEntityMesh.invalidated.size() != 1 || BlockEntityMesh.invalidated.get(0) != instance) {
                        throw new AssertionError("expected BlockEntityMesh.invalidate(this)");
                    }
                    System.out.println("PASS ChestMixin: invalidates TileEntityChest on updateContainingBlockInfo");
                }
            }
        ''',
    }
    with tempfile.TemporaryDirectory(prefix='be-chest-') as tmp:
        work = Path(tmp)
        sources = write_stubs(work, stubs)
        sources.append(str(JAVA / 'dev/froyln/liteoptimizer/mixin/render/block_entity_rendering/ChestMixin.java'))
        subprocess.run([javac, '-proc:none', '-d', str(work), *sources], check=True)
        subprocess.run([java, '-ea', '-cp', str(work), 'fixture.ChestMixinCheck'], check=True)


def main():
    check_chest_mixin()
    print('All block entity rendering checks passed')


if __name__ == '__main__':
    raise SystemExit(main())
