"""Execute the cached vanilla tunnel loop twice, changing only the two position calls."""
from pathlib import Path
import os
import subprocess
import tempfile

STUBS = {
    'block.Block': '''import net.minecraft.block.state.IBlockState;
        public class Block {
            public IBlockState getDefaultState(){return () -> this;}
        }''',
    'block.state.IBlockState': 'public interface IBlockState { net.minecraft.block.Block getBlock(); }',
    'init.Blocks': '''import net.minecraft.block.*;
        public class Blocks {
            public static final Block STONE=new Block(), DIRT=new Block(), AIR=new Block();
            public static final BlockGrass GRASS=new BlockGrass();
            public static final BlockDynamicLiquid FLOWING_LAVA=new BlockDynamicLiquid(), FLOWING_WATER=new BlockDynamicLiquid();
            public static final BlockStaticLiquid WATER=new BlockStaticLiquid();
        }''',
    'util.math.BlockPos': '''public class BlockPos {
        int x,y,z;
        public BlockPos(int a,int b,int c){x=a;y=b;z=c;}
        public int getX(){return x;} public int getY(){return y;} public int getZ(){return z;}
        public static class MutableBlockPos extends BlockPos {
            public MutableBlockPos(){super(0,0,0);}
            public MutableBlockPos setPos(int a,int b,int c){x=a;y=b;z=c;return this;}
        }
    }''',
    'world.gen.MapGenBase': '''public class MapGenBase {
        public int range=8;
        public java.util.Random rand=new java.util.Random(7);
        public net.minecraft.world.World world=new net.minecraft.world.World();
    }''',
    'world.World': '''import net.minecraft.world.biome.Biome;
        public class World {
            public final java.util.List<String> visits=new java.util.ArrayList<>();
            public Biome getBiome(net.minecraft.util.math.BlockPos pos){
                visits.add(pos.getX()+","+pos.getY()+","+pos.getZ());
                return new Biome();
            }
        }''',
    'world.biome.Biome': '''public class Biome {
        public net.minecraft.block.state.IBlockState topBlock=net.minecraft.init.Blocks.GRASS.getDefaultState();
    }''',
    'world.chunk.ChunkPrimer': '''import net.minecraft.init.Blocks;
        import net.minecraft.block.Block;
        import net.minecraft.block.state.IBlockState;
        public class ChunkPrimer {
            public final Block[] cells=new Block[65536];
            public ChunkPrimer(){
                for(int i=0;i<cells.length;i++){
                    int y=i&255;
                    cells[i]=y==48?Blocks.GRASS:y==47?Blocks.DIRT:Blocks.STONE;
                }
            }
            public IBlockState getBlockState(int x,int y,int z){return cells[x*4096+z*256+y].getDefaultState();}
            public void setBlockState(int x,int y,int z,IBlockState state){cells[x*4096+z*256+y]=state.getBlock();}
        }''',
}
for name in ('BlockGrass', 'BlockDynamicLiquid', 'BlockStaticLiquid'):
    STUBS['block.' + name] = 'public class ' + name + ' extends Block {}'

