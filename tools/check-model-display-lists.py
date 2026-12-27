#!/usr/bin/env python3
"""Run the registered display-list handlers against Java 8 render and GL fixtures."""
import json
from pathlib import Path
import subprocess
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / 'src/main/java'
MOD = 'dev.froyln.liteoptimizer'
ASM = 'org.spongepowered.asm.mixin'
RENDER = 'net.minecraft.client.renderer'
MODEL = RENDER + '.block.model'
HOOKS = [f'{MOD}.mixin.render.model_display_lists.{name}Mixin'
         for name in ('RenderItem', 'BlockModelRenderer')]
SOURCES = HOOKS + [f'{MOD}.render.{name}ModelLists' for name in ('Item', 'Block')]
SOURCES.append(f'{MOD}.render.ModelDrawCalls')

STUBS = {
    f'{ASM}.Mixin': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Mixin { Class<?>[] value(); }
    ''',
    **{f'{ASM}.{name}': f'public @interface {name} {{}}' for name in ('Shadow', 'Final')},
    f'{ASM}.gen.Invoker': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Invoker { String value(); }
    ''',
    f'{ASM}.injection.At': 'public @interface At { String value(); String target() default ""; }',
    f'{ASM}.injection.Inject': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Inject { String[] method(); At at(); boolean cancellable() default false; }
    ''',
    f'{ASM}.injection.Redirect': '''
        @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME)
        public @interface Redirect { String[] method(); At at(); int require() default -1; }
    ''',
    f'{ASM}.injection.callback.CallbackInfo': '''
        public class CallbackInfo {
            private final boolean cancellable;
            public boolean cancelled;
            public CallbackInfo(boolean cancellable) { this.cancellable = cancellable; }
            public void cancel() { if (!cancellable) throw new AssertionError(); cancelled = true; }
        }
    ''',
    'org.lwjgl.opengl.GL11': 'public class GL11 { public static final int GL_COMPILE = 4864; }',
    'net.minecraft.block.state.IBlockState': 'public interface IBlockState {}',
    'net.minecraft.client.resources.IResourceManager': 'public interface IResourceManager {}',
    'net.minecraft.util.EnumFacing': 'public enum EnumFacing { DOWN, UP, NORTH, SOUTH, WEST, EAST }',
    'net.minecraft.item.ItemStack': '''
        public class ItemStack {
            public static final ItemStack EMPTY = new ItemStack(true);
            private final boolean empty;
            public ItemStack(boolean empty) { this.empty = empty; }
            public boolean isEmpty() { return empty; }
        }
    ''',
    f'{RENDER}.EntityRenderer': 'public class EntityRenderer { public static boolean anaglyphEnable; }',
    f'{RENDER}.texture.TextureUtil': 'public class TextureUtil { public static int anaglyphColor(int c) { return c; } }',
    f'{RENDER}.color.ItemColors': '''
        import net.minecraft.item.ItemStack;
        public class ItemColors {
            public int colorMultiplier(ItemStack stack, int index) { return index; }
        }
    ''',
    f'{RENDER}.GLAllocation': '''
        public class GLAllocation {
            public static int generateDisplayLists(int count) { return GlStateManager.allocate(count); }
            public static void deleteDisplayLists(int id) { GlStateManager.delete(id); }
        }
    ''',
    f'{RENDER}.GlStateManager': '''
        import java.util.*;
        import org.lwjgl.opengl.GL11;
        public class GlStateManager {
            public static final List<String> events = new ArrayList<>();
            private static final Map<Integer, List<String>> lists = new HashMap<>();
            private static int next, open;
            public static synchronized int allocate(int count) {
                if (count != 1) throw new AssertionError(count);
                lists.put(++next, new ArrayList<>());
                events.add("allocate:" + next);
                return next;
            }
            public static synchronized void glNewList(int id, int mode) {
                if (open != 0 || mode != GL11.GL_COMPILE || !lists.containsKey(id)) throw new AssertionError();
                open = id;
                events.add("begin:" + id);
            }
            public static synchronized void glEndList() {
                if (open == 0) throw new AssertionError("closed twice");
                events.add("end:" + open);
                open = 0;
            }
            public static synchronized void delete(int id) {
                if (open == id || lists.remove(id) == null) throw new AssertionError("invalid delete " + id);
                events.add("delete:" + id);
            }
            public static synchronized void callList(int id) {
                if (open != 0 || !lists.containsKey(id)) throw new AssertionError("invalid replay " + id);
                events.add("call:" + id);
                events.addAll(lists.get(id));
            }
            public static synchronized void vertex(String v) {
                (open == 0 ? events : lists.get(open)).add(v);
            }
            public static void resetColor() { events.add("reset"); }
        }
    ''',
    f'{RENDER}.vertex.VertexFormat': 'public class VertexFormat {}',
    f'{RENDER}.BufferBuilder': '''
        import java.util.*;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        public class BufferBuilder {
            private boolean drawing;
            final List<String> vertices = new ArrayList<>();
            public void begin(int mode, VertexFormat format) {
                if (drawing) throw new IllegalStateException("Already building!");
                drawing = true;
                reset();
            }
            public void finishDrawing() {
                if (!drawing) throw new IllegalStateException("Not building!");
                drawing = false;
            }
            public void reset() { vertices.clear(); }
            public void add(String vertex) {
                if (!drawing) throw new AssertionError("not drawing");
                vertices.add(vertex);
            }
        }
    ''',
    f'{RENDER}.Tessellator': '''
        public class Tessellator {
            private static final Tessellator INSTANCE = new Tessellator();
            private final BufferBuilder buffer = new BufferBuilder();
            public static Tessellator getInstance() { return INSTANCE; }
            public BufferBuilder getBuffer() { return buffer; }
            public void draw() {
                buffer.finishDrawing();
                for (String vertex : buffer.vertices) GlStateManager.vertex(vertex);
                buffer.reset();
            }
        }
    ''',
    f'{MODEL}.ItemCameraTransforms': '''
        public class ItemCameraTransforms { public enum TransformType { FIXED, GUI } }
    ''',
    f'{MODEL}.BakedQuad': '''
        public class BakedQuad {
            public final int vertex, tint;
            public BakedQuad(int vertex, int tint) { this.vertex = vertex; this.tint = tint; }
            public int vertex() { return vertex; }
            public boolean hasTintIndex() { return tint >= 0; }
            public int getTintIndex() { return tint; }
        }
    ''',
    f'{MODEL}.IBakedModel': '''
        import java.util.List;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.EnumFacing;
        public interface IBakedModel { List<BakedQuad> getQuads(IBlockState state, EnumFacing face, long seed); }
    ''',
    f'{MODEL}.SimpleBakedModel': '''
        import java.util.*;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.util.EnumFacing;
        public class SimpleBakedModel implements IBakedModel {
            private final List<BakedQuad> quads;
            public SimpleBakedModel(BakedQuad... quads) { this.quads = Arrays.asList(quads); }
            public List<BakedQuad> getQuads(IBlockState state, EnumFacing face, long seed) {
                return face == null ? quads : Collections.emptyList();
            }
        }
    ''',
    f'{RENDER}.RenderItem': '''
        import fixture.ListCheck;
        import net.minecraft.client.renderer.block.model.*;
        import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
        import net.minecraft.item.ItemStack;
        public class RenderItem {
            public Runnable beforeDraw = () -> {};
            public int glint;
            public void renderItemModel(ItemStack stack, IBakedModel model, TransformType transform) {
                Runnable vanilla = () -> renderItem(stack, model);
                if (ListCheck.redirect(this, "scope", vanilla, this, stack, model, stack, model, transform, false)) return;
                ListCheck.inject(this, "scope", "HEAD", stack, model, transform, false);
                vanilla.run();
                ListCheck.inject(this, "scope", "RETURN", stack, model, transform, false);
            }
            public void renderItem(ItemStack stack, IBakedModel model) {
                beforeDraw.run();
                renderModel(model, stack);
                for (int i = 0; i < glint; i++) renderModel(model, -8372020);
            }
            private void renderModel(IBakedModel model, ItemStack stack) {
                ListCheck.redirect(this, "plain", () -> renderModel(model, -1, stack), this, model, -1, stack);
            }
            public void renderModel(IBakedModel model, int color) {
                ListCheck.redirect(this, "color", () -> renderModel(model, color, ItemStack.EMPTY), this, model, color, ItemStack.EMPTY);
            }
            // Fixture bridge stands in for the Mixin-generated invoker of the private method.
            public void renderModel(IBakedModel model, int color, ItemStack stack) {
                if (ListCheck.inject(this, "item", "HEAD", model, color, stack)) {
                    ListCheck.inject(this, "item", "RETURN", model, color, stack);
                    return;
                }
                ListCheck.drawItem(this, model, color, stack);
                ListCheck.inject(this, "item", "RETURN", model, color, stack);
            }
        }
    ''',
    f'{RENDER}.BlockModelRenderer': '''
        import fixture.ListCheck;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.client.renderer.block.model.IBakedModel;
        import net.minecraft.item.ItemStack;
        public class BlockModelRenderer {
            public void renderModelBrightnessColor(IBakedModel model, float b, float r, float g, float blue) {
                ListCheck.redirect(this, "frame", () -> renderModelBrightnessColor(null, model, b, r, g, blue),
                                   this, null, model, b, r, g, blue);
            }
            public void renderModelBrightnessColor(IBlockState state, IBakedModel model, float b, float r, float g, float blue) {
                if (ListCheck.inject(this, "block", "HEAD", state, model, b, r, g, blue)) return;
                ListCheck.drawBlock(this, model, state);
                ListCheck.inject(this, "block", "RETURN", state, model, b, r, g, blue);
            }
        }
    ''',
    'fixture.ListCheck': '''
        import java.lang.reflect.*;
        import java.util.*;
        import java.util.concurrent.*;
        import dev.froyln.liteoptimizer.mixin.render.model_display_lists.*;
        import dev.froyln.liteoptimizer.render.*;
        import net.minecraft.block.state.IBlockState;
        import net.minecraft.client.renderer.*;
        import net.minecraft.client.renderer.block.model.*;
        import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
        import net.minecraft.client.renderer.color.ItemColors;
        import net.minecraft.client.renderer.vertex.VertexFormat;
        import net.minecraft.item.ItemStack;
        import net.minecraft.util.EnumFacing;
        import org.spongepowered.asm.mixin.Mixin;
        import org.spongepowered.asm.mixin.gen.Invoker;
        import org.spongepowered.asm.mixin.injection.*;
        import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

        public class ListCheck {
            private static final String M = "Lnet/minecraft/client/renderer/block/model/IBakedModel;";
            private static final String S = "Lnet/minecraft/item/ItemStack;";
            private static final String B = "Lnet/minecraft/block/state/IBlockState;";
            private static final String R = "Lnet/minecraft/client/renderer/";
            private static final Map<String, String> methods = new HashMap<>(), calls = new HashMap<>();
            private static final RenderItem item = new RenderItem();
            private static final BlockModelRenderer block = new BlockModelRenderer();
            private static final Object itemHooks = new RenderItemMixin() {
                public void liteoptimizer$invokeRenderModel(IBakedModel model, int color, ItemStack stack) {
                    item.renderModel(model, color, stack);
                }
            };
            private static final Object blockHooks = new BlockModelRendererMixin() {};
            private static final ItemStack STACK = new ItemStack(false);
            private static final RuntimeException BROKEN = new RuntimeException("model failed");
            private static ItemColors colors = new ItemColors();
            static {
                methods.put("scope", "renderItemModel(" + S + M + R + "block/model/ItemCameraTransforms$TransformType;Z)V");
                methods.put("plain", "renderModel(" + M + S + ")V");
                methods.put("color", "renderModel(" + M + "I)V");
                methods.put("item", "renderModel(" + M + "I" + S + ")V");
                methods.put("frame", "renderModelBrightnessColor(" + M + "FFFF)V");
                methods.put("block", "renderModelBrightnessColor(" + B + M + "FFFF)V");
                methods.put("item-begin", methods.get("item"));
                methods.put("item-upload", methods.get("item"));
                methods.put("block-begin", "renderModelBrightnessColorQuads(FFFFLjava/util/List;)V");
                methods.put("block-upload", methods.get("block-begin"));
                calls.put("scope", R + "RenderItem;renderItem(" + S + M + ")V");
                calls.put("plain", R + "RenderItem;" + methods.get("item"));
                calls.put("color", calls.get("plain"));
                calls.put("frame", R + "BlockModelRenderer;" + methods.get("block"));
                calls.put("item-begin", R + "BufferBuilder;begin(I" + R + "vertex/VertexFormat;)V");
                calls.put("block-begin", calls.get("item-begin"));
                calls.put("item-upload", R + "Tessellator;draw()V");
                calls.put("block-upload", calls.get("item-upload"));
                try {
                    Field field = RenderItemMixin.class.getDeclaredField("itemColors");
                    field.setAccessible(true);
                    field.set(itemHooks, new ItemColors() {
                        public int colorMultiplier(ItemStack stack, int index) {
                            return colors.colorMultiplier(stack, index);
                        }
                    });
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
            private static Object invoke(Object receiver, Method hook, Object[] args) {
                try {
                    hook.setAccessible(true);
                    return hook.invoke(receiver, args);
                } catch (InvocationTargetException e) {
                    if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
                    if (e.getCause() instanceof Error) throw (Error) e.getCause();
                    throw new AssertionError(e.getCause());
                } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            }
            private static Object hooks(Object renderer) {
                Object candidate = renderer instanceof RenderItem ? itemHooks : blockHooks;
                if (candidate.getClass().getSuperclass().getAnnotation(Mixin.class).value()[0] != renderer.getClass())
                    throw new AssertionError("wrong mixin target");
                return candidate;
            }
            private static boolean matches(String[] names, String point) {
                String method = methods.get(point);
                return Arrays.asList(names).contains(method)
                    || Arrays.asList(names).contains(method.substring(0, method.indexOf('(')));
            }
            public static boolean inject(Object renderer, String method, String at, Object... args) {
                Object candidate = hooks(renderer);
                for (Method hook : candidate.getClass().getSuperclass().getDeclaredMethods()) {
                    Inject inject = hook.getAnnotation(Inject.class);
                    if (inject == null || !matches(inject.method(), method) || !inject.at().value().equals(at)) continue;
                    CallbackInfo ci = new CallbackInfo(inject.cancellable());
                    Object[] invocation = Arrays.copyOf(args, args.length + 1);
                    invocation[args.length] = ci;
                    invoke(candidate, hook, invocation);
                    if (ci.cancelled) return true;
                }
                return false;
            }
            public static boolean redirect(Object renderer, String method, Runnable vanilla, Object... args) {
                Object candidate = hooks(renderer);
                for (Method hook : candidate.getClass().getSuperclass().getDeclaredMethods()) {
                    Redirect redirect = hook.getAnnotation(Redirect.class);
                    if (redirect == null || !matches(redirect.method(), method) ||
                        !redirect.at().value().equals("INVOKE") || !redirect.at().target().equals(calls.get(method))) continue;
                    if (method.equals("plain") || method.equals("color")) {
                        try {
                            Method invoker = RenderItemMixin.class.getDeclaredMethod(
                                "liteoptimizer$invokeRenderModel", IBakedModel.class, int.class, ItemStack.class);
                            equal("private vanilla invoker", "renderModel", invoker.getAnnotation(Invoker.class).value());
                        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
                    }
                    invoke(candidate, hook, args);
                    return true;
                }
                // renderItemModel needs its own HEAD/RETURN simulation for the pre-fix probe.
                if (method.equals("scope")) return false;
                vanilla.run();
                return true;
            }
            private static BufferBuilder begin(Object renderer, String method, Tessellator tessellator) {
                BufferBuilder buffer = tessellator.getBuffer();
                VertexFormat format = new VertexFormat();
                redirect(renderer, method + "-begin", () -> buffer.begin(7, format), buffer, 7, format);
                return buffer;
            }
            private static void upload(Object renderer, String method, Tessellator tessellator) {
                redirect(renderer, method + "-upload", tessellator::draw, tessellator);
            }
            public static void drawItem(RenderItem renderer, IBakedModel model, int color, ItemStack stack) {
                Tessellator tessellator = Tessellator.getInstance();
                BufferBuilder buffer = begin(renderer, "item", tessellator);
                for (EnumFacing face : Arrays.asList(EnumFacing.DOWN, EnumFacing.NORTH, null)) {
                    for (BakedQuad quad : model.getQuads(null, face, 0L)) {
                        int resolved = color;
                        if (color == -1 && !stack.isEmpty() && quad.hasTintIndex())
                            resolved = colors.colorMultiplier(stack, quad.tint) | -16777216;
                        buffer.add(quad.vertex() + "/" + resolved);
                    }
                }
                upload(renderer, "item", tessellator);
            }
            public static void drawBlock(BlockModelRenderer renderer, IBakedModel model, IBlockState state) {
                Tessellator tessellator = Tessellator.getInstance();
                for (EnumFacing face : Arrays.asList(EnumFacing.DOWN, EnumFacing.NORTH, null)) {
                    for (BakedQuad quad : model.getQuads(state, face, 0L)) {
                        BufferBuilder buffer = begin(renderer, "block", tessellator);
                        buffer.add(quad.vertex() + "/-1");
                        upload(renderer, "block", tessellator);
                    }
                }
            }
            private static IBakedModel simple(int vertex) { return new SimpleBakedModel(new BakedQuad(vertex, -1)); }
            private static void fixed(IBakedModel model) { item.renderItemModel(STACK, model, TransformType.FIXED); }
            private static void frame(IBakedModel model) { block.renderModelBrightnessColor(model, 1, 1, 1, 1); }
            private static void events(String... expected) {
                List<String> observed = new ArrayList<>(GlStateManager.events);
                GlStateManager.events.clear();
                equal("GL trace", Arrays.asList(expected), observed);
            }
            private static void equal(String label, Object expected, Object got) {
                if (!Objects.equals(expected, got)) throw new AssertionError(label + ": expected " + expected + ", got " + got);
            }
            private static void expectThrow(Runnable body) {
                try { body.run(); } catch (RuntimeException e) { equal("original exception", BROKEN, e); return; }
                throw new AssertionError("render exception swallowed");
            }
            private static void retained(Class<?> cache, int expected) throws Exception {
                // Reload/getQuads cannot observe an empty identity-map entry; inspect strong keys directly.
                Field map = cache.getDeclaredField("BY_MODEL");
                map.setAccessible(true);
                equal(cache.getSimpleName() + " retained models", expected, ((Map<?, ?>) map.get(null)).size());
                if (expected == 0) {
                    Field count = cache.getDeclaredField("listCount");
                    count.setAccessible(true);
                    equal(cache.getSimpleName() + " list count", 0, count.getInt(null));
                }
            }
            private static void itemThrow() throws Exception {
                IBakedModel model = new SimpleBakedModel(new BakedQuad(10, -1), new BakedQuad(11, 1));
                colors = new ItemColors() {
                    int calls;
                    public int colorMultiplier(ItemStack stack, int index) {
                        if (++calls == 2) throw BROKEN; // after recording the first quad, not during admission
                        return index;
                    }
                };
                expectThrow(() -> fixed(model));
                events("allocate:1", "begin:1", "end:1", "delete:1");
                retained(ItemModelLists.class, 0);
                item.renderItem(STACK, simple(12));  // direct call must not inherit FIXED
                events("12/-1");
                fixed(model);
                fixed(model);
                events("allocate:2", "begin:2", "end:2", "call:2", "10/-1", "11/-16777215", "reset",
                       "call:2", "10/-1", "11/-16777215", "reset");
            }
            private static void blockThrow() throws Exception {
                boolean[] fail = {true};
                IBakedModel model = (state, face, seed) -> {
                    if (face == EnumFacing.DOWN) return Collections.singletonList(new BakedQuad(20, -1));
                    if (face == EnumFacing.NORTH && fail[0]) throw BROKEN;  // after the previous quad uploaded
                    return Collections.emptyList();
                };
                expectThrow(() -> frame(model));
                events("allocate:1", "begin:1", "end:1", "delete:1");
                retained(BlockModelLists.class, 0);
                fail[0] = false;
                frame(model);
                frame(model);
                events("allocate:2", "begin:2", "end:2", "call:2", "20/-1", "reset", "call:2", "20/-1", "reset");
            }
            private static void blockBufferThrow() throws Exception {
                boolean[] fail = {true};
                IBakedModel model = new SimpleBakedModel(new BakedQuad(21, -1) {
                    public int vertex() {
                        if (fail[0]) throw BROKEN; // between begin and upload, like getVertexData()
                        return super.vertex();
                    }
                });
                expectThrow(() -> frame(model));
                events("allocate:1", "begin:1", "end:1", "delete:1");
                retained(BlockModelLists.class, 0);
                fail[0] = false;
                frame(model);
                frame(model);
                events("allocate:2", "begin:2", "end:2", "call:2", "21/-1", "reset", "call:2", "21/-1", "reset");
            }
            private static void scopes() throws Exception {
                IBakedModel outer = simple(30), inner = simple(31);
                item.beforeDraw = () -> {
                    item.beforeDraw = () -> {};
                    ExecutorService pool = Executors.newSingleThreadExecutor();
                    try { pool.submit(() -> item.renderItem(STACK, inner)).get(5, TimeUnit.SECONDS); }
                    catch (Exception e) { throw new AssertionError(e); }
                    finally { pool.shutdownNow(); }
                    item.renderItemModel(STACK, inner, TransformType.GUI);
                    item.beforeDraw = () -> { throw BROKEN; };
                    expectThrow(() -> item.renderItemModel(STACK, inner, TransformType.GUI));
                    item.beforeDraw = () -> {};
                };
                fixed(outer);
                events("31/-1", "31/-1", "allocate:1", "begin:1", "end:1", "call:1", "30/-1", "reset");
                item.renderItem(STACK, outer);
                events("30/-1");
            }
            private static void rejected() throws Exception {
                BakedQuad[] excess = new BakedQuad[8];
                for (int i = 0; i < excess.length; i++) excess[i] = new BakedQuad(i, i);
                item.beforeDraw = () -> item.renderModel(simple(99), 42);
                fixed(new SimpleBakedModel(excess));
                events("99/42", "0/-16777216", "1/-16777215", "2/-16777214", "3/-16777213",
                       "4/-16777212", "5/-16777211", "6/-16777210", "7/-16777209");
                retained(ItemModelLists.class, 0);
            }
            private static void dynamic() throws Exception {
                final int[] vertex = {40};
                IBakedModel model = new SimpleBakedModel() {
                    public List<BakedQuad> getQuads(IBlockState state, EnumFacing face, long seed) {
                        return face == null ? Collections.singletonList(new BakedQuad(vertex[0], -1)) : Collections.emptyList();
                    }
                };
                fixed(model);
                vertex[0]++;
                fixed(model);
                events("40/-1", "41/-1");
                retained(ItemModelLists.class, 0);
            }
            private static void stable() throws Exception {
                IBakedModel model = simple(50);
                item.glint = 2; // vanilla issues two glint passes
                fixed(model);
                fixed(model);
                events("allocate:1", "begin:1", "end:1", "call:1", "50/-1", "reset",
                       "allocate:2", "begin:2", "end:2", "call:2", "50/-8372020", "reset", "call:2", "50/-8372020", "reset",
                       "call:1", "50/-1", "reset", "call:2", "50/-8372020", "reset", "call:2", "50/-8372020", "reset");
                retained(ItemModelLists.class, 1);
                block.renderModelBrightnessColor(new IBlockState() {}, model, 1, 1, 1, 1);
                events("50/-1");
                frame(model);
                frame(model);
                events("allocate:3", "begin:3", "end:3", "call:3", "50/-1", "reset", "call:3", "50/-1", "reset");
            }
            public static void main(String[] args) throws Exception {
                switch (args[0]) {
                    case "item-throw": itemThrow(); break;
                    case "block-throw": blockThrow(); break;
                    case "block-buffer-throw": blockBufferThrow(); break;
                    case "fixed-scope": scopes(); break;
                    case "rejected": rejected(); break;
                    case "dynamic": dynamic(); break;
                    case "stable": stable(); break;
                    default: throw new AssertionError(args[0]);
                }
                System.out.println(args[0] + ": OK");
            }
        }
    ''',
}


def main():
    version = subprocess.run(['javac', '-version'], check=True, capture_output=True, text=True)
    if not (version.stdout + version.stderr).startswith('javac 1.8.'):
        raise SystemExit('Put a Java 8 JDK on PATH before running this check')
    config = json.loads((ROOT / 'src/main/resources/mixins.liteoptimizer.json').read_text())
    assert set(HOOKS) <= {config['package'] + '.' + m for m in config['client']}
    cases = ('item-throw', 'block-throw', 'block-buffer-throw', 'fixed-scope', 'rejected', 'dynamic', 'stable')
    sources = [JAVA / (name.replace('.', '/') + '.java') for name in SOURCES]
    failures = 0
    with tempfile.TemporaryDirectory(prefix='model-display-lists-') as tmp:
        work = Path(tmp)
        for name, declaration in STUBS.items():
            source = work / (name.replace('.', '/') + '.java')
            source.parent.mkdir(parents=True, exist_ok=True)
            source.write_text(f'package {name.rsplit(".", 1)[0]};\n{declaration}\n', encoding='utf-8')
            sources.append(source)
        subprocess.run(['javac', '-proc:none', '-d', work, *sources], cwd=work, check=True, timeout=30)
        for case in cases:
            result = subprocess.run(['java', '-cp', work, 'fixture.ListCheck', case], cwd=work,
                                    capture_output=True, text=True, timeout=15)
            if (result.returncode, result.stdout, result.stderr) == (0, f'{case}: OK\n', ''):
                print(f'{case}: pass (exit 0, stderr empty)')
            else:
                failures += 1
                print(f'{case}: fail (exit {result.returncode}, stdout={result.stdout!r})', flush=True)
                print(result.stderr, file=sys.stderr, end='')
    print(f'{len(cases) - failures}/{len(cases)} cases passed')
    return bool(failures)


if __name__ == '__main__':
    raise SystemExit(main())
