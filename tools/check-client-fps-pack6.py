#!/usr/bin/env python3
"""Verify Pack 6 (Client FPS & Stutter): AnimateTickHelper, FastEntityModelCompiler,
ClonedChunkSection/ClonedChunkSectionCache pooling, and Option/Mixin/UI/locale wiring."""
from importlib import import_module
import json
from pathlib import Path
import re
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
RESOURCES = ROOT / 'src/main/resources'
MOD = 'dev.froyln.liteoptimizer'

STUBS = {
    'dev.froyln.liteoptimizer.config.Config': '''
        import dev.froyln.liteoptimizer.config.Option;
        public final class Config {
            public static boolean pooling = true;
            public static boolean isActive(Option o) { return pooling; }
        }
    ''',
    'dev.froyln.liteoptimizer.config.Option': '''
        public enum Option { CHUNK_SECTION_POOLING, BLOCK_ENTITY_RENDERING; }
    ''',
    'dev.froyln.liteoptimizer.render.BlockEntityMesh': '''
        public final class BlockEntityMesh {
            public static final boolean ENABLED = false;
            public static BlockEntityMesh capture(Object a, Object b) { return null; }
        }
    ''',
    'net.minecraft.util.math.BlockPos': '''
        public class BlockPos {
            public int x, y, z;
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
            public static class MutableBlockPos extends BlockPos {
                public MutableBlockPos setPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; return this; }
            }
        }
    ''',
    'net.minecraft.util.math.Vec3d': '''
        public class Vec3d {
            public final double x, y, z;
            public Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
            public Vec3d subtractReverse(Vec3d v) { return new Vec3d(v.x - x, v.y - y, v.z - z); }
            public Vec3d crossProduct(Vec3d v) {
                return new Vec3d(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x);
            }
            public Vec3d normalize() {
                double d = Math.sqrt(x * x + y * y + z * z);
                return d < 1.0E-4D ? new Vec3d(0, 0, 0) : new Vec3d(x / d, y / d, z / d);
            }
        }
    ''',
    'net.minecraft.world.World': '''
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.biome.Biome;
        import net.minecraft.world.chunk.Chunk;
        public class World {
            public Chunk chunk = new Chunk();
            public Chunk getChunk(int x, int z) { return chunk; }
            public Biome getBiome(BlockPos pos) { return Biome.PLAINS; }
        }
    ''',
    'net.minecraft.world.EnumSkyBlock': 'public enum EnumSkyBlock { BLOCK(0), SKY(15); public final int defaultLightValue; EnumSkyBlock(int v) { defaultLightValue = v; } }',
    'net.minecraft.world.biome.Biome': 'public class Biome { public static final Biome PLAINS = new Biome(); }',
    'net.minecraft.block.state.IBlockState': 'public interface IBlockState {}',
    'net.minecraft.init.Blocks': '''
        import net.minecraft.block.state.IBlockState;
        public final class Blocks {
            public static final BlockRef AIR = new BlockRef();
            public static final class BlockRef {
                private final IBlockState def = new IBlockState() {};
                public IBlockState getDefaultState() { return def; }
            }
        }
    ''',
    'net.minecraft.block.Block': '''
        import java.util.Random;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.World;
        public class Block {
            public void randomDisplayTick(IBlockState s, World w, BlockPos p, Random r) {}
        }
    ''',
    'net.minecraft.tileentity.TileEntity': 'public class TileEntity {}',
    'net.minecraft.tileentity.TileEntityChest': 'public class TileEntityChest extends TileEntity { public void checkForAdjacentChests() {} }',
    'net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer': '''
        import net.minecraft.tileentity.TileEntity;
        public class TileEntitySpecialRenderer<T extends TileEntity> {
            public boolean isGlobalRenderer(T te) { return false; }
        }
    ''',
    'net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher': '''
        import net.minecraft.tileentity.TileEntity;
        public class TileEntityRendererDispatcher {
            public static final TileEntityRendererDispatcher instance = new TileEntityRendererDispatcher();
            public TileEntitySpecialRenderer<TileEntity> getRenderer(TileEntity te) { return null; }
        }
    ''',
    'net.minecraft.world.gen.structure.StructureBoundingBox': '''
        import net.minecraft.util.math.BlockPos;
        public class StructureBoundingBox {
            public StructureBoundingBox(int a, int b, int c, int d, int e, int f) {}
            public boolean isVecInside(BlockPos p) { return false; }
        }
    ''',
    'net.minecraft.world.chunk.NibbleArray': '''
        public class NibbleArray {
            private final byte[] data;
            public NibbleArray(byte[] data) { this.data = data; }
            public byte[] getData() { return data; }
            public int get(int x, int y, int z) { return data[0] & 15; }
        }
    ''',
    'net.minecraft.world.chunk.storage.ExtendedBlockStorage': '''
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.world.chunk.NibbleArray;
        public class ExtendedBlockStorage {
            public boolean empty;
            public IBlockState state = new IBlockState() {};
            public NibbleArray blockLight = new NibbleArray(new byte[2048]);
            public NibbleArray skyLight = new NibbleArray(new byte[2048]);
            public boolean isEmpty() { return empty; }
            public IBlockState get(int x, int y, int z) { return state; }
            public NibbleArray getBlockLight() { return blockLight; }
            public NibbleArray getSkyLight() { return skyLight; }
        }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        import java.util.Collections;
        import java.util.Map;
        import net.minecraft.tileentity.TileEntity;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
        public class Chunk {
            public static final ExtendedBlockStorage NULL_BLOCK_STORAGE = null;
            public final ExtendedBlockStorage[] storages = new ExtendedBlockStorage[16];
            public final int[] heightMap = new int[256];
            public final byte[] biomes = new byte[256];
            public boolean isEmpty() { return false; }
            public int[] getHeightMap() { return heightMap; }
            public byte[] getBiomeArray() { return biomes; }
            public ExtendedBlockStorage[] getBlockStorageArray() { return storages; }
            public Map<BlockPos, TileEntity> getTileEntityMap() { return Collections.emptyMap(); }
        }
    ''',
    'me.jellysquid.mods.sodium.client.util.math.ChunkSectionPos': '''
        import net.minecraft.util.math.BlockPos;
        public class ChunkSectionPos {
            private final int x, y, z;
            private ChunkSectionPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; }
            public static ChunkSectionPos from(int x, int y, int z) { return new ChunkSectionPos(x, y, z); }
            public static long asLong(int x, int y, int z) {
                return (((long) x & 0x3fffffL) << 42) | (((long) z & 0x3fffffL) << 20) | ((long) y & 0xfffffL);
            }
            public static int getBlockCoord(int s) { return s << 4; }
            public static short packLocal(BlockPos p) { return 0; }
            public long asLong() { return asLong(x, y, z); }
            public int getX() { return x; }
            public int getY() { return y; }
            public int getZ() { return z; }
            public int getMinX() { return x << 4; }
            public int getMinY() { return y << 4; }
            public int getMinZ() { return z << 4; }
            public int getMaxX() { return (x << 4) + 15; }
            public int getMaxY() { return (y << 4) + 15; }
            public int getMaxZ() { return (z << 4) + 15; }
            public String toChunkPos() { return x + "," + z; }
        }
    ''',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': 'public final class DefaultVertexFormats { public static final Object OLDMODEL_POSITION_TEX_NORMAL = new Object(); }',
    'net.minecraft.client.renderer.BufferBuilder': '''
        import java.util.ArrayList;
        import java.util.List;
        public class BufferBuilder {
            public int beginCalls;
            public final List<double[]> verts = new ArrayList<double[]>();
            private double px, py, pz, tu, tv, nx, ny, nz;
            public void begin(int mode, Object fmt) { beginCalls++; }
            public BufferBuilder pos(double x, double y, double z) { px = x; py = y; pz = z; return this; }
            public BufferBuilder tex(double u, double v) { tu = u; tv = v; return this; }
            public BufferBuilder normal(float x, float y, float z) { nx = x; ny = y; nz = z; return this; }
            public void endVertex() { verts.add(new double[] { px, py, pz, tu, tv, nx, ny, nz }); }
        }
    ''',
    'net.minecraft.client.renderer.Tessellator': '''
        public class Tessellator {
            private static final Tessellator INST = new Tessellator();
            public int drawCalls;
            public static Tessellator getInstance() { return INST; }
            public void draw() { drawCalls++; }
        }
    ''',
    'net.minecraft.client.model.PositionTextureVertex': '''
        import net.minecraft.util.math.Vec3d;
        public class PositionTextureVertex {
            public Vec3d vector3D;
            public float texturePositionX;
            public float texturePositionY;
            public PositionTextureVertex(double x, double y, double z, float u, float v) {
                vector3D = new Vec3d(x, y, z); texturePositionX = u; texturePositionY = v;
            }
        }
    ''',
    'net.minecraft.client.model.TexturedQuad': '''
        import dev.froyln.liteoptimizer.render.ITexturedQuadNormal;
        public class TexturedQuad implements ITexturedQuadNormal {
            public PositionTextureVertex[] vertexPositions;
            public boolean invert;
            public TexturedQuad(PositionTextureVertex[] v, boolean invert) { this.vertexPositions = v; this.invert = invert; }
            public boolean liteoptimizer$isInvertNormal() { return invert; }
        }
    ''',
    'net.minecraft.client.model.ModelBox': '''
        import dev.froyln.liteoptimizer.render.IModelBoxQuads;
        import net.minecraft.client.renderer.BufferBuilder;
        public class ModelBox implements IModelBoxQuads {
            public final TexturedQuad[] quads;
            public ModelBox(TexturedQuad[] quads) { this.quads = quads; }
            public TexturedQuad[] liteoptimizer$getModelBoxQuads() { return quads; }
            public void render(BufferBuilder b, float scale) {}
        }
    ''',
    'check.Pack6Check': '''
        import dev.froyln.liteoptimizer.render.AnimateTickHelper;
        import dev.froyln.liteoptimizer.render.FastEntityModelCompiler;
        import java.lang.reflect.Field;
        import java.util.Arrays;
        import java.util.Random;
        import me.jellysquid.mods.sodium.client.world.cloned.ClonedChunkSection;
        import me.jellysquid.mods.sodium.client.world.cloned.ClonedChunkSectionCache;
        import net.minecraft.block.Block;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.client.model.ModelBox;
        import net.minecraft.client.model.PositionTextureVertex;
        import net.minecraft.client.model.TexturedQuad;
        import net.minecraft.client.renderer.BufferBuilder;
        import net.minecraft.client.renderer.Tessellator;
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.util.math.Vec3d;
        import net.minecraft.world.World;
        import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

        public class Pack6Check {
            static class PlainBlock extends Block {}
            static class ParticleBlock extends Block {
                @Override public void randomDisplayTick(IBlockState s, World w, BlockPos p, Random r) {}
            }
            static class SubParticleBlock extends ParticleBlock {}
            static class CustomBox extends ModelBox {
                int renderCalls;
                CustomBox() { super(new TexturedQuad[0]); }
                @Override public void render(BufferBuilder b, float s) { renderCalls++; }
            }

            static void check(boolean ok, String msg) { if (!ok) throw new AssertionError(msg); }

            static void checkAnimateTick() {
                check(!AnimateTickHelper.hasRandomDisplayTick(new Block()), "base Block");
                check(!AnimateTickHelper.hasRandomDisplayTick(new PlainBlock()), "plain subclass");
                check(AnimateTickHelper.hasRandomDisplayTick(new ParticleBlock()), "overriding subclass");
                check(AnimateTickHelper.hasRandomDisplayTick(new SubParticleBlock()), "inheriting override");
                System.out.println("PASS AnimateTickHelper");
            }

            static void checkEntityModels() {
                PositionTextureVertex[] v = {
                    new PositionTextureVertex(0, 0, 0, 0f, 0f),
                    new PositionTextureVertex(4, 0, 0, 0.25f, 0f),
                    new PositionTextureVertex(4, 8, 0, 0.25f, 0.5f),
                    new PositionTextureVertex(0, 8, 0, 0f, 0.5f),
                };
                TexturedQuad qNorm = new TexturedQuad(v, false);
                TexturedQuad qInv = new TexturedQuad(v, true);
                ModelBox b1 = new ModelBox(new TexturedQuad[] { qNorm });
                ModelBox b2 = new ModelBox(new TexturedQuad[] { qInv });
                CustomBox custom = new CustomBox();
                BufferBuilder buf = new BufferBuilder();
                Tessellator.getInstance().drawCalls = 0;
                FastEntityModelCompiler.compileCubes(Arrays.asList(b1, b2, custom, b1), buf, 0.0625f);
                check(buf.beginCalls == 2 && Tessellator.getInstance().drawCalls == 2, "batching split around custom box");
                check(custom.renderCalls == 1, "custom box delegated");
                check(buf.verts.size() == 12, "3 vanilla quads -> 12 verts");

                Vec3d ref0 = v[1].vector3D.subtractReverse(v[0].vector3D);
                Vec3d ref1 = v[1].vector3D.subtractReverse(v[2].vector3D);
                Vec3d refN = ref1.crossProduct(ref0).normalize();
                double[] actual0 = buf.verts.get(0);
                double[] actualInv = buf.verts.get(4);
                check(Math.abs(actual0[5] - (float) refN.x) < 1e-6 && Math.abs(actual0[6] - (float) refN.y) < 1e-6 && Math.abs(actual0[7] - (float) refN.z) < 1e-6, "normal parity");
                check(Math.abs(actualInv[5] + (float) refN.x) < 1e-6 && Math.abs(actualInv[6] + (float) refN.y) < 1e-6 && Math.abs(actualInv[7] + (float) refN.z) < 1e-6, "inverted normal parity");
                check(Math.abs(buf.verts.get(2)[0] - 4.0 * 0.0625f) < 1e-6 && Math.abs(buf.verts.get(2)[1] - 8.0 * 0.0625f) < 1e-6, "scaled position");
                System.out.println("PASS FastEntityModelCompiler");
            }

            static void checkPooling() throws Exception {
                World world = new World();
                world.chunk.storages[0] = new ExtendedBlockStorage();
                ClonedChunkSectionCache cache = new ClonedChunkSectionCache(world);
                Field bsField = ClonedChunkSection.class.getDeclaredField("blockStates");
                Field beField = ClonedChunkSection.class.getDeclaredField("blockEntities");
                bsField.setAccessible(true);
                beField.setAccessible(true);

                ClonedChunkSection s1 = cache.acquire(0, 0, 0);
                Object arr1 = bsField.get(s1);
                check(arr1 != null, "non-empty section allocated blockStates");
                // Evict while still referenced -> must NOT recycle yet
                cache.invalidate(0, 0, 0);
                ClonedChunkSection s2 = cache.acquire(1, 0, 0);
                check(s2 != s1, "in-use evicted section must not be reused before release");
                cache.release(s1);
                cache.invalidate(1, 0, 0);
                cache.release(s2);

                // Now s1 should be recycled and reuse the exact same backing array
                ClonedChunkSection s3 = cache.acquire(2, 0, 0);
                check(s3 == s1 && bsField.get(s3) == arr1, "recycled section and backing array reused");
                cache.release(s3);

                // Pool cap at 256
                ClonedChunkSection[] many = new ClonedChunkSection[300];
                for (int i = 0; i < 300; i++) {
                    many[i] = cache.acquire(i, 0, 0);
                }
                for (int i = 0; i < 300; i++) {
                    cache.invalidate(i, 0, 0);
                    cache.release(many[i]);
                }
                cache.cleanup(); // released sections return to the pool on the next frame
                Field poolField = ClonedChunkSectionCache.class.getDeclaredField("pool");
                poolField.setAccessible(true);
                java.util.Collection<?> pool = (java.util.Collection<?>) poolField.get(cache);
                check(pool.size() == 256, "pool cap expected 256, got " + pool.size());
                System.out.println("PASS ClonedChunkSection pooling");
            }

            public static void main(String[] args) throws Exception {
                checkAnimateTick();
                checkEntityModels();
                checkPooling();
            }
        }
    ''',
}


