#!/usr/bin/env python3
"""A block at y 255 gives a height of 256; the column below it must stay in shade, and clear up when it goes."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

STUBS = {
    'net.minecraft.block.state.IBlockState': 'public class IBlockState { final int o; public IBlockState(int o) { this.o = o; } public int getLightOpacity() { return o; } public int getLightValue() { return 0; } }',
    'net.minecraft.block.Block': 'public class Block { final net.minecraft.block.state.IBlockState s = new net.minecraft.block.state.IBlockState(0); public net.minecraft.block.state.IBlockState getDefaultState() { return s; } }',
    'net.minecraft.init.Blocks': 'public class Blocks { public static final net.minecraft.block.Block AIR = new net.minecraft.block.Block(); }',
    'net.minecraft.util.math.BlockPos': 'public class BlockPos { public final int x, y, z; public BlockPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; } public int getX() { return x; } public int getY() { return y; } public int getZ() { return z; } }',
    'net.minecraft.world.EnumSkyBlock': 'public enum EnumSkyBlock { SKY, BLOCK }',
    'net.minecraft.world.WorldProvider': 'public class WorldProvider { public boolean hasSkyLight() { return true; } }',
    'net.minecraft.world.World': '''public class World {
        public final WorldProvider provider = new WorldProvider(); public boolean isRemote;
        public net.minecraft.world.chunk.IChunkProvider chunks;
        public net.minecraft.world.chunk.IChunkProvider getChunkProvider() { return chunks; }
        public void markBlockRangeForRenderUpdate(int a, int b, int c, int d, int e, int f) {}
        public int getSeaLevel() { return 63; }
        public boolean isAreaLoaded(net.minecraft.util.math.BlockPos p, int r) { return true; }
        public boolean isAreaLoaded(net.minecraft.util.math.BlockPos p, int r, boolean e) { return true; }
        public boolean isAreaLoaded(net.minecraft.util.math.BlockPos a, net.minecraft.util.math.BlockPos b) { return true; } }''',
    'net.minecraft.world.chunk.IChunkProvider': 'public interface IChunkProvider { Chunk getLoadedChunk(int x, int z); }',
    'net.minecraft.world.chunk.NibbleArray': 'public class NibbleArray { final byte[] d = new byte[2048]; public byte[] getData() { return d; } }',
    'net.minecraft.world.chunk.storage.ExtendedBlockStorage': '''public class ExtendedBlockStorage {
        final net.minecraft.block.state.IBlockState[] s = new net.minecraft.block.state.IBlockState[4096];
        final net.minecraft.world.chunk.NibbleArray b = new net.minecraft.world.chunk.NibbleArray(), k = new net.minecraft.world.chunk.NibbleArray();
        public ExtendedBlockStorage(int y, boolean sky) {}
        public net.minecraft.block.state.IBlockState get(int x, int y, int z) { net.minecraft.block.state.IBlockState v = s[y << 8 | z << 4 | x]; return v == null ? net.minecraft.init.Blocks.AIR.getDefaultState() : v; }
        public void set(int x, int y, int z, net.minecraft.block.state.IBlockState v) { s[y << 8 | z << 4 | x] = v; }
        public boolean isEmpty() { return false; }
        public net.minecraft.world.chunk.NibbleArray getSkyLight() { return k; }
        public net.minecraft.world.chunk.NibbleArray getBlockLight() { return b; } }''',
    'net.minecraft.world.chunk.Chunk': '''public class Chunk {
        public static final net.minecraft.world.chunk.storage.ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
        public final int x, z; final net.minecraft.world.World w; public final int[] h = new int[256];
        final net.minecraft.world.chunk.storage.ExtendedBlockStorage[] a = new net.minecraft.world.chunk.storage.ExtendedBlockStorage[16];
        public Chunk(net.minecraft.world.World w, int x, int z) { this.w = w; this.x = x; this.z = z;
            for (int i = 0; i < 16; i++) { a[i] = new net.minecraft.world.chunk.storage.ExtendedBlockStorage(i << 4, true); java.util.Arrays.fill(a[i].getSkyLight().getData(), (byte) -1); } }
        public net.minecraft.world.World getWorld() { return w; }
        public net.minecraft.world.chunk.storage.ExtendedBlockStorage[] getBlockStorageArray() { return a; }
        public int[] getHeightMap() { return h; } public int getHeightValue(int x, int z) { return h[z << 4 | x]; }
        public int getTopFilledSegment() { return 240; }
        public void setModified(boolean m) {} public void setLightPopulated(boolean p) {} }''',
    'Check': '''
        import net.minecraft.block.state.IBlockState; import net.minecraft.world.World; import net.minecraft.world.chunk.*;
        import dev.froyln.liteoptimizer.world.starlight.*;
        public class Check {
            static int sky(Chunk c, int x, int y, int z) { return StarlightCore.getNibble(c.getBlockStorageArray()[y >> 4].getSkyLight().getData(), x, y & 15, z); }
            static void expect(int want, int got, String what) { if (want != got) throw new AssertionError(what + ": expected " + want + ", got " + got); }
            public static void main(String[] args) {
                World world = new World();
                Chunk[] grid = new Chunk[25];
                for (int i = 0; i < 25; i++) grid[i] = new Chunk(world, i / 5 - 2, i % 5 - 2);
                world.chunks = (x, z) -> x < -2 || x > 2 || z < -2 || z > 2 ? null : grid[(x + 2) * 5 + z + 2];
                Chunk c = grid[12];
                // a 5x5 roof on the last layer, then the same roof one block lower for comparison
                for (int roof : new int[]{255, 254}) {
                    for (int x = 5; x < 10; x++) for (int z = 5; z < 10; z++) {
                        c.getBlockStorageArray()[15].set(x, roof & 15, z, new IBlockState(255));
                        StarlightEngine.relightBlock(c, x, roof + 1, z, c.h, 0);
                    }
                    expect(roof + 1, c.h[7 << 4 | 7], "height");
                    expect(14, sky(c, 5, roof - 1, 7), "roof edge " + roof);
                    expect(12, sky(c, 7, roof - 1, 7), "roof centre " + roof);
                    expect(12, sky(c, 7, 100, 7), "far below " + roof);
                    for (int x = 5; x < 10; x++) for (int z = 5; z < 10; z++) {
                        c.getBlockStorageArray()[15].set(x, roof & 15, z, null);
                        StarlightEngine.relightBlock(c, x, roof, z, c.h, 0);
                    }
                    expect(0, c.h[7 << 4 | 7], "height after removal");
                    for (int y = 0; y < 256; y++) expect(15, sky(c, 7, y, 7), "after removal of " + roof + " at " + y);
                }
                System.out.println("light under blocks at the height limit is right");
            }
        }''',
}

if __name__ == '__main__':
    java, javac = import_module('check-dependencies').jdk_commands()
    package = Path(__file__).resolve().parent.parent / 'src/main/java/dev/froyln/liteoptimizer/world/starlight'
    with tempfile.TemporaryDirectory(prefix='lite-light-limit-') as temp:
        sources = [str(p) for p in sorted(package.glob('*.java'))]
        for name, body in STUBS.items():
            path = Path(temp) / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            package_line = f'package {name.rpartition(".")[0]};\n' if '.' in name else ''
            path.write_text(package_line + body)
            sources.append(str(path))
        subprocess.run([javac, '-nowarn', '-d', temp, *sources], check=True)
        raise SystemExit(subprocess.run([java, '-cp', temp, 'Check']).returncode)
