#!/usr/bin/env python3
"""Run the block collision hook against headless world fixtures with a Java 8 JDK.

Set JAVA_HOME or put Java 8 on PATH. This compiles the real mixin source, but
simulates dispatch and providers; it does not start Minecraft or apply Mixin.
"""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]
MIXIN = 'dev.froyln.liteoptimizer.mixin.world.block_collisions.WorldMixin'
INJECTION = 'org.spongepowered.asm.mixin.injection'
LIMIT = 30_000_000

STUBS = {
    'javax.annotation.Nullable': 'public @interface Nullable {}',
    'org.spongepowered.asm.mixin.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
    f'{INJECTION}.At': 'public @interface At { String value(); }',
    f'{INJECTION}.Inject': '''
        public @interface Inject { String method(); At at(); boolean cancellable(); }
    ''',
    f'{INJECTION}.callback.CallbackInfoReturnable': '''
        public class CallbackInfoReturnable<T> {
            public T result;
            public void setReturnValue(T value) { result = value; }
        }
    ''',
    'net.minecraft.util.math.MathHelper': '''
        public class MathHelper {
            public static int floor(double x) { return (int) Math.floor(x); }
            public static int ceil(double x) { return (int) Math.ceil(x); }
        }
    ''',
    'net.minecraft.util.math.BlockPos': '''
        public class BlockPos {
            public int x, y, z;
            public static class PooledMutableBlockPos extends BlockPos {
                public static PooledMutableBlockPos retain() { return new PooledMutableBlockPos(); }
                public void setPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
                public void release() {}
            }
        }
    ''',
    'net.minecraft.util.math.AxisAlignedBB': '''
        public class AxisAlignedBB {
            public final double minX, minY, minZ, maxX, maxY, maxZ;
            public AxisAlignedBB(double x, double y, double z, double a, double b, double c) {
                minX = x; minY = y; minZ = z; maxX = a; maxY = b; maxZ = c;
            }
            public boolean intersects(AxisAlignedBB other) {
                return minX < other.maxX && maxX > other.minX
                    && minY < other.maxY && maxY > other.minY
                    && minZ < other.maxZ && maxZ > other.minZ;
            }
            public String toString() {
                return minX + "," + minY + "," + minZ + "->" + maxX + "," + maxY + "," + maxZ;
            }
        }
    ''',
    'net.minecraft.world.border.EnumBorderStatus': 'public enum EnumBorderStatus { STATIONARY }',
    'net.minecraft.world.border.WorldBorder': '''
        import net.minecraft.util.math.BlockPos;
        public class WorldBorder {
            public EnumBorderStatus getStatus() { return EnumBorderStatus.STATIONARY; }
            public double minX() { return -16; }
            public double maxX() { return 16; }
            public double minZ() { return -16; }
            public double maxZ() { return 16; }
            public boolean contains(BlockPos pos) {
                return pos.x + 1 > minX() && pos.x < maxX() && pos.z + 1 > minZ() && pos.z < maxZ();
            }
        }
    ''',
    'net.minecraft.entity.Entity': '''
        public class Entity {
            public final double x;
            private boolean outside;
            public Entity(double x, boolean outside) { this.x = x; this.outside = outside; }
            public boolean isOutsideBorder() { return outside; }
            public void setOutsideBorder(boolean outside) { this.outside = outside; }
        }
    ''',
    'net.minecraft.block.state.IBlockState': '''
        import java.util.List;
        import net.minecraft.entity.Entity;
        import net.minecraft.util.math.*;
        import net.minecraft.world.World;
        public class IBlockState {
            private final boolean solid;
            public IBlockState(boolean solid) { this.solid = solid; }
            public IBlockState getDefaultState() { return this; }
            public void addCollisionBoxToList(World world, BlockPos pos, AxisAlignedBB query,
                    List<AxisAlignedBB> out, Entity entity, boolean actualState) {
                if (solid) {
                    AxisAlignedBB box = new AxisAlignedBB(pos.x, pos.y, pos.z, pos.x+1, pos.y+1, pos.z+1);
                    if (box.intersects(query)) out.add(box);
                }
            }
        }
    ''',
    'net.minecraft.init.Blocks': '''
        import net.minecraft.block.state.IBlockState;
        public class Blocks {
            public static final IBlockState COBBLESTONE = new IBlockState(true);
            public static final IBlockState BEDROCK = new IBlockState(true);
            public static final IBlockState DIRT = new IBlockState(true);
            public static final IBlockState SEA_LANTERN = new IBlockState(true);
            public static final IBlockState STONE = new IBlockState(true);
            public static final IBlockState AIR = new IBlockState(false);
            public static final IBlockState SLAB = new IBlockState(false) {
                @Override public void addCollisionBoxToList(net.minecraft.world.World world,
                        net.minecraft.util.math.BlockPos pos, net.minecraft.util.math.AxisAlignedBB query,
                        java.util.List<net.minecraft.util.math.AxisAlignedBB> out,
                        net.minecraft.entity.Entity entity, boolean actualState) {
                    try {
                        if (!world.collidesWithAnyBlock(new net.minecraft.util.math.AxisAlignedBB(
                                5.25, 64.25, 5.25, 5.75, 64.75, 5.75))) throw new AssertionError();
                    } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
                    net.minecraft.util.math.AxisAlignedBB slab = new net.minecraft.util.math.AxisAlignedBB(
                            pos.x, pos.y, pos.z, pos.x + 1, pos.y + 0.5, pos.z + 1);
                    if (slab.intersects(query)) out.add(slab);
                }
            };
        }
    ''',
    'net.minecraft.world.WorldType': 'public enum WorldType { DEFAULT, DEBUG_ALL_BLOCK_STATES }',
    'net.minecraft.world.chunk.storage.ExtendedBlockStorage': '''
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.init.Blocks;
        public class ExtendedBlockStorage {
            public IBlockState get(int x, int y, int z) {
                if (x == 10 && y == 0 && z == 10) return Blocks.SLAB;
                if (x == 5 && y == 0 && z == 5) return Blocks.STONE;
                if (x == 7 && y == 0 && z == 7) return Blocks.COBBLESTONE;
                return Blocks.AIR;
            }
            public boolean isEmpty() { return false; }
        }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.init.Blocks;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
        public class Chunk {
            public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
            private final ExtendedBlockStorage[] sections = new ExtendedBlockStorage[16];
            public ExtendedBlockStorage[] getBlockStorageArray() { return sections; }
            private final boolean empty;
            public Chunk(boolean empty) { this.empty = empty; if (!empty) sections[4] = new ExtendedBlockStorage(); }
            public boolean isEmpty() { return empty; }
            public IBlockState getBlockState(BlockPos pos) {
                if (!empty && pos.x == 10 && pos.y == 64 && pos.z == 10) return Blocks.SLAB;
                return !empty && pos.x == 5 && pos.y == 64 && pos.z == 5 ? Blocks.STONE : Blocks.AIR;
            }
        }
    ''',
    'net.minecraft.world.World': f'''
        import java.lang.reflect.Method;
        import java.util.*;
        import {MIXIN};
        import dev.froyln.liteoptimizer.world.MoveBoxPool;
        import {INJECTION}.callback.CallbackInfoReturnable;
        import net.minecraft.entity.Entity;
        import net.minecraft.util.math.AxisAlignedBB;
        import net.minecraft.world.border.WorldBorder;
        import net.minecraft.world.chunk.Chunk;
        // In-game the hook is merged into World. Inherit it here to make its (World) cast valid.
        public class World extends WorldMixin {{
            public WorldType getWorldType() {{ return WorldType.DEFAULT; }}
            private final WorldBorder border = new WorldBorder();
            private final Chunk loaded = new Chunk(false);
            private final Chunk blank = new Chunk(true);
            private final boolean client;
            private static final Method HOOK;
            static {{
                try {{
                    HOOK = WorldMixin.class.getDeclaredMethod("liteoptimizer$collisionBoxesPerChunk",
                        Entity.class, AxisAlignedBB.class, boolean.class, List.class, CallbackInfoReturnable.class);
                    HOOK.setAccessible(true);
                }} catch (ReflectiveOperationException e) {{ throw new AssertionError(e); }}
            }}
            public World(boolean client) {{ this.client = client; }}
            public WorldBorder getWorldBorder() {{ return border; }}
            public boolean isInsideWorldBorder(Entity entity) {{
                return entity.x >= border.minX() && entity.x < border.maxX();
            }}
            protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {{
                // WorldClient short-circuits allowEmpty; WorldServer only checks its loaded map.
                return client ? allowEmpty || !getChunk(x, z).isEmpty() : present(x, z);
            }}
            private boolean present(int x, int z) {{ return x == 0 && z == 0; }}
            public Chunk getChunk(int x, int z) {{
                if (present(x, z)) return loaded;
                if (client) return blank;
                throw new AssertionError("Fetched absent server chunk " + x + "," + z);
            }}
            private boolean scan(Entity entity, AxisAlignedBB box, boolean checkOnly, List<AxisAlignedBB> out)
                    throws ReflectiveOperationException {{
                CallbackInfoReturnable<Boolean> cir = new CallbackInfoReturnable<>();
                HOOK.invoke(this, entity, box, checkOnly, out, cir);
                return cir.result;
            }}
            public List<AxisAlignedBB> getCollisionBoxes(Entity entity, AxisAlignedBB box) {{
                try {{
                List<AxisAlignedBB> out = dev.froyln.liteoptimizer.world.MoveBoxPool.allocate(box);
                if (scan(entity, box, false, out) != !out.isEmpty()) {{
                    throw new AssertionError("Regular scan result disagrees with the box list");
                }}
                return out;
                }} catch (ReflectiveOperationException e) {{ throw new AssertionError(e); }}
            }}
            public boolean collidesWithAnyBlock(AxisAlignedBB box) throws ReflectiveOperationException {{
                return scan(null, box, true, new ArrayList<>());
            }}
            public static void main(String[] args) throws ReflectiveOperationException {{
                World world = new World(Boolean.parseBoolean(args[0]));
                double x = Double.parseDouble(args[1]);
                double z = Double.parseDouble(args[2]);
                AxisAlignedBB box = new AxisAlignedBB(x, 64.25, z, x + .5, 64.75, z + .5);
                if (args.length == 3 && x == 42) {{
                    if (!world.collidesWithAnyBlock(new AxisAlignedBB(7,64,7,8,65,8))) throw new AssertionError();
                    if (world.collidesWithAnyBlock(new AxisAlignedBB(8,64,7,9,65,8))) throw new AssertionError();
                    AxisAlignedBB stone = new AxisAlignedBB(5,64,5,6,65,6);
                    AxisAlignedBB slab = new AxisAlignedBB(10,64,10,11,65,11);
                    List<AxisAlignedBB> outer = MoveBoxPool.query(world, null, stone);
                    List<AxisAlignedBB> inner = MoveBoxPool.query(world, null, slab);
                    if (outer == inner || outer.size() != 1 || inner.size() != 1) throw new AssertionError();
                    MoveBoxPool.release();
                    if (outer.size() != 1 || inner.size() != 1) throw new AssertionError();
                    MoveBoxPool.skip();
                    MoveBoxPool.release();
                    if (outer.size() != 1) throw new AssertionError();
                    MoveBoxPool.release();
                    if (outer != MoveBoxPool.query(world, null, stone) || outer.size() != 1) throw new AssertionError();
                    MoveBoxPool.release();
                    if (world.getCollisionBoxes(null, stone) == outer) throw new AssertionError();
                    return;
                }}
                if (args.length == 3) {{
                    System.out.println(world.collidesWithAnyBlock(box));
                }} else {{
                    Entity entity = new Entity(Double.parseDouble(args[3]), Boolean.parseBoolean(args[4]));
                    System.out.println(world.getCollisionBoxes(entity, box));
                    System.out.println("outside=" + entity.isOutsideBorder());
                }}
            }}
        }}
    ''',
}