def check_wiring_and_locales():
    mixins_json = json.loads((RESOURCES / 'mixins.liteoptimizer.json').read_text(encoding='utf-8'))
    client = mixins_json['client']
    expected_client = [
        'render.skip_gl_error_check.MinecraftGlErrorMixin',
        'render.idle_client_te_sleep.TileEntityChestSleepMixin',
        'render.idle_client_te_sleep.TileEntityEnderChestSleepMixin',
        'render.idle_client_te_sleep.TileEntityShulkerBoxSleepMixin',
        'render.idle_client_te_sleep.WorldClientTeSleepMixin',
        'render.fast_animate_tick.WorldClientAnimateTickMixin',
        'render.fast_entity_models.ModelBoxQuadsMixin',
        'render.fast_entity_models.TexturedQuadNormalMixin',
        'render.fast_entity_models.ModelRendererFastMixin',
    ]
    for m in expected_client:
        assert m in client, f'Missing client mixin: {m}'

    pages = (JAVA / 'me/jellysquid/mods/sodium/client/gui/SodiumGameOptionPages.java').read_text(encoding='utf-8')
    opt_text = (JAVA / 'dev/froyln/liteoptimizer/config/Option.java').read_text(encoding='utf-8')
    for enum_name, key in (
        ('SKIP_GL_ERROR_CHECK', 'skip_gl_error_check'),
        ('IDLE_CLIENT_TE_SLEEP', 'idle_client_te_sleep'),
        ('FAST_ANIMATE_TICK', 'fast_animate_tick'),
        ('FAST_ENTITY_MODELS', 'fast_entity_models'),
        ('CHUNK_SECTION_POOLING', 'chunk_section_pooling'),
    ):
        assert f'{enum_name}("{key}", RENDER, true,' in opt_text, f'Missing Option.{enum_name}'
        assert f'Option.{enum_name}' in pages, f'Missing UI toggle for {enum_name}'
        for locale in ('en_us.lang', 'ru_ru.lang', 'zh_cn.lang'):
            txt = (RESOURCES / 'assets/sodium/lang' / locale).read_text(encoding='utf-8')
            assert f'liteoptimizer.options.{key}.name=' in txt, f'Missing {key}.name in {locale}'
            assert f'liteoptimizer.options.{key}.tooltip=' in txt, f'Missing {key}.tooltip in {locale}'
    print('PASS Pack 6 wiring & locales: 5 options, 9 client mixins, 5 UI toggles, 3 locales')