TEST = r"""
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import net.minecraft.world.gen.*;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.init.Blocks;
import dev.froyln.liteoptimizer.world.worldgen.TerrainPositions;

public class RavineTest extends ClassLoader implements Opcodes {
    static final String POS="net/minecraft/util/math/BlockPos$MutableBlockPos";
    static final String HELPER="dev/froyln/liteoptimizer/world/worldgen/TerrainPositions";

    Class<?> patched() throws Exception {
        ClassNode node=new ClassNode();
        new ClassReader("net.minecraft.world.gen.MapGenRavine").accept(node,0);
        int changed=0;
        for(MethodNode method:node.methods) if(method.name.equals("addTunnel")) {
            InsnList code=method.instructions;
            for(AbstractInsnNode insn:code.toArray()) {
                if(!(insn instanceof MethodInsnNode)) continue;
                MethodInsnNode call=(MethodInsnNode)insn;
                if(!call.owner.equals(POS)) continue;
                if(call.name.equals("<init>")) {
                    AbstractInsnNode dup=call.getPrevious();
                    assert dup.getOpcode()==DUP && dup.getPrevious().getOpcode()==NEW;
                    code.remove(dup.getPrevious());
                    code.set(dup,new InsnNode(ICONST_1));
                    code.set(call,new MethodInsnNode(INVOKESTATIC,HELPER,"scratch","(Z)L"+POS+";",false));
                } else {
                    assert call.name.equals("setPos");
                    code.set(call,new MethodInsnNode(INVOKESTATIC,HELPER,"use","(L"+POS+";III)L"+POS+";",false));
                }
                changed++;
            }
        }
        assert changed==2;
        ClassWriter out=new ClassWriter(0);
        node.accept(out);
        byte[] bytes=out.toByteArray();
        return defineClass(null,bytes,0,bytes.length);
    }

    static void carve(MapGenBase gen,ChunkPrimer primer,long seed,int y) throws Exception {
        java.lang.reflect.Method method=gen.getClass().getDeclaredMethod("addTunnel",
            long.class,int.class,int.class,ChunkPrimer.class,double.class,double.class,double.class,
            float.class,float.class,float.class,int.class,int.class,double.class);
        method.setAccessible(true);
        method.invoke(gen,seed,-1,1,primer,-8.0,(double)y,24.0,3.5F,0.1F,0.03F,0,32,3.0);
    }

    public static void main(String[] args) throws Exception {
        MapGenBase original=new MapGenRavine();
        MapGenBase fast=(MapGenBase)new RavineTest().patched().newInstance();
        Random random=new Random(1504);
        int carved=0;
        for(int i=0;i<64;i++){
            long seed=random.nextLong();
            int y=i%2==0?48:8;
            ChunkPrimer a=new ChunkPrimer(),b=new ChunkPrimer();
            if(i%3==0) a.cells[8*4096+8*256+y]=b.cells[8*4096+8*256+y]=Blocks.WATER;
            carve(original,a,seed,y);
            carve(fast,b,seed,y);
            assert Arrays.equals(a.cells,b.cells):seed;
            assert original.world.visits.equals(fast.world.visits);
            for(Object cell:a.cells) if(cell==Blocks.AIR||cell==Blocks.FLOWING_LAVA) carved++;
        }
        assert carved>0 && !original.world.visits.isEmpty();
        for(int i=-4096;i<4096;i++){
            net.minecraft.util.math.BlockPos pos=TerrainPositions.ore(i,i>>2,-i);
            assert pos.getX()==i && pos.getY()==(i>>2) && pos.getZ()==-i;
            assert pos==TerrainPositions.ore(i,i>>2,-i);
        }
        System.out.println("PASS: 64 vanilla ravine seeds, "+carved+" carved cells and biome lookup order");
    }
}
"""


def verify(cache, minecraft, src):
    jars = [minecraft] + [next(cache.glob(f'modules-2/files-2.1/org.ow2.asm/{name}/6.1.1/*/{name}-6.1.1.jar'))
                          for name in ('asm', 'asm-tree')]
    with tempfile.TemporaryDirectory() as tmp:
        cp = os.pathsep.join(map(str, [tmp] + jars))
        files = [src / 'world/worldgen/TerrainPositions.java']
        for key, body in STUBS.items():
            package, name = key.rsplit('.', 1)
            path = Path(tmp) / (name + '.java')
            path.write_text(f'package net.minecraft.{package};\n{body}')
            files.append(path)
        test = Path(tmp) / 'RavineTest.java'
        test.write_text(TEST)
        subprocess.run(['javac', '-proc:none', '-sourcepath', '', '-cp', cp, '-d', tmp, test, *files], check=True)
        subprocess.run(['java', '-ea', '-Xmx96m', '-cp', cp, 'RavineTest'], check=True)
