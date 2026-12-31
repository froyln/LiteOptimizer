#!/usr/bin/env python3
"""A wall that hides only the block a double chest or banner belongs to must not hide the rest of its model."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parent.parent / 'src/main/java/dev/froyln/liteoptimizer/render/occlusion'

if __name__ == '__main__':
    java, javac = import_module('check-dependencies').jdk_commands()
    culler = (ROOT / 'OcclusionCuller.java').read_text()
    start = culler.index('    private static void growToModel(')
    grow = culler[start:culler.index('\n    }\n', start) + 7]
    assert 'growToModel(te, tBoxes, off);' in culler, 'the snapshot no longer uses the model box'
    with tempfile.TemporaryDirectory(prefix='lite-tile-box-') as temp:
        source = Path(temp) / 'Check.java'
        source.write_text('''
import dev.froyln.liteoptimizer.render.occlusion.VoxelRayTracer;
class TileEntity {}
class TileEntityChest extends TileEntity { Object adjacentChestXPos, adjacentChestZPos; }
class TileEntityBanner extends TileEntity {}
class TileEntityPiston extends TileEntity {}
class TileEntityShulkerBox extends TileEntity { float open; float getProgress(float t) { return open; } }
public class Check {
''' + grow + '''
    // Eye at x 0.5; the block at (10, 64, 5) sits behind a wall at x 8 with only the given cells open.
    static boolean visible(TileEntity te, int openY, int openZ) {
        double[] b = {10, 64, 5, 11, 65, 6};
        growToModel(te, b, 0);
        return VoxelRayTracer.isBoxVisible(0.5, openY + 0.5, openZ + 0.5, b[0], b[1], b[2], b[3], b[4], b[5],
                (x, y, z) -> x == 8 && !(y == openY && z == openZ));
    }
    static void expect(boolean want, boolean got, String what) { if (want != got) throw new AssertionError(what); }
    public static void main(String[] args) {
        TileEntityChest single = new TileEntityChest(), pair = new TileEntityChest();
        pair.adjacentChestZPos = pair;
        TileEntityShulkerBox shut = new TileEntityShulkerBox(), open = new TileEntityShulkerBox();
        open.open = 1;
        expect(false, visible(single, 64, 7), "single chest behind a wall is culled");
        expect(true, visible(pair, 64, 6), "far half of a double chest");
        expect(true, visible(new TileEntityBanner(), 65, 5), "standing banner top");
        expect(true, visible(new TileEntityBanner(), 63, 5), "wall banner bottom");
        expect(false, visible(new TileEntityBanner(), 80, 30), "banner fully behind a wall is culled");
        expect(true, visible(new TileEntityPiston(), 65, 5), "moving piston");
        expect(false, visible(shut, 66, 5), "closed shulker box is culled");
        expect(true, visible(open, 65, 5), "open shulker box");
        System.out.println("culling boxes cover the whole model");
    }
}''')
        subprocess.run([javac, '-nowarn', '-d', temp, str(ROOT / 'VoxelRayTracer.java'), str(source)], check=True)
        raise SystemExit(subprocess.run([java, '-cp', temp, 'Check']).returncode)
