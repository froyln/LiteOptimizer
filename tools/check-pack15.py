#!/usr/bin/env python3
"""Java 8 checks against ForgeGradle's offline stable_39 Minecraft and Mixin jars."""
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'src/main/java/dev/froyln/liteoptimizer'
RES = ROOT / 'src/main/resources'
CACHE = Path(os.environ.get('GRADLE_USER_HOME', Path.home() / '.gradle')) / 'caches'


def wiring():
    options = (SRC / 'config/Option.java').read_text()
    entries = re.findall(r'\b[A-Z][A-Z0-9_]*\("([a-z0-9_]+)",\s*\w+,\s*(true|false),', options)
    assert len(dict(entries)) == len(entries) == 96 and all(v == 'true' for _, v in entries)
    ui = (ROOT / 'src/main/java/me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text()
    assert 'liteOptToggle(Option.UNIFORM_NIBBLES, "liteoptimizer.options.uniform_nibbles"' in ui
    for locale in ('en_us', 'ru_ru', 'zh_cn'):
        lang = (RES / f'assets/sodium/lang/{locale}.lang').read_text()
        for prop in ('name', 'tooltip'):
            assert lang.count(f'liteoptimizer.options.uniform_nibbles.{prop}=') == 1
    cfg = json.loads((RES / 'mixins.liteoptimizer.json').read_text())
    for name in ('memory.uniform_nibbles.NibbleArrayMixin', 'world.fast_random_ticks.BlockCropsMixin',
                 'world.fast_random_ticks.BlockFarmlandMixin'):
        assert cfg['mixins'].count(name) == 1
    groups = ('world.async_chunk_io_read.', 'world.fast_worldgen_and_queries.')
    assert sum(m.startswith(groups) for m in cfg['mixins']) == 7
    assert not any(m.startswith(groups) for m in cfg['client'])


TEST = r"""
import java.lang.reflect.*;
import java.util.*;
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

    public static void main(String[] args) throws Exception {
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


if __name__ == '__main__':
    wiring()
    jars = [next(CACHE.glob(pattern)) for pattern in (
        'minecraft/net/minecraft/minecraft/1.12.2/stable/39/minecraftBin-1.12.2.jar',
        'modules-2/files-2.1/org.spongepowered/mixin/0.7.4-SNAPSHOT/*/mixin-0.7.4-SNAPSHOT.jar')]
    with tempfile.TemporaryDirectory() as tmp:
        path = Path(tmp) / 'Check.java'
        path.write_text(TEST)
        cp = os.pathsep.join(map(str, [tmp] + jars))
        subprocess.run(['javac', '-proc:none', '-cp', cp, '-d', tmp, path,
                        SRC / 'memory/CommonNbtKeys.java', SRC / 'world/starlight/StarlightCore.java',
                        SRC / 'mixin/memory/uniform_nibbles/NibbleArrayMixin.java'], check=True)
        subprocess.run(['java', '-ea', '-cp', cp, 'Check'], check=True)
        check_farms(tmp)
    print('PASS: farm scans, 96 defaults, common hooks, keys, nibble writes, raw aliases and Starlight')