def jdk(name):
    home = os.environ.get('JAVA_HOME')
    return str(Path(home) / 'bin' / name) if home else name


class BlockCollisionBoundariesTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        scratch = tempfile.TemporaryDirectory(prefix='block-collision-boundaries-')
        cls.addClassCleanup(scratch.cleanup)
        cls.classes = Path(scratch.name)
        sources = [ROOT / 'src/main/java' / (MIXIN.replace('.', '/') + '.java')]
        sources.append(ROOT / 'src/main/java/dev/froyln/liteoptimizer/world/MoveBoxPool.java')
        for name, body in STUBS.items():
            source = cls.classes / (name.replace('.', '/') + '.java')
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text(f'package {name.rpartition(".")[0]};\n{body}', encoding='utf-8')
            sources.append(source)
        subprocess.run([jdk('javac'), '-proc:none', '-d', cls.classes, *sources], check=True)

    def check_scan(self, expected, client, x, z, *entity):
        args = [str(value).lower() for value in (client, x, z, *entity)]
        result = subprocess.run([jdk('java'), '-cp', self.classes, 'net.minecraft.world.World', *args],
                                capture_output=True, text=True)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stderr, '')
        self.assertEqual(result.stdout, expected)

    def test_world_border_barrier_in_blank_client_chunk(self):
        self.check_scan('[16.0,64.0,5.0->17.0,65.0,6.0]\noutside=false\n',
                        True, 15.75, 5.25, 15.75, True)

    def test_outside_border_flag_updates_in_blank_client_chunk(self):
        self.check_scan('[]\noutside=true\n', True, 18.25, 5.25, 18.25, False)

    def test_check_only_hits_hard_limits_in_blank_client_chunks(self):
        # The scan includes one padded column, so these hit +30M and -30M-1 respectively.
        for coord in (LIMIT - .75, -LIMIT + .25):
            for x, z in ((coord, 5.25), (5.25, coord)):
                with self.subTest(x=x, z=z):
                    self.check_scan('true\n', True, x, z)

    def test_check_only_in_bounds_ignores_world_border(self):
        for coord in (LIMIT - 1.75, -LIMIT + 1.25):
            for x, z in ((coord, 5.25), (5.25, coord)):
                with self.subTest(x=x, z=z):
                    self.check_scan('false\n', True, x, z)

    def test_regular_scan_does_not_fetch_absent_server_chunk(self):
        self.check_scan('[]\noutside=false\n', False, 15.75, 5.25, 15.75, True)

    def test_check_only_does_not_fetch_absent_server_chunk_at_hard_limit(self):
        self.check_scan('false\n', False, LIMIT - .75, 5.25)

    def test_loaded_solid_block_still_collides(self):
        self.check_scan('[5.0,64.0,5.0->6.0,65.0,6.0]\noutside=false\n',
                        True, 5.25, 5.25, 5.25, False)
        self.check_scan('true\n', True, 5.25, 5.25)

    def test_nested_pool_ownership(self):
        self.check_scan('', True, 42, 0)

    def test_reentrant_partial_block(self):
        self.check_scan('[10.0,64.0,10.0->11.0,64.5,11.0]\noutside=false\n',
                        True, 10.25, 10.25, 10.25, False)

    def test_loaded_air_still_does_not_collide(self):
        self.check_scan('[]\noutside=false\n', False, 8.25, 8.25, 8.25, False)
        self.check_scan('false\n', False, 8.25, 8.25)


if __name__ == '__main__':
    unittest.main()
