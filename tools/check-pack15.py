#!/usr/bin/env python3
"""Java 8 checks against ForgeGradle's offline stable_39 Minecraft and Mixin jars."""
import json
import pack15_ravine
import os
from pathlib import Path
import re
import subprocess
import tempfile
import sys

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'src/main/java/dev/froyln/liteoptimizer'
RES = ROOT / 'src/main/resources'
CACHE = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'


def wiring():
    options = (SRC / 'config/Option.java').read_text()
    entries = re.findall(r'\b[A-Z][A-Z0-9_]*\("([a-z0-9_]+)",\s*\w+,\s*(true|false),', options)
    assert len(dict(entries)) == len(entries) == 97 and all(v == 'true' for _, v in entries)
    ui = (ROOT / 'src/main/java/me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text()
    assert 'liteOptToggle(Option.UNIFORM_NIBBLES, "liteoptimizer.options.uniform_nibbles"' in ui
    assert 'liteOptToggle(Option.SCHEDULED_TICK_BUCKETS, "liteoptimizer.options.scheduled_tick_buckets"' in ui
    for locale in ('en_us', 'ru_ru', 'zh_cn'):
        lang = (RES / f'assets/sodium/lang/{locale}.lang').read_text()
        for prop in ('name', 'tooltip'):
            assert lang.count(f'liteoptimizer.options.scheduled_tick_buckets.{prop}=') == 1
            assert lang.count(f'liteoptimizer.options.uniform_nibbles.{prop}=') == 1
    for file in (SRC / 'mixin').rglob('*.java'):
        code = re.sub(r'//[^\n]*|/\*.*?\*/|"(?:[^"\\]|\\.)*"', '', file.read_text(), flags=re.S)
        if not re.search(r'@Mixin\s*\(', code):
            continue
        assert not re.search(r'->|::|new\s+[\w.<>?, ]+\((?:[^;{}()]|\([^;{}()]*\))*\)\s*\{', code), file
        assert len(re.findall(r'(?<!\.)\b(?:interface|enum|class)\s+\w+', code)) == 1, file
    cfg = json.loads((RES / 'mixins.liteoptimizer.json').read_text())
    for name in ('world.scheduled_tick_buckets.WorldServerMixin', 'memory.uniform_nibbles.NibbleArrayMixin', 'world.fast_random_ticks.BlockCropsMixin',
                 'world.fast_random_ticks.BlockFarmlandMixin'):
        assert cfg['mixins'].count(name) == 1
    groups = ('world.async_chunk_io_read.', 'world.fast_worldgen_and_queries.')
    assert sum(m.startswith(groups) for m in cfg['mixins']) == 12
    assert not any(m.startswith(groups) for m in cfg['client'])


TEST = r"""
import java.lang.reflect.*;
import dev.froyln.liteoptimizer.world.ScheduledTickBuckets;
import net.minecraft.world.NextTickListEntry;
import net.minecraft.util.math.BlockPos;
import java.util.*;
import net.minecraft.world.gen.*;
import dev.froyln.liteoptimizer.world.worldgen.NoiseRegions;
import dev.froyln.liteoptimizer.memory.CommonNbtKeys;
import dev.froyln.liteoptimizer.mixin.memory.uniform_nibbles.NibbleArrayMixin;
import dev.froyln.liteoptimizer.world.starlight.StarlightCore;
import net.minecraft.world.chunk.NibbleArray;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

public class Check extends NibbleArrayMixin {
    static final Class<?> TYPE = NibbleArrayMixin.class;
    static Field data;
    static Method write, expose;

    static Check fresh() throws Exception {
        Check a = new Check();
        Method init = TYPE.getDeclaredMethod("liteoptimizer$shareEmpty", CallbackInfo.class);
        init.setAccessible(true);
        init.invoke(a, new Object[]{null});
        return a;
    }

    byte[] bytes() throws Exception { return (byte[]) data.get(this); }

    void set(int i, int v) throws Exception {
        CallbackInfo ci = new CallbackInfo("setIndex", true);
        write.invoke(this, i, v, ci);
        if (!ci.isCancelled()) new NibbleArray(bytes()).setIndex(i, v);
    }

    static void equalBits(double[] a, double[] b) {
        assert a.length == b.length;
        for (int i = 0; i < a.length; i++) {
            assert Double.doubleToRawLongBits(a[i]) == Double.doubleToRawLongBits(b[i]) : i;
        }
    }

    static void noise() throws Exception {
        Random rng = new Random(1503);
        Field octaves = NoiseGeneratorOctaves.class.getDeclaredField("generatorCollection");
        Field levels = NoiseGeneratorPerlin.class.getDeclaredField("noiseLevels");
        octaves.setAccessible(true);
        levels.setAccessible(true);
        for (int i = 0; i < 256; i++) {
            long seed = rng.nextLong();
            int n = 1 + rng.nextInt(8);
            NoiseGeneratorOctaves o = new NoiseGeneratorOctaves(new Random(seed), n);
            NoiseGeneratorPerlin p = new NoiseGeneratorPerlin(new Random(seed), n);
            int x = rng.nextInt(), y = rng.nextInt(256), z = rng.nextInt();
            int h = i % 2 == 0 ? 1 : 5;
            double sx = rng.nextDouble() * 4, sz = rng.nextDouble() * 3;
            double[] buffer = new double[7 * h * 9 + 12];
            Arrays.fill(buffer, -7.0);
            double[] a = i % 3 == 0 ? null : buffer.clone();
            double[] b = a == null ? null : a.clone();
            equalBits(o.generateNoiseOctaves(a,x,y,z,7,h,9,sx,0.25,sz),
                NoiseRegions.octaves((NoiseGeneratorImproved[]) octaves.get(o),b,x,y,z,7,h,9,sx,0.25,sz));
            a = i % 3 == 0 ? null : i % 3 == 1 ? new double[1] : buffer.clone();
            b = a == null ? null : a.clone();
            equalBits(p.getRegion(a,x,z,7,9,sx,sz,1.7,0.53),
                NoiseRegions.simplex((NoiseGeneratorSimplex[]) levels.get(p),b,x,z,7,9,sx,sz,1.7,0.53));
        }
    }

    static void ticks() {
        Random random = new Random(115);
        for (int run = 0; run < 10; run++) {
            ScheduledTickBuckets actual = new ScheduledTickBuckets();
            TreeSet<NextTickListEntry> expected = new TreeSet<>();
            Set<NextTickListEntry> membership = new HashSet<>();
            List<NextTickListEntry> entries = new ArrayList<>();
            for (int i = 0; i < 20000; i++) {
                NextTickListEntry e = new NextTickListEntry(new BlockPos(random.nextInt(16000)), null);
                e.setScheduledTime(run == 0 ? 0 : random.nextInt(25) - 12);
                e.setPriority(run == 0 ? 0 : random.nextInt(6) - 3);
                if (membership.add(e)) {
                    assert expected.add(e) && actual.add(e);
                    entries.add(e);
                }
                if ((i & 7) == 0) {
                    NextTickListEntry removed = entries.get(random.nextInt(entries.size()));
                    assert expected.remove(removed) == actual.remove(removed);
                    if (!expected.contains(removed)) membership.remove(removed);
                }
                assert actual.size() == expected.size();
                if (!actual.isEmpty()) assert actual.first() == expected.first();
            }
            while (!expected.isEmpty()) {
                NextTickListEntry e = expected.pollFirst();
                assert actual.first() == e && actual.remove(e);
            }
            assert actual.isEmpty();
            NextTickListEntry a = entries.get(0), b = entries.get(1);
            actual.add(b);
            actual.add(a);
            assert !actual.add(a);
            NavigableSet<NextTickListEntry> view = actual.descendingSet();
            actual.remove(a);
            assert view.size() == 1 && view.first() == b;
            view.clear();
            assert actual.isEmpty();
        }
    }

    public static void main(String[] args) throws Exception {
        noise();
        ticks();
        data = TYPE.getDeclaredField("data");
        data.setAccessible(true);
        for (Method m : TYPE.getDeclaredMethods()) {
            m.setAccessible(true);
            if (m.getName().endsWith("$write")) write = m;
            if (m.getName().endsWith("$expose")) expose = m;
        }
        Check a = fresh(), b = fresh();
        NibbleArray ref = new NibbleArray();
        assert a.bytes() == b.bytes();
        for (int i = 0; i < 4096; i++) {
            a.set(i, 15);
            ref.setIndex(i, 15);
            assert Arrays.equals(a.bytes(), ref.getData());
        }
        assert Arrays.equals(b.bytes(), new byte[2048]);
        for (int i = 4095; i >= 0; i--) b.set(i, -1);
        assert a.bytes() == b.bytes();
        Random random = new Random(15);
        for (int i = 0; i < 30000; i++) {
            int index = random.nextInt(4096), value = random.nextInt();
            a.set(index, value);
            ref.setIndex(index, value);
            assert Arrays.equals(a.bytes(), ref.getData());
        }
        expose.invoke(b, new Object[]{null});
        byte[] raw = b.bytes();
        StarlightCore.setNibble(raw, 3, 7, 9, 2);
        assert new NibbleArray(b.bytes()).get(3, 7, 9) == 2;
        for (int i = 0; i < 4096; i++) b.set(i, 0);
        assert b.bytes() == raw && Arrays.equals(raw, new byte[2048]);
        Check external = new Check();
        data.set(external, raw);
        external.set(0, 42);
        assert raw[0] == 10;
        for (String key : new String[]{"id", "x", "Sections", "BlockLight", "Rotation"})
            assert CommonNbtKeys.canonical(new String(key)) == key;
        String custom = new String("mod:key");
        assert CommonNbtKeys.canonical(custom) == custom;
    }
}
"""


def check_farms(tmp):
    stubs = {
        'block.Block': 'public class Block {}',
        'block.BlockFarmland': 'public class BlockFarmland { public static final int MOISTURE = 0; }',
        'block.material.Material': 'public class Material { public static final Material WATER = new Material(); }',
        'init.Blocks': '''import net.minecraft.block.Block;
            public class Blocks { public static final Block AIR = new Block(), FARMLAND = new Block(); }''',
        'block.state.IBlockState': '''import net.minecraft.block.Block;
            import net.minecraft.block.material.Material;
            public class IBlockState {
                public Block block;
                public Material material;
                public int moisture;
                public Block getBlock() { return block; }
                public Material getMaterial() { return material; }
                public int getValue(int property) { return moisture; }
            }''',
        'world.chunk.storage.ExtendedBlockStorage': '''import net.minecraft.block.state.IBlockState;
            public class ExtendedBlockStorage {
                private final IBlockState[] cells = new IBlockState[4096];
                public IBlockState get(int x, int y, int z) {
                    if ((x|y|z) < 0 || (x|y|z) >= 16) throw new AssertionError();
                    int i = y*256 + z*16 + x;
                    if (cells[i] == null) cells[i] = new IBlockState();
                    return cells[i];
                }
            }''',
        'world.chunk.Chunk': '''import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
            public class Chunk {
                public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
                public ExtendedBlockStorage[] getBlockStorageArray() { return new ExtendedBlockStorage[16]; }
            }''',
        'world.WorldType': 'public enum WorldType { DEFAULT, DEBUG_ALL_BLOCK_STATES }',
        'world.World': '''import net.minecraft.world.chunk.Chunk;
            public class World {
                public WorldType getWorldType() { return WorldType.DEFAULT; }
                public Chunk getChunk(net.minecraft.util.math.BlockPos p) { return new Chunk(); }
            }''',
        'world.WorldServer': 'public class WorldServer extends World {}',
        'util.math.BlockPos': '''public class BlockPos {
            public int x,y,z;
            public int getX(){return x;} public int getY(){return y;} public int getZ(){return z;}
        }''',
    }
    sources = [SRC / 'world/FarmScan.java']
    for key, body in stubs.items():
        package, name = key.rsplit('.', 1)
        path = Path(tmp) / (name + '.java')
        path.write_text(f'package net.minecraft.{package};\n{body}')
        sources.append(path)
    test = Path(tmp) / 'FarmTest.java'
    test.write_text(r"""
import dev.froyln.liteoptimizer.world.FarmScan;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

class FarmTest {
    public static void main(String[] args) {
        WorldServer world = new WorldServer();
        BlockPos p = new BlockPos();
        p.y = 15;
        for (int r : new int[]{1,4}) for (p.x=-16; p.x<16; p.x++) for (p.z=-16; p.z<16; p.z++) {
            boolean local = (p.x-r)>>4 == (p.x+r)>>4 && (p.z-r)>>4 == (p.z+r)>>4;
            assert (FarmScan.sections(world,p,r) != null) == local;
        }
        ExtendedBlockStorage[] s = new ExtendedBlockStorage[16];
        assert !FarmScan.hasWater(s, 8, 15, 8);
        s[0] = new ExtendedBlockStorage();
        s[1] = new ExtendedBlockStorage();
        for (int x=3; x<=13; x++) for (int z=3; z<=13; z++) for (int y=14; y<=17; y++) {
            IBlockState cell = s[y>>4].get(x,y&15,z);
            cell.material = Material.WATER;
            assert FarmScan.hasWater(s,8,15,8) == (x>=4 && x<=12 && z>=4 && z<=12 && y>=15 && y<=16);
            cell.material = null;
        }
        Block crop = new Block();
        java.util.Random rng = new java.util.Random(15);
        for (int mask=0; mask<512; mask++) {
            float expected = 1;
            for (int i=0; i<9; i++) {
                int x=7+i%3, z=7+i/3;
                IBlockState soil = s[0].get(x,15,z);
                soil.block = rng.nextBoolean() ? Blocks.FARMLAND : Blocks.AIR;
                soil.moisture = rng.nextInt(8);
                float f = soil.block == Blocks.FARMLAND ? (soil.moisture>0 ? 3 : 1) : 0;
                expected += i==4 ? f : f/4;
                s[1].get(x,0,z).block = (mask & (1<<i)) != 0 ? crop : Blocks.AIR;
            }
            if ((mask & 0x145) != 0 || ((mask & 0x28) != 0 && (mask & 0x82) != 0)) expected /= 2;
            assert FarmScan.growth(crop,s,8,16,8) == expected;
        }
    }
}
""")
    subprocess.run(['javac', '-proc:none', '-d', tmp, *sources, test], check=True)
    subprocess.run(['java', '-ea', '-cp', tmp, 'FarmTest'], check=True)


def staging():
    """Use the production page allocator, replacing only GL/context dependencies."""
    source = ROOT / 'src/main/java/me/jellysquid/mods/sodium/client/gl/buffer/WorkerMeshStaging.java'
    body = source.read_text().split('public final class WorkerMeshStaging', 1)[1]
    body = body.replace('org.apache.logging.log4j.LogManager', 'LogManager')
    fixture = r"""
import java.util.*;
import java.nio.*;
import java.util.concurrent.*;
class ChunkVertexType {}
class DefaultModelVertexFormats {
    static final ChunkVertexType MODEL_VERTEX_HFP=new ChunkVertexType(), MODEL_VERTEX_SFP=new ChunkVertexType();
}
class EntityShadowBatcher { static boolean shader; static boolean isKorisShaderOrShadowActive(){return shader;} }
class LogManager {static LogManager getLogger(String name){return new LogManager();} void info(String s){}}
class ChunkMeshData {}
class RenderDevice {}
class GL31 { static int GL_COPY_READ_BUFFER; }
class GlBufferUsage { static int GL_STREAM_DRAW; }
class GlPersistentRingBuffer {
    int page=-1, draws;
    boolean failed;
    final Thread owner=Thread.currentThread();
    GlPersistentRingBuffer(RenderDevice device,int usage,int target,int alignment,int bytes){}
    boolean isFailed(){return failed;}
    ByteBuffer acquireSlice(int size){
        assert Thread.currentThread()==owner;
        page=(page+1)%3;
        return ByteBuffer.allocateDirect(size);
    }
    int getCurrentSliceOffset(){return page<<21;}
    void signalSliceDrawn(){assert Thread.currentThread()==owner; draws++;}
    void dispose(){assert Thread.currentThread()==owner;}
}
class StagingCheck {
    public static void main(String[] args) throws Exception {
        assert WorkerMeshStaging.create(null,new ChunkVertexType())==null;
        WorkerMeshStaging pool=WorkerMeshStaging.create(null,DefaultModelVertexFormats.MODEL_VERTEX_HFP);
        ChunkMeshData[] meshes=new ChunkMeshData[16];
        for(int i=0;i<16;i++) meshes[i]=new ChunkMeshData();
        assert pool.reserve(meshes[0],8)==null;
        ExecutorService workers=Executors.newFixedThreadPool(4);
        try {
            for(int round=0;round<9;round++) {
                pool.refresh();
                List<Future<ByteBuffer>> writes=new ArrayList<>();
                for(int i=0;i<16;i++) {
                    final int index=i;
                    writes.add(workers.submit(() -> {
                        ByteBuffer view=pool.reserve(meshes[index],131069);
                        view.putInt(0,index);
                        view.putInt(131065,index+100);
                        return view;
                    }));
                }
                for(Future<ByteBuffer> write:writes) write.get();
                assert pool.reserve(new ChunkMeshData(),1)==null;
                pool.refresh();
                Set<Integer> ranges=new HashSet<>();
                for(int i=0;i<16;i++){
                    ByteBuffer view=writes.get(i).get();
                    assert view.capacity()==131069 && view.order()==ByteOrder.nativeOrder();
                    assert view.getInt(0)==i && view.getInt(131065)==i+100;
                    assert pool.owns(meshes[i]);
                    int offset=pool.take(meshes[i]);
                    assert offset>>21==round%3 && offset%131072==0 && ranges.add(offset);
                    assert pool.take(meshes[i])==-1;
                }
            }
            assert pool.buffer().draws==144;
            EntityShadowBatcher.shader=true;
            pool.refresh();
            assert pool.reserve(meshes[0],16)==null;
            EntityShadowBatcher.shader=false;
            pool.buffer().failed=true;
            pool.refresh();
            assert pool.reserve(meshes[0],16)==null;
            pool.dispose();
            assert pool.reserve(meshes[0],16)==null;
        } finally {workers.shutdownNow();}
    }
}
public final class WorkerMeshStaging"""
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / 'WorkerMeshStaging.java'
        path.write_text(fixture + body)
        subprocess.run(['javac', '-proc:none', '-d', tmp, path], check=True)
        subprocess.run(['java', '-ea', '-cp', tmp, 'StagingCheck'], check=True)


def check_rows(jars):
    # Use Minecraft's real palettes, packed storage, resize path and nibble order.
    with tempfile.TemporaryDirectory() as tmp:
        files = {
            'IBlockState': 'package net.minecraft.block.state; public interface IBlockState {}',
            'Blocks': '''package net.minecraft.init;
                public class Blocks { public static final net.minecraft.block.Block AIR = new net.minecraft.block.Block(); }''',
            'Block': '''package net.minecraft.block;
                import net.minecraft.block.state.IBlockState;
                import net.minecraft.util.ObjectIntIdentityMap;
                public class Block {
                    public static final ObjectIntIdentityMap<IBlockState> BLOCK_STATE_IDS = new ObjectIntIdentityMap<>();
                    static { for (int i=0;i<4096;i++) BLOCK_STATE_IDS.put(new IBlockState(){}, i); }
                    public IBlockState getDefaultState() { return BLOCK_STATE_IDS.getByValue(0); }
                }'''
        }
        hook = (SRC / 'mixin/world/fast_bitarray/SectionDecodeMixin.java').read_text()
        body = hook.split('        for (int start =', 1)[1].split('        ci.cancel();')[0]
        files['Rows'] = '''import java.util.*;
            import net.minecraft.block.Block;
            import net.minecraft.block.state.IBlockState;
            import net.minecraft.world.chunk.*;
            public class Rows extends BlockStateContainer {
                void readRows(byte[] blocks, NibbleArray metadata) {
                    for (int start =''' + body.replace('bits == 4', 'storage.getBackingLongArray().length == 256') + '''
                }
                public static void main(String[] args) {
                    Random r = new Random(108);
                    for (int n=0;n<160;n++) {
                        byte[] ids = new byte[4096];
                        NibbleArray meta = new NibbleArray();
                        int count = new int[]{1, 4, 15, 16, 17, 65, 244, 4096}[n%8];
                        int state = 0;
                        for(int i=0;i<4096;i++) {
                            if(i%16==0 || (n%3!=0 && r.nextInt(10)==0)) state=r.nextInt(count);
                            if(n%3==0) state=(i/16)%count;
                            ids[i]=(byte)(state>>4);
                            meta.setIndex(i,state&15);
                        }
                        Rows ref=new Rows(), fast=new Rows();
                        ref.setDataFromNBT(ids,meta,null);
                        fast.readRows(ids,meta);
                        assert Arrays.equals(ref.storage.getBackingLongArray(),fast.storage.getBackingLongArray());
                        for(int i=0;i<4096;i++) assert ref.get(i)==fast.get(i);
                    }
                }
            }'''
        paths = []
        for name, code in files.items():
            path = Path(tmp) / (name + '.java')
            path.write_text(code)
            paths.append(path)
        libs = [next(CACHE.glob('modules-2/files-2.1/' + lib + '/*/*/*.jar')) for lib in (
            'com.google.guava/guava', 'org.apache.commons/commons-lang3', 'it.unimi.dsi/fastutil')]
        cp = os.pathsep.join(map(str, [tmp, jars[0]] + libs))
        subprocess.run(['javac', '-proc:none', '-cp', cp, '-d', tmp] + paths, check=True)
        subprocess.run(['java', '-ea', '-cp', cp, 'Rows'], check=True)
        print('PASS: 160 section decodes, packed words and all 655360 states across palette resizes')


def check_zoom(tmp, jars):
    # Exercise the actual overwrite bodies inside the three vanilla target hierarchies.
    source = 'import net.minecraft.world.gen.layer.*; import java.util.*;\n'
    cases = []
    for target in ('GenLayerZoom', 'GenLayerFuzzyZoom', 'GenLayerVoronoiZoom'):
        base = target.replace('Fuzzy', '')
        file = SRC / f'mixin/world/fast_worldgen_and_queries/{base}FastMixin.java'
        code = file.read_text()
        assert '@Overwrite\n    public int[] getInts(' in code and 'CallbackInfoReturnable' not in code
        body = code.split('@Overwrite', 1)[1].replace('== GenLayerZoom.class', '== TestGenLayerZoom.class')
        source += f'class Test{target} extends {target} {{ Test{target}(long s, GenLayer p) {{ super(s,p); }}\n' + body
        cases.append(f'compare(new {target}(s,p), new Test{target}(s,p),s);')
    source += """
class Layers {
    static void compare(GenLayer a, GenLayer b, long seed) {
        a.initWorldGenSeed(seed);
        b.initWorldGenSeed(seed);
        Random r = new Random(seed);
        for(int i=0;i<16;i++) {
            int x=r.nextInt(), z=r.nextInt(), w=4*(1+r.nextInt(12)), h=4*(1+r.nextInt(12));
            IntCache.resetIntCache();
            int[] ref=Arrays.copyOf(a.getInts(x,z,w,h),w*h);
            IntCache.resetIntCache();
            assert Arrays.equals(ref,Arrays.copyOf(b.getInts(x,z,w,h),w*h)) : a.getClass();
        }
    }
    public static void main(String[] args) {
        GenLayer p = new GenLayer(1) {
            public int[] getInts(int x,int z,int w,int h) {
                Random r=new Random(x*31L+z);
                int[] values=new int[w*h];
                for(int i=0;i<values.length;i++) values[i]=r.nextInt(5);
                return values;
            }
        };
        for(long s=-32;s<32;s++) {
    """ + '\n'.join(cases) + '}}}'
    path = Path(tmp) / 'Layers.java'
    path.write_text(source)
    guava = next(CACHE.glob('modules-2/files-2.1/com.google.guava/guava/*/*/guava-*.jar'))
    cp = os.pathsep.join(map(str, [tmp, jars[0], guava]))
    subprocess.run(['javac', '-proc:none', '-cp', cp, '-d', tmp, path], check=True)
    subprocess.run(['java', '-Xverify:all', '-ea', '-cp', cp, 'Layers'], check=True)
    print('PASS: #108 zoom, fuzzy zoom and Voronoi zoom match 3072 vanilla regions')


if __name__ == '__main__':
    for suite in ('check-block-collision-boundaries.py', 'check-pack12.py'):
        subprocess.run([sys.executable, ROOT / 'tools' / suite], check=True)
    staging()
    wiring()
    jars = [next(CACHE.glob(pattern)) for pattern in (
        'minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar',
        'modules-2/files-2.1/org.spongepowered/mixin/0.7.4-SNAPSHOT/*/mixin-0.7.4-SNAPSHOT.jar')]
    with tempfile.TemporaryDirectory() as tmp:
        check_rows(jars)
        check_zoom(tmp, jars)
        path = Path(tmp) / 'Check.java'
        path.write_text(TEST)
        # Use the real Minecraft entry ID and compareTo, without booting the block registry.
        block = Path(tmp) / 'Block.java'
        block.write_text('package net.minecraft.block; public class Block {'
                         'public static boolean isEqualTo(Block a, Block b) { return a==b; }}')
        pos = Path(tmp) / 'BlockPos.java'
        pos.write_text('package net.minecraft.util.math; public class BlockPos {'
                       'int x; public BlockPos(int x){this.x=x;} public BlockPos toImmutable(){return this;}'
                       'public int hashCode(){return x;} public boolean equals(Object o){return x==((BlockPos)o).x;}}')
        cp = os.pathsep.join(map(str, [tmp] + jars))
        subprocess.run(['javac', '-proc:none', '-cp', cp, '-d', tmp, path, block, pos,
                        SRC / 'world/ScheduledTickBuckets.java', SRC / 'world/worldgen/NoiseRegions.java',
                        SRC / 'memory/CommonNbtKeys.java', SRC / 'world/starlight/StarlightCore.java',
                        SRC / 'mixin/memory/uniform_nibbles/NibbleArrayMixin.java'], check=True)
        subprocess.run(['java', '-ea', '-cp', cp, 'Check'], check=True)
        check_farms(tmp)
    pack15_ravine.verify(CACHE, jars[0], SRC)
    print('PASS: concurrent staging, 256 vanilla noise seeds, tick order, farm scans, 97 defaults, common hooks, keys, nibble writes, raw aliases and Starlight')
