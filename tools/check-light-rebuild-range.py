#!/usr/bin/env python3
"""A light change must rebuild every section vanilla would (changed block +-1), and not a whole neighbourhood."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

CHECK = '''package dev.froyln.liteoptimizer.world.starlight;
import java.util.*;
public class Check {
    static Set<Integer> sections(int x1, int y1, int z1, int x2, int y2, int z2) {
        Set<Integer> s = new TreeSet<>(); // the +-1 is RenderGlobal's
        for (int x = (x1 - 1) >> 4; x <= (x2 + 1) >> 4; x++) for (int y = (y1 - 1) >> 4; y <= (y2 + 1) >> 4; y++)
            for (int z = (z1 - 1) >> 4; z <= (z2 + 1) >> 4; z++) s.add((x + 1) * 9 + (y + 1) * 3 + z + 1);
        return s;
    }
    static Set<Integer> marked(long d) {
        return sections(StarlightCore.dirtyMin(d, 0), StarlightCore.dirtyMin(d, 1), StarlightCore.dirtyMin(d, 2),
                StarlightCore.dirtyMax(d, 0), StarlightCore.dirtyMax(d, 1), StarlightCore.dirtyMax(d, 2));
    }
    public static void main(String[] args) {
        for (int i = 0; i < 4096; i++) {
            int x = i & 15, y = i >> 4 & 15, z = i >> 8;
            if (!marked(StarlightCore.addDirtyBlock(0L, x, y, z)).equals(sections(x, y, z, x, y, z))) throw new AssertionError("single block " + x + "," + y + "," + z);
        }
        Random r = new Random(1);
        for (int i = 0; i < 20000; i++) {
            long d = 0L; Set<Integer> vanilla = new TreeSet<>();
            for (int n = 1 + r.nextInt(6); n > 0; n--) {
                int x = r.nextInt(16), y = r.nextInt(16), z = r.nextInt(16);
                d = StarlightCore.addDirtyBlock(d, x, y, z); vanilla.addAll(sections(x, y, z, x, y, z));
            }
            if (!marked(d).containsAll(vanilla)) throw new AssertionError("missed a section");
        }
        System.out.println("light changes rebuild the sections vanilla rebuilds");
    }
}'''

if __name__ == '__main__':
    java, javac = import_module('check-dependencies').jdk_commands()
    package = Path(__file__).resolve().parent.parent / 'src/main/java/dev/froyln/liteoptimizer/world/starlight'
    engine = (package / 'StarlightEngine.java').read_text()
    flush = engine[engine.index('private void flushDirty()'):engine.index('private int getHeightAt')]
    assert flush.count('StarlightCore.dirtyM') == 6, 'flushDirty no longer marks only the changed range'
    with tempfile.TemporaryDirectory(prefix='lite-light-range-') as temp:
        source = Path(temp) / 'Check.java'
        source.write_text(CHECK)
        subprocess.run([javac, '-nowarn', '-d', temp, str(package / 'StarlightCore.java'), str(source)], check=True)
        raise SystemExit(subprocess.run([java, '-cp', temp, 'dev.froyln.liteoptimizer.world.starlight.Check']).returncode)
