#!/usr/bin/env python3
"""Exercise the production tile-entity cull decision without Minecraft or GL."""
from pathlib import Path
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parent.parent
HELPER = ROOT / 'src/main/java/dev/froyln/liteoptimizer/render/TileEntityFrustum.java'
CULLING = 'net/minecraft/client/renderer/culling/'
RENDERER = 'net/minecraft/client/renderer/tileentity/'
TILE = 'net/minecraft/tileentity/'
SOURCES = {
    CULLING + 'ICamera.java': '''
package net.minecraft.client.renderer.culling;
public interface ICamera {}
''',
    CULLING + 'Frustum.java': '''
package net.minecraft.client.renderer.culling;
public final class Frustum implements ICamera {
    private final double lowY, highY;
    public Frustum(double lowY, double highY) {
        this.lowY = lowY;
        this.highY = highY;
    }
    // Orthographic volume: x and z in [-4, 4], y in [lowY, highY].
    public boolean isBoxInFrustum(double x0, double y0, double z0,
                                  double x1, double y1, double z1) {
        return x1 > -4 && x0 < 4 && y1 > lowY && y0 < highY && z1 > -4 && z0 < 4;
    }
}
''',
    'net/minecraft/util/math/BlockPos.java': '''
package net.minecraft.util.math;
public final class BlockPos {
    public int getX() { return 0; }
    public int getY() { return 64; }
    public int getZ() { return 0; }
}
''',
    TILE + 'TileEntity.java': '''
package net.minecraft.tileentity;
import net.minecraft.util.math.BlockPos;
public class TileEntity {
    public BlockPos getPos() { return new BlockPos(); }
}
''',
    TILE + 'TileEntityEndGateway.java': '''
package net.minecraft.tileentity;
public final class TileEntityEndGateway extends TileEntity {
    private final boolean spawning, coolingDown;
    public TileEntityEndGateway(boolean spawning, boolean coolingDown) {
        this.spawning = spawning;
        this.coolingDown = coolingDown;
    }
    public boolean isSpawning() { return spawning; }
    public boolean isCoolingDown() { return coolingDown; }
}
''',
    RENDERER + 'TileEntitySpecialRenderer.java': '''
package net.minecraft.client.renderer.tileentity;
import net.minecraft.tileentity.TileEntity;
public class TileEntitySpecialRenderer<T extends TileEntity> {
    private final boolean global;
    public TileEntitySpecialRenderer(boolean global) { this.global = global; }
    public boolean isGlobalRenderer(T tile) { return global; }
}
''',
    RENDERER + 'TileEntityRendererDispatcher.java': '''
package net.minecraft.client.renderer.tileentity;
import net.minecraft.tileentity.TileEntity;
public final class TileEntityRendererDispatcher {
    public static final TileEntityRendererDispatcher instance = new TileEntityRendererDispatcher();
    public TileEntitySpecialRenderer<TileEntity> renderer;
    public TileEntitySpecialRenderer<TileEntity> getRenderer(TileEntity tile) { return renderer; }
}
''',
    'TileEntityFrustumCheck.java': '''
import java.util.ArrayList;
import java.util.List;
import dev.froyln.liteoptimizer.render.TileEntityFrustum;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityEndGateway;

public class TileEntityFrustumCheck {
    private static final List<String> failures = new ArrayList<>();
    private static int checks;

    private static void check(String name, Frustum view, TileEntity tile,
                              TileEntitySpecialRenderer<TileEntity> renderer, boolean outside) {
        TileEntityRendererDispatcher.instance.renderer = renderer;
        TileEntityFrustum.enter(view);
        try {
            checks++;
            if (TileEntityFrustum.isOutside(tile) != outside) failures.add(name);
        } finally {
            TileEntityFrustum.exit();
        }
    }

    public static void main(String[] args) {
        Frustum above = new Frustum(80, 84);
        Frustum below = new Frustum(44, 48);
        Frustum aroundBlock = new Frustum(63, 66);
        TileEntity ordinary = new TileEntity();
        TileEntitySpecialRenderer<TileEntity> local = new TileEntitySpecialRenderer<>(false);
        TileEntitySpecialRenderer<TileEntity> global = new TileEntitySpecialRenderer<>(true);
        check("ordinary renderer outside", above, ordinary, local, true);
        check("ordinary renderer in view", aroundBlock, ordinary, local, false);
        check("global renderer outside", above, ordinary, global, false);
        check("no renderer outside", above, ordinary, null, false);
        check("idle gateway outside", above, new TileEntityEndGateway(false, false), local, true);

        // The gateway box ends at y=66 and starts at y=63. At mid-animation,
        // both beams reach these views while the small block box misses them.
        check("visible spawning gateway beam culled", above,
              new TileEntityEndGateway(true, false), local, false);
        check("visible cooldown gateway beam culled", below,
              new TileEntityEndGateway(false, true), local, false);

        // After exit(), no camera is active and nothing is culled.
        TileEntityFrustum.enter(above);
        TileEntityFrustum.exit();
        checks++;
        if (TileEntityFrustum.isOutside(ordinary)) failures.add("stale camera after exit");

        if (!failures.isEmpty()) {
            System.err.println(failures.size() + "/" + checks + " headless checks failed: " + failures);
            System.exit(1);
        }
        System.out.println(checks + " headless tile-entity frustum checks passed");
    }
}
''',
}

with tempfile.TemporaryDirectory(prefix='tile-entity-frustum-') as temp:
    sources = []
    for name, source in SOURCES.items():
        path = Path(temp) / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source, encoding='utf-8')
        sources.append(str(path))
    compile_result = subprocess.run(['javac', '-d', temp, str(HELPER), *sources])
    if compile_result.returncode:
        raise SystemExit(compile_result.returncode)
    run_rc = subprocess.run(['java', '-cp', temp, 'TileEntityFrustumCheck']).returncode
    if run_rc:
        raise SystemExit(run_rc)

import json
mixin_config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text(encoding='utf-8'))
assert 'render.tile_entity_frustum.EntityRendererMixin' in mixin_config['client'], \
    'EntityRendererMixin must be registered in mixins.liteoptimizer.json'
world_renderer = (ROOT / 'src/main/java/dev/froyln/liteoptimizer/mixin/render/sodium/features/chunk_rendering/MixinWorldRenderer.java').read_text(encoding='utf-8')
assert 'finally' in world_renderer and 'TileEntityFrustum.exit();' in world_renderer, \
    'MixinWorldRenderer must call TileEntityFrustum.exit() in a finally block'
print('TileEntityFrustum wiring checks passed')