def main():
    deps = import_module('check-dependencies')
    java, javac = deps.jdk_commands()
    fastutil = deps.binary_jar('it.unimi.dsi/fastutil/7.1.0')
    with tempfile.TemporaryDirectory(prefix='lite-pack6-') as tmp:
        scratch = Path(tmp)
        sources = [
            JAVA / 'dev/froyln/liteoptimizer/render/AnimateTickHelper.java',
            JAVA / 'dev/froyln/liteoptimizer/render/IModelBoxQuads.java',
            JAVA / 'dev/froyln/liteoptimizer/render/ITexturedQuadNormal.java',
            JAVA / 'dev/froyln/liteoptimizer/render/FastEntityModelCompiler.java',
            JAVA / 'me/jellysquid/mods/sodium/client/world/cloned/ClonedChunkSection.java',
            JAVA / 'me/jellysquid/mods/sodium/client/world/cloned/ClonedChunkSectionCache.java',
        ]
        for name, decl in STUBS.items():
            path = scratch / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
            sources.append(path)
        classes = scratch / 'classes'
        classes.mkdir()
        subprocess.run([javac, '-source', '8', '-target', '8', '-cp', fastutil, '-d', classes, *sources], cwd=scratch, check=True)
        cp = f'{classes}:{fastutil}'
        res = subprocess.run([java, '-cp', cp, 'check.Pack6Check'], cwd=scratch, capture_output=True, text=True, timeout=30)
        print(res.stdout, end='')
        if res.stderr:
            print(res.stderr, end='')
        if res.returncode != 0:
            raise SystemExit(f'Pack6Check failed with exit {res.returncode}')
    check_wiring_and_locales()
    print('Pack 6 (Client FPS & Stutter) checks passed')


if __name__ == '__main__':
    main()
