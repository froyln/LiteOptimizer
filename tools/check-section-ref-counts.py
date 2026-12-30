#!/usr/bin/env python3
"""Compare SectionRefCounts with a plain walk over the blocks, for every palette width."""
from importlib import import_module
from pathlib import Path
import subprocess
import tempfile

STUBS = {
    'net/minecraft/block/Block.java': '''package net.minecraft.block;
public class Block { final boolean ticks; public Block(boolean ticks) { this.ticks = ticks; }
    public boolean getTickRandomly() { return ticks; } }''',
    'net/minecraft/block/material/Material.java': '''package net.minecraft.block.material;
public class Material { public static final Material AIR = new Material(), ROCK = new Material(), WATER = new Material(), LAVA = new Material(); }''',
    'net/minecraft/block/state/IBlockState.java': '''package net.minecraft.block.state;
public interface IBlockState { net.minecraft.block.Block getBlock(); net.minecraft.block.material.Material getMaterial(); }''',
    'net/minecraft/init/Blocks.java': '''package net.minecraft.init;
public class Blocks { public static final net.minecraft.block.Block AIR = new net.minecraft.block.Block(false); }''',
    'net/minecraft/world/chunk/IBlockStatePalette.java': '''package net.minecraft.world.chunk;
public interface IBlockStatePalette { net.minecraft.block.state.IBlockState getBlockState(int id); }''',
    'Check.java': '''
import dev.froyln.liteoptimizer.world.chunk.*;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import java.util.Random;
public class Check {
    static IBlockState state(Block block, Material material) {
        return new IBlockState() {
            public Block getBlock() { return block; }
            public Material getMaterial() { return material; }
        };
    }
    public static void main(String[] args) {
        Random random = new Random(1);
        for (int bits : new int[] {4, 5, 6, 7, 8, 13}) for (int round = 0; round < 60; round++) {
            IBlockState[] palette = new IBlockState[1 << bits];
            Material[] materials = {Material.ROCK, Material.WATER, Material.LAVA};
            for (int i = 0; i < palette.length; i++) {
                int kind = random.nextInt(6);
                palette[i] = kind == 0 ? null : kind == 1 ? state(Blocks.AIR, Material.AIR)
                        : state(new Block(random.nextBoolean()), materials[random.nextInt(3)]);
            }
            if (round == 0) java.util.Arrays.fill(palette, state(new Block(true), Material.WATER)); // full counts
            if (round == 1) java.util.Arrays.fill(palette, state(new Block(true), Material.LAVA));
            long mask = (1L << bits) - 1;
            long[] data = new long[(4096 * bits + 63) / 64];
            int blocks = 0, ticking = 0, water = 0, lava = 0, id = 0;
            for (int i = 0; i < 4096; i++) {
                if (random.nextInt(4) == 0) id = random.nextInt(palette.length);
                FastBitArrayOps.setAt(data, bits, mask, 4096, i, id);
                IBlockState s = palette[id];
                if (s == null) continue;
                if (s.getBlock() != Blocks.AIR) { blocks++; if (s.getBlock().getTickRandomly()) ticking++; }
                if (s.getMaterial() == Material.WATER) water++; else if (s.getMaterial() == Material.LAVA) lava++;
            }
            long c = SectionRefCounts.count(data, bits, i -> palette[i]);
            if ((c & 0xFFFF) != blocks || (c >>> 16 & 0xFFFF) != ticking || (c >>> 32 & 0xFFFF) != water || c >>> 48 != lava)
                throw new AssertionError("bits " + bits + " round " + round + ": " + Long.toHexString(c));
        }
        System.out.println("section reference counts match a plain walk");
    }
}''',
}

if __name__ == '__main__':
    java, javac = import_module('check-dependencies').jdk_commands()
    chunk = Path(__file__).resolve().parent.parent / 'src/main/java/dev/froyln/liteoptimizer/world/chunk'
    with tempfile.TemporaryDirectory(prefix='lite-section-ref-counts-') as temp:
        for name, code in STUBS.items():
            path = Path(temp) / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(code)
        sources = [str(Path(temp) / name) for name in STUBS] + [str(chunk / f'{n}.java') for n in ('SectionRefCounts', 'FastBitArrayOps')]
        subprocess.run([javac, '-d', temp, *sources], check=True)
        raise SystemExit(subprocess.run([java, '-cp', temp, 'Check']).returncode)
