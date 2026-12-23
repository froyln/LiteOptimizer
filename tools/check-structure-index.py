#!/usr/bin/env python3
"""Exercise structure lookup hooks against Minecraft 1.12.2 classes on a bounded heap."""
from importlib import import_module
import os
from pathlib import Path
import subprocess
import tempfile

deps = import_module('check-dependencies')
java, javac = deps.jdk_commands()
source = Path(__file__).resolve().parents[1] / 'src/main/java/dev/froyln/liteoptimizer/mixin/world/structure_lookup_index/MapGenStructureMixin.java'
minecraft = Path.home() / '.gradle/caches/minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar'
classpath = os.pathsep.join(map(str, [minecraft, deps.binary_jar('it.unimi.dsi/fastutil/7.1.0'),
    deps.binary_jar('com.google.guava/guava/21.0'), deps.binary_jar('org.spongepowered/mixin/0.7.4-SNAPSHOT'),
    deps.binary_jar('org.apache.logging.log4j/log4j-api/2.8.1'), deps.binary_jar('org.apache.logging.log4j/log4j-core/2.8.1')]))
fixture = """
import java.lang.reflect.*;
import dev.froyln.liteoptimizer.mixin.world.structure_lookup_index.MapGenStructureMixin;
import it.unimi.dsi.fastutil.longs.*;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.gen.structure.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

public class StructureCheck extends MapGenStructureMixin {
    protected void initializeStructureData(World world) {}
    static class Start extends StructureStart {
        public boolean equals(Object obj) { return obj instanceof Start; }
        public int hashCode() { return 1; }
        Start(int min, int max) {
            boundingBox = new StructureBoundingBox(min, 0, min, max, 255, max);
        }
    }
    static Method hook(String name, Class<?>... args) throws Exception {
        Method m = MapGenStructureMixin.class.getDeclaredMethod("liteoptimizer$" + name, args);
        m.setAccessible(true);
        return m;
    }
    public static void main(String[] args) throws Exception {
        StructureCheck index = new StructureCheck();
        Long2ObjectMap<StructureStart> map = new Long2ObjectOpenHashMap<>();
        Method put = hook("putIndexed", Long2ObjectMap.class, long.class, Object.class);
        Method query = hook("positionInStructure", World.class, BlockPos.class, CallbackInfoReturnable.class);
        Method at = hook("structureAt", BlockPos.class, CallbackInfoReturnable.class);
        BlockPos pos = new BlockPos(-1, 50, -1);
        put.invoke(index, map, 1L, new Start(-16, 0));
        CallbackInfoReturnable<Boolean> hit = new CallbackInfoReturnable<>("hit", true);
        query.invoke(index, null, pos, hit);
        assert hit.isCancelled() && hit.getReturnValueZ();
        put.invoke(index, map, 3L, new Start(128, 143));
        put.invoke(index, map, 3L, new Start(256, 271));
        CallbackInfoReturnable<Boolean> retained = new CallbackInfoReturnable<>("retained", true);
        query.invoke(index, null, pos, retained);
        assert retained.getReturnValueZ() : "replacement removed an unrelated equal start";
        Start large = new Start(Integer.MIN_VALUE, Integer.MAX_VALUE);
        put.invoke(index, map, 2L, large);
        assert map.get(2L) == large;
        CallbackInfoReturnable<Boolean> vanilla = new CallbackInfoReturnable<>("fallback", true);
        query.invoke(index, null, pos, vanilla);
        assert !vanilla.isCancelled();
        CallbackInfoReturnable<StructureStart> start = new CallbackInfoReturnable<>("start", true);
        at.invoke(index, pos, start);
        assert !start.isCancelled();
        System.out.println("PASS indexed negative coordinates and bounded vanilla fallback");
    }
}
"""
with tempfile.TemporaryDirectory() as tmp:
    # Minecraft's logging configuration assumes a running server GUI.
    (Path(tmp) / 'log4j2.xml').write_text('<Configuration><Loggers><Root level="warn"/></Loggers></Configuration>')
    test = Path(tmp) / 'StructureCheck.java'
    test.write_text(fixture)
    subprocess.run([javac, '-proc:none', '-cp', classpath, '-d', tmp, source, test], check=True)
    subprocess.run([java, '-ea', '-Xmx64m', '-cp', tmp + os.pathsep + classpath, 'StructureCheck'],
                   cwd=tmp, check=True, timeout=15)
