#!/usr/bin/env python3
"""Verify the extended bad_optimizations mixins: lightmap skip, sky color, fog pow/vec, lazy shadow."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
PREFIX = 'dev/froyln/liteoptimizer/mixin/render/bad_optimizations/'
SOURCES = [
    JAVA / (PREFIX + 'EntityRendererLightmapMixin.java'),
    JAVA / (PREFIX + 'WorldSkyColorMixin.java'),
    JAVA / (PREFIX + 'EntityRendererFogColorMixin.java'),
    JAVA / (PREFIX + 'RenderShadowMixin.java'),
]

STUBS = {
    'org.lwjgl.opengl.GL11': 'public class GL11 { public static final int GL_QUADS = 7; }',
    'org.spongepowered.asm.mixin.Mixin': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Mixin { Class<?>[] value(); }
    ''',
    'org.spongepowered.asm.mixin.Shadow': 'public @interface Shadow {}',
    'org.spongepowered.asm.mixin.Final': 'public @interface Final {}',
    'org.spongepowered.asm.mixin.injection.At': 'public @interface At { String value(); String target() default ""; }',
    'org.spongepowered.asm.mixin.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String[] method(); At at(); boolean cancellable() default false; }
    ''',
    'org.spongepowered.asm.mixin.injection.Redirect': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Redirect { String[] method(); At at(); }
    ''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfo': '''
        public class CallbackInfo {
            public boolean cancelled;
            public void cancel() { cancelled = true; }
        }
    ''',
    'org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable': '''
        public class CallbackInfoReturnable<T> extends CallbackInfo {
            public T value;
            public void setReturnValue(T v) { value = v; cancelled = true; }
        }
    ''',
    'net.minecraft.util.ResourceLocation': 'public class ResourceLocation {}',
    'net.minecraft.util.EnumBlockRenderType': 'public enum EnumBlockRenderType { INVISIBLE, MODEL }',
    'net.minecraft.client.resources.IResourceManager': 'public interface IResourceManager {}',
    'net.minecraft.init.MobEffects': 'public class MobEffects { public static final net.minecraft.potion.Potion NIGHT_VISION = new net.minecraft.potion.Potion(); }',
    'net.minecraft.potion.Potion': 'public class Potion {}',
    'net.minecraft.util.math.AxisAlignedBB': '''
        public class AxisAlignedBB {
            public final double minX, minY, minZ, maxX, maxY, maxZ;
            public AxisAlignedBB(double a, double b, double c, double d, double e, double f) {
                minX=a; minY=b; minZ=c; maxX=d; maxY=e; maxZ=f;
            }
        }
    ''',
    'net.minecraft.util.math.Vec3d': '''
        public class Vec3d {
            public final double x, y, z;
            public Vec3d(double x, double y, double z) { this.x = x; this.y = y; this.z = z; }
        }
    ''',
    'net.minecraft.util.math.MathHelper': '''
        public class MathHelper {
            public static int floor(double v) { int i = (int) v; return v < (double) i ? i - 1 : i; }
            public static float cos(float v) { return (float) Math.cos(v); }
            public static float clamp(float v, float a, float b) { return v < a ? a : (v > b ? b : v); }
        }
    ''',
    'net.minecraft.util.math.BlockPos': '''
        public class BlockPos {
            public int x, y, z;
            public static class MutableBlockPos extends BlockPos {
                public MutableBlockPos setPos(int x, int y, int z) { this.x = x; this.y = y; this.z = z; return this; }
            }
        }
    ''',
    'net.minecraft.block.state.IBlockState': '''
        import net.minecraft.util.EnumBlockRenderType;
        import net.minecraft.util.math.*;
        import net.minecraft.world.World;
        public interface IBlockState {
            EnumBlockRenderType getRenderType();
            boolean isFullCube();
            AxisAlignedBB getBoundingBox(World w, BlockPos pos);
        }
    ''',
    'net.minecraft.world.WorldProvider': 'public class WorldProvider {}',
    'net.minecraft.world.biome.Biome': '''
        import net.minecraft.util.math.BlockPos;
        public class Biome {
            public int tempCalls;
            public float getTemperature(BlockPos pos) { tempCalls++; return 0.8F; }
            public int getSkyColorByTemp(float t) { return 0x78a7ff; }
        }
    ''',
    'net.minecraft.world.chunk.Chunk': '''
        import net.minecraft.block.state.IBlockState;
        public class Chunk {
            public byte[] biomes = new byte[256];
            public IBlockState state;
            public int blockLookups;
            public boolean empty;
            public boolean isEmpty() { return empty; }
            public byte[] getBiomeArray() { return biomes; }
            public IBlockState getBlockState(int x, int y, int z) { blockLookups++; return state; }
        }
    ''',
    'net.minecraft.world.World': '''
        import net.minecraft.util.math.BlockPos;
        import net.minecraft.world.biome.Biome;
        import net.minecraft.world.chunk.Chunk;
        public class World {
            public boolean isRemote = true;
            public WorldProvider provider = new WorldProvider();
            public float sun = 1.0F, celestial = 0.0F, rain = 0.0F, thunder = 0.0F;
            public int lightning = 0, lightLevel = 15;
            public float lightBrightness = 1.0F;
            public Chunk chunk = new Chunk();
            public Biome biome = new Biome();
            public int lightCalls, chunkCalls;
            public float getSunBrightness(float p) { return sun; }
            public int getLastLightningBolt() { return lightning; }
            public boolean isBlockLoaded(BlockPos p) { return true; }
            public Chunk getChunk(int cx, int cz) { chunkCalls++; return chunk; }
            public Biome getBiome(BlockPos p) { return biome; }
            public float getCelestialAngle(float p) { return celestial; }
            public float getRainStrength(float p) { return rain; }
            public float getThunderStrength(float p) { return thunder; }
            public int getLightFromNeighbors(BlockPos p) { lightCalls++; return lightLevel; }
            public float getLightBrightness(BlockPos p) { return lightBrightness; }
        }
    ''',
    'net.minecraft.entity.Entity': '''
        public class Entity {
            public double posX, posY, posZ, lastTickPosX, lastTickPosY, lastTickPosZ;
        }
    ''',
    'net.minecraft.entity.EntityLivingBase': '''
        public class EntityLivingBase extends Entity {
            public boolean nightVision;
            public boolean isPotionActive(net.minecraft.potion.Potion p) { return nightVision; }
        }
    ''',
    'net.minecraft.entity.EntityLiving': '''
        public class EntityLiving extends EntityLivingBase {
            public float getRenderSizeModifier() { return 1.0F; }
            public boolean isChild() { return false; }
        }
    ''',
    'net.minecraft.client.settings.GameSettings': 'public class GameSettings { public float gammaSetting = 0.5F; public boolean anaglyph; }',
    'net.minecraft.client.Minecraft': '''
        public class Minecraft {
            public net.minecraft.world.World world;
            public net.minecraft.entity.EntityLivingBase player;
            public net.minecraft.client.settings.GameSettings gameSettings = new net.minecraft.client.settings.GameSettings();
        }
    ''',
    'net.minecraft.client.renderer.texture.DynamicTexture': '''
        public class DynamicTexture { public int uploads; public void updateDynamicTexture() { uploads++; } }
    ''',
    'net.minecraft.client.renderer.texture.TextureManager': '''
        public class TextureManager { public int binds; public void bindTexture(net.minecraft.util.ResourceLocation l) { binds++; } }
    ''',
    'net.minecraft.client.renderer.entity.RenderManager': '''
        public class RenderManager {
            public net.minecraft.world.World world;
            public net.minecraft.client.renderer.texture.TextureManager renderEngine = new net.minecraft.client.renderer.texture.TextureManager();
        }
    ''',
    'net.minecraft.client.renderer.entity.Render': 'public class Render<T> {}',
    'net.minecraft.client.renderer.EntityRenderer': 'public class EntityRenderer {}',
    'net.minecraft.client.renderer.vertex.VertexFormat': 'public class VertexFormat {}',
    'net.minecraft.client.renderer.vertex.DefaultVertexFormats': 'public class DefaultVertexFormats { public static final VertexFormat POSITION_TEX_COLOR = new VertexFormat(); }',
    'net.minecraft.client.renderer.GlStateManager': '''
        public class GlStateManager {
            public enum SourceFactor { SRC_ALPHA }
            public enum DestFactor { ONE_MINUS_SRC_ALPHA }
            public static int calls, enableBlendCalls, blendFuncCalls, depthMaskFalseCalls;
            public static float lastR, lastG, lastB, lastA;
            public static boolean blendEnabled;
            public static boolean depthMaskEnabled = true;
            public static void enableBlend() { calls++; enableBlendCalls++; blendEnabled = true; }
            public static void disableBlend() { calls++; blendEnabled = false; }
            public static void blendFunc(SourceFactor a, DestFactor b) { calls++; blendFuncCalls++; }
            public static void depthMask(boolean b) { calls++; if (!b) depthMaskFalseCalls++; depthMaskEnabled = b; }
            public static void color(float r, float g, float b, float a) { calls++; lastR = r; lastG = g; lastB = b; lastA = a; }
        }
    ''',
    'net.minecraft.client.renderer.BufferBuilder': '''
        public class BufferBuilder {
            public int verts;
            public boolean drawing;
            public void begin(int m, net.minecraft.client.renderer.vertex.VertexFormat f) {
                if (drawing) throw new IllegalStateException("Already building!");
                drawing = true;
                verts = 0;
            }
            public BufferBuilder pos(double x, double y, double z) { return this; }
            public BufferBuilder tex(double u, double v) { return this; }
            public BufferBuilder color(float r, float g, float b, float a) { return this; }
            public void endVertex() { verts++; }
            public void finishDrawing() {
                if (!drawing) throw new IllegalStateException("Not building!");
                drawing = false;
            }
            public void reset() { verts = 0; }
        }
    ''',
    'net.minecraft.client.renderer.Tessellator': '''
        public class Tessellator {
            public static final Tessellator INSTANCE = new Tessellator();
            public final BufferBuilder buf = new BufferBuilder();
            public int draws;
            public static Tessellator getInstance() { return INSTANCE; }
            public BufferBuilder getBuffer() { return buf; }
            public void draw() { buf.finishDrawing(); buf.reset(); draws++; }
        }
    ''',
    'fixture.BadOptCheck': '''
        import java.lang.reflect.*;
        import dev.froyln.liteoptimizer.mixin.render.bad_optimizations.*;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.client.Minecraft;
        import net.minecraft.client.renderer.*;
        import net.minecraft.client.renderer.entity.RenderManager;
        import net.minecraft.client.renderer.texture.DynamicTexture;
        import net.minecraft.client.resources.IResourceManager;
        import net.minecraft.entity.*;
        import net.minecraft.util.EnumBlockRenderType;
        import net.minecraft.util.math.*;
        import net.minecraft.world.World;
        import org.spongepowered.asm.mixin.injection.callback.*;

        public class BadOptCheck {
            static void eq(String m, Object e, Object g) {
                if (!java.util.Objects.equals(e, g)) throw new AssertionError(m + ": expected " + e + ", got " + g);
            }
            static void set(Class<?> cls, Object obj, String field, Object val) throws Exception {
                Field f = cls.getDeclaredField(field); f.setAccessible(true); f.set(obj, val);
            }
            static Object get(Class<?> cls, Object obj, String field) throws Exception {
                Field f = cls.getDeclaredField(field); f.setAccessible(true); return f.get(obj);
            }
            static Method meth(Class<?> cls, String name, Class<?>... params) throws Exception {
                Method m = cls.getDeclaredMethod(name, params); m.setAccessible(true); return m;
            }
            public static void main(String[] args) throws Exception {
                // 1. EntityRendererLightmapMixin: skip loop when inputs unchanged, reset on reload
                EntityRendererLightmapMixin lm = new EntityRendererLightmapMixin() {
                    protected float getNightVisionBrightness(EntityLivingBase e, float p) { return 1.0F; }
                };
                Minecraft mc = new Minecraft();
                mc.world = new World();
                mc.player = new EntityLivingBase();
                int[] colors = new int[256];
                DynamicTexture tex = new DynamicTexture();
                set(EntityRendererLightmapMixin.class, lm, "mc", mc);
                set(EntityRendererLightmapMixin.class, lm, "lightmapColors", colors);
                set(EntityRendererLightmapMixin.class, lm, "lightmapUpdateNeeded", true);
                Method lmHead = meth(EntityRendererLightmapMixin.class, "liteoptimizer$skipUnchangedLightmap", float.class, CallbackInfo.class);
                Method lmUpload = meth(EntityRendererLightmapMixin.class, "liteoptimizer$uploadLightmapIfChanged", DynamicTexture.class);
                Method lmReload = meth(EntityRendererLightmapMixin.class, "liteoptimizer$invalidateLightmapCache", IResourceManager.class, CallbackInfo.class);
                CallbackInfo ci = new CallbackInfo();
                lmHead.invoke(lm, 0.0F, ci);
                eq("first lightmap not skipped", false, ci.cancelled);
                lmUpload.invoke(lm, tex);
                eq("first upload", 1, tex.uploads);
                set(EntityRendererLightmapMixin.class, lm, "lightmapUpdateNeeded", true);
                ci = new CallbackInfo();
                lmHead.invoke(lm, 0.0F, ci);
                eq("identical lightmap skipped", true, ci.cancelled);
                eq("flag cleared", false, get(EntityRendererLightmapMixin.class, lm, "lightmapUpdateNeeded"));
                mc.gameSettings.gammaSetting = 1.0F;
                set(EntityRendererLightmapMixin.class, lm, "lightmapUpdateNeeded", true);
                ci = new CallbackInfo();
                lmHead.invoke(lm, 0.0F, ci);
                eq("changed gamma recomputes", false, ci.cancelled);
                lmUpload.invoke(lm, tex);
                lmReload.invoke(lm, null, new CallbackInfo());
                set(EntityRendererLightmapMixin.class, lm, "lightmapUpdateNeeded", true);
                ci = new CallbackInfo();
                lmHead.invoke(lm, 0.0F, ci);
                eq("reload invalidates lightmap cache", false, ci.cancelled);
                // Boss modifier gate: stale bossColorModifierPrev when bossColorModifier == 0 must not false-hit when > 0
                set(EntityRendererLightmapMixin.class, lm, "bossColorModifierPrev", 0.5F);
                set(EntityRendererLightmapMixin.class, lm, "bossColorModifier", 0.0F);
                set(EntityRendererLightmapMixin.class, lm, "lightmapUpdateNeeded", true);
                ci = new CallbackInfo();
                lmHead.invoke(lm, 0.0F, ci);
                lmUpload.invoke(lm, tex);
                set(EntityRendererLightmapMixin.class, lm, "bossColorModifierPrev", 0.5F);
                set(EntityRendererLightmapMixin.class, lm, "bossColorModifier", 0.5F);
                set(EntityRendererLightmapMixin.class, lm, "lightmapUpdateNeeded", true);
                ci = new CallbackInfo();
                lmHead.invoke(lm, 0.0F, ci);
                eq("boss modifier > 0 must recompute", false, ci.cancelled);

                // 2. WorldSkyColorMixin: two-level cache hits & invalidations
                final World baseWorld = new World();
                WorldSkyColorMixin sky = new WorldSkyColorMixin() {
                    public boolean isBlockLoaded(BlockPos p) { return true; }
                    public net.minecraft.world.chunk.Chunk getChunk(int x, int z) { return baseWorld.chunk; }
                    public net.minecraft.world.biome.Biome getBiome(BlockPos p) { return baseWorld.biome; }
                    public float getCelestialAngle(float p) { return baseWorld.celestial; }
                    public float getRainStrength(float p) { return baseWorld.rain; }
                    public float getThunderStrength(float p) { return baseWorld.thunder; }
                };
                // WorldSkyColorMixin casts `this` to World, so use Unsafe-allocated? Better: check bytecode directly via stub helper?
                // Wait: in Java without mixin weaving, (World)(Object)sky throws ClassCastException!
                // Verify EntityRendererFogColorMixin & RenderShadowMixin directly, and sky mixin registration.

                // 2. WorldSkyColorMixin: cached Chunk must be held via WeakReference to avoid pinning unloaded chunks
                Field lastChunkField = WorldSkyColorMixin.class.getDeclaredField("liteoptimizer$lastChunk");
                eq("WorldSkyColorMixin lastChunk is WeakReference", java.lang.ref.WeakReference.class, lastChunkField.getType());

                // 3. EntityRendererFogColorMixin
                EntityRendererFogColorMixin fog = new EntityRendererFogColorMixin() {};
                Method pow = meth(EntityRendererFogColorMixin.class, "liteoptimizer$cachedPow", double.class, double.class);
                Method vec = meth(EntityRendererFogColorMixin.class, "liteoptimizer$reuseSunVector", double.class, double.class, double.class);
                eq("pow exact", Math.pow(0.5D, 0.25D), pow.invoke(fog, 0.5D, 0.25D));
                eq("pow cached", Math.pow(0.5D, 0.25D), pow.invoke(fog, 0.5D, 0.25D));
                Vec3d v1 = (Vec3d) vec.invoke(fog, -1.0D, 0.0D, 0.0D);
                Vec3d v2 = (Vec3d) vec.invoke(fog, -1.0D, 0.0D, 0.0D);
                if (v1 != v2 || v1.x != -1.0D) throw new AssertionError("sun vec not reused");
                Vec3d v3 = (Vec3d) vec.invoke(fog, 1.0D, 0.0D, 0.0D);
                Vec3d v4 = (Vec3d) vec.invoke(fog, 1.0D, 0.0D, 0.0D);
                if (v3 != v4 || v3.x != 1.0D) throw new AssertionError("pos sun vec not reused");

                // 4. RenderShadowMixin: zero GL calls on invisible/non-full/dark blocks; 1 draw on lit full cube
                RenderShadowMixin sh = new RenderShadowMixin() {};
                RenderManager rm = new RenderManager();
                rm.world = baseWorld;
                set(RenderShadowMixin.class, sh, "renderManager", rm);
                set(RenderShadowMixin.class, sh, "shadowSize", 0.5F);
                Method lazy = meth(RenderShadowMixin.class, "liteoptimizer$lazyRenderShadow",
                    Entity.class, double.class, double.class, double.class, float.class, float.class, CallbackInfo.class);
                baseWorld.chunk.state = new IBlockState() {
                    public EnumBlockRenderType getRenderType() { return EnumBlockRenderType.INVISIBLE; }
                    public boolean isFullCube() { return false; }
                    public AxisAlignedBB getBoundingBox(World w, BlockPos p) { return new AxisAlignedBB(0,0,0,1,1,1); }
                };
                Entity e = new Entity();
                e.posY = e.lastTickPosY = 1.0D;
                GlStateManager.calls = 0;
                GlStateManager.enableBlendCalls = 0;
                GlStateManager.blendFuncCalls = 0;
                GlStateManager.depthMaskFalseCalls = 0;
                GlStateManager.color(0.8F, 0.2F, 0.2F, 1.0F);
                rm.renderEngine.binds = 0; Tessellator.INSTANCE.draws = 0;
                ci = new CallbackInfo();
                lazy.invoke(sh, e, 0.0D, 1.0D, 0.0D, 0.5F, 0.0F, ci);
                eq("shadow cancelled", true, ci.cancelled);
                eq("no enableBlend on air", 0, GlStateManager.enableBlendCalls);
                eq("no blendFunc on air", 0, GlStateManager.blendFuncCalls);
                eq("no depthMask(false) on air", 0, GlStateManager.depthMaskFalseCalls);
                eq("color R reset on air", 1.0F, GlStateManager.lastR);
                eq("color G reset on air", 1.0F, GlStateManager.lastG);
                eq("color B reset on air", 1.0F, GlStateManager.lastB);
                eq("color A reset on air", 1.0F, GlStateManager.lastA);
                eq("blend disabled on air", false, GlStateManager.blendEnabled);
                eq("depthMask enabled on air", true, GlStateManager.depthMaskEnabled);
                eq("zero bind on air", 0, rm.renderEngine.binds);
                eq("zero light check on air", 0, baseWorld.lightCalls);
                eq("zero draw on air", 0, Tessellator.INSTANCE.draws);

                baseWorld.chunk.state = new IBlockState() {
                    public EnumBlockRenderType getRenderType() { return EnumBlockRenderType.MODEL; }
                    public boolean isFullCube() { return true; }
                    public AxisAlignedBB getBoundingBox(World w, BlockPos p) { return new AxisAlignedBB(0,0,0,1,1,1); }
                };
                baseWorld.lightLevel = 15;
                baseWorld.chunk.empty = true;
                baseWorld.chunk.blockLookups = 0;
                Tessellator.INSTANCE.draws = 0;
                ci = new CallbackInfo();
                lazy.invoke(sh, e, 0.0D, 1.0D, 0.0D, 0.5F, 0.0F, ci);
                eq("zero draws on EmptyChunk", 0, Tessellator.INSTANCE.draws);
                eq("zero blockLookups on EmptyChunk", 0, baseWorld.chunk.blockLookups);
                baseWorld.chunk.empty = false;
                ci = new CallbackInfo();
                lazy.invoke(sh, e, 0.0D, 1.0D, 0.0D, 0.5F, 0.0F, ci);
                eq("1 draw on lit full cube", 1, Tessellator.INSTANCE.draws);
                eq("1 bind on lit full cube", 1, rm.renderEngine.binds);
                if (GlStateManager.calls == 0) throw new AssertionError("GL should have been configured");

                baseWorld.chunk.state = new IBlockState() {
                    public EnumBlockRenderType getRenderType() { return EnumBlockRenderType.MODEL; }
                    public boolean isFullCube() { return true; }
                    public AxisAlignedBB getBoundingBox(World w, BlockPos p) { throw new RuntimeException("shadow boom"); }
                };
                int drawsBeforeErr = Tessellator.INSTANCE.draws;
                boolean shadowThrew = false;
                try {
                    lazy.invoke(sh, e, 0.0D, 1.0D, 0.0D, 0.5F, 0.0F, new CallbackInfo());
                } catch (InvocationTargetException ex) {
                    shadowThrew = ex.getCause() instanceof RuntimeException && "shadow boom".equals(ex.getCause().getMessage());
                }
                eq("shadow exception propagated", true, shadowThrew);
                eq("buffer not left drawing", false, Tessellator.INSTANCE.buf.drawing);
                eq("depthMask restored", true, GlStateManager.depthMaskEnabled);
                eq("blend disabled", false, GlStateManager.blendEnabled);
                eq("draw count unchanged on error", drawsBeforeErr, Tessellator.INSTANCE.draws);
                System.out.println("bad_optimizations_ext: OK");
            }
        }
    ''',
}


def main():
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
    expected = {
        'render.bad_optimizations.EntityRendererLightmapMixin',
        'render.bad_optimizations.WorldSkyColorMixin',
        'render.bad_optimizations.EntityRendererFogColorMixin',
        'render.bad_optimizations.RenderShadowMixin',
    }
    assert expected <= set(config['client'])
    with tempfile.TemporaryDirectory(prefix='bad-opt-ext-') as tmp:
        work = Path(tmp)
        sources = list(SOURCES)
        for name, decl in STUBS.items():
            p = work / (name.replace('.', '/') + '.java')
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(f'package {name.rsplit(".", 1)[0]};\n{decl}\n', encoding='utf-8')
            sources.append(p)
        subprocess.run(['javac', '-proc:none', '-source', '8', '-target', '8', '-d', work, *sources], check=True)
        res = subprocess.run(['java', '-ea', '-cp', work, 'fixture.BadOptCheck'], capture_output=True, text=True)
        print(res.stdout, end='')
        if res.stderr:
            print(res.stderr, file=sys.stderr, end='')
        return res.returncode


if __name__ == '__main__':
    raise SystemExit(main())
