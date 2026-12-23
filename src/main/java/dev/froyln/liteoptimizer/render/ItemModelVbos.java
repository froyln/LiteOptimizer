package dev.froyln.liteoptimizer.render;

import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.Vec3i;
import org.lwjgl.opengl.GL11;

/**
 * Caches static {@link SimpleBakedModel} item geometry in GPU {@link VertexBuffer}s for dropped
 * items, GUIs, and entities without display-list fixed-function lighting drift. Bails out while
 * {@link BlockModelLists} is compiling a display list so {@code model_display_lists} keeps working.
 */
public final class ItemModelVbos {
    private static final int MAX_VBOS = 8192;
    private static final int UNTINTED_DEFAULT = -1;
    private static final int GLINT = -8372020;
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final Object EMPTY_VBO = new Object();

    private static final BufferBuilder BUILDER = new BufferBuilder(4096);

    private static final class Entry {
        final int[] tintIndices;
        Object plain;
        Object glint;
        HashMap<TintKey, Object> tinted;

        Entry(int[] tintIndices) {
            this.tintIndices = tintIndices;
        }
    }

    private static final class TintKey {
        int[] colors;
        int hash;

        TintKey(int[] colors) {
            this.colors = colors;
            this.hash = Arrays.hashCode(colors);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof TintKey && Arrays.equals(colors, ((TintKey) o).colors);
        }
    }

    private static final IdentityHashMap<IBakedModel, Entry> BY_MODEL = new IdentityHashMap<IBakedModel, Entry>();
    private static int vboCount;
    private static boolean rendering;
    private static final int[][] SCRATCH_COLORS = new int[8][];
    private static final TintKey SCRATCH = new TintKey(new int[0]);

    private ItemModelVbos() {
    }

    public static boolean render(IBakedModel model, int color, ItemStack stack, ItemColors itemColors) {
        if (!OpenGlHelper.useVbo()) {
            if (vboCount > 0) {
                clear();
            }
            return false;
        }
        if (BlockModelLists.isCompiling() || rendering
                || model == null || model.getClass() != SimpleBakedModel.class
                || (color != UNTINTED_DEFAULT && color != GLINT)) {
            return false;
        }
        rendering = true;
        try {
            return renderStable(model, color, stack, itemColors);
        } finally {
            rendering = false;
        }
    }

    private static boolean renderStable(IBakedModel model, int color, ItemStack stack, ItemColors itemColors) {
        Entry cached = BY_MODEL.get(model);
        Entry entry = cached == null ? new Entry(tintIndices(model)) : cached;
        int slot;
        TintKey key = null;
        Object vbo;
        if (color == UNTINTED_DEFAULT && !stack.isEmpty() && entry.tintIndices.length > 0) {
            int[] tints = entry.tintIndices;
            if (tints.length >= SCRATCH_COLORS.length) {
                return false;
            }
            int[] colors = SCRATCH_COLORS[tints.length];
            if (colors == null) {
                SCRATCH_COLORS[tints.length] = colors = new int[tints.length];
            }
            for (int i = 0; i < tints.length; i++) {
                int k = itemColors.colorMultiplier(stack, tints[i]);
                if (EntityRenderer.anaglyphEnable) {
                    k = TextureUtil.anaglyphColor(k);
                }
                colors[i] = k | -16777216;
            }
            SCRATCH.colors = colors;
            SCRATCH.hash = Arrays.hashCode(colors);
            vbo = entry.tinted == null ? null : entry.tinted.get(SCRATCH);
            slot = 2;
            if (vbo == null) {
                key = new TintKey(colors.clone());
            }
        } else if (color == UNTINTED_DEFAULT) {
            vbo = entry.plain;
            slot = 0;
        } else {
            vbo = entry.glint;
            slot = 1;
        }

        if (vbo != null) {
            draw(vbo);
            return true;
        }

        Object built = buildVbo(model, color, stack, itemColors);
        boolean published = false;
        try {
            Entry target;
            if (vboCount >= MAX_VBOS) {
                clear();
                target = new Entry(entry.tintIndices);
            } else {
                target = entry;
            }
            if (slot == 0) {
                target.plain = built;
            } else if (slot == 1) {
                target.glint = built;
            } else {
                if (target.tinted == null) {
                    target.tinted = new HashMap<TintKey, Object>(4);
                }
                target.tinted.put(key, built);
            }
            BY_MODEL.put(model, target);
            vboCount++;
            published = true;
            draw(built);
            return true;
        } finally {
            if (!published && built instanceof VertexBuffer) {
                ((VertexBuffer) built).deleteGlBuffers();
            }
        }
    }

    private static Object buildVbo(IBakedModel model, int color, ItemStack stack, ItemColors itemColors) {
        boolean hasTints = color == UNTINTED_DEFAULT && !stack.isEmpty();
        boolean drawing = false;
        VertexBuffer vbo = null;
        try {
            BUILDER.begin(GL11.GL_QUADS, DefaultVertexFormats.ITEM);
            drawing = true;
            for (int f = 0; f < FACINGS.length; f++) {
                emitQuads(model.getQuads((IBlockState) null, FACINGS[f], 0L), color, stack, itemColors, hasTints);
            }
            emitQuads(model.getQuads((IBlockState) null, null, 0L), color, stack, itemColors, hasTints);
            BUILDER.finishDrawing();
            drawing = false;
            if (BUILDER.getVertexCount() == 0) {
                return EMPTY_VBO;
            }
            vbo = new VertexBuffer(DefaultVertexFormats.ITEM);
            vbo.bufferData(BUILDER.getByteBuffer());
            VertexBuffer result = vbo;
            vbo = null;
            return result;
        } finally {
            if (drawing) {
                try {
                    BUILDER.finishDrawing();
                } catch (IllegalStateException ignored) {
                }
            }
            BUILDER.reset();
            if (vbo != null) {
                vbo.deleteGlBuffers();
            }
        }
    }

    private static void emitQuads(List<BakedQuad> quads, int color, ItemStack stack, ItemColors itemColors, boolean hasTints) {
        for (int i = 0, n = quads.size(); i < n; i++) {
            BakedQuad quad = quads.get(i);
            int resolved = color;
            if (hasTints && quad.hasTintIndex()) {
                resolved = itemColors.colorMultiplier(stack, quad.getTintIndex());
                if (EntityRenderer.anaglyphEnable) {
                    resolved = TextureUtil.anaglyphColor(resolved);
                }
                resolved |= -16777216;
            }
            BUILDER.addVertexData(quad.getVertexData());
            BUILDER.putColor4(resolved);
            Vec3i normal = quad.getFace().getDirectionVec();
            BUILDER.putNormal((float) normal.getX(), (float) normal.getY(), (float) normal.getZ());
        }
    }

    private static void draw(Object cached) {
        if (cached == EMPTY_VBO) {
            return;
        }
        VertexBuffer vbo = (VertexBuffer) cached;
        VertexFormat fmt = DefaultVertexFormats.ITEM;
        int stride = fmt.getSize();
        int colorOffset = fmt.getColorOffset();
        int texOffset = fmt.getUvOffsetById(0);
        int normalOffset = fmt.getNormalOffset();

        vbo.bindBuffer();
        try {
            GlStateManager.glVertexPointer(3, GL11.GL_FLOAT, stride, 0);
            GlStateManager.glEnableClientState(GL11.GL_VERTEX_ARRAY);
            GlStateManager.glColorPointer(4, GL11.GL_UNSIGNED_BYTE, stride, colorOffset);
            GlStateManager.glEnableClientState(GL11.GL_COLOR_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.glTexCoordPointer(2, GL11.GL_FLOAT, stride, texOffset);
            GlStateManager.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            GL11.glNormalPointer(GL11.GL_BYTE, stride, (long) normalOffset);
            GlStateManager.glEnableClientState(GL11.GL_NORMAL_ARRAY);

            vbo.drawArrays(GL11.GL_QUADS);
        } finally {
            GlStateManager.glDisableClientState(GL11.GL_VERTEX_ARRAY);
            GlStateManager.glDisableClientState(GL11.GL_COLOR_ARRAY);
            OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.glDisableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
            GlStateManager.glDisableClientState(GL11.GL_NORMAL_ARRAY);
            GlStateManager.resetColor();
            vbo.unbindBuffer();
        }
    }

    public static void clear() {
        for (Entry entry : BY_MODEL.values()) {
            delete(entry.plain);
            delete(entry.glint);
            if (entry.tinted != null) {
                for (Object vbo : entry.tinted.values()) {
                    delete(vbo);
                }
            }
        }
        BY_MODEL.clear();
        vboCount = 0;
    }

    private static void delete(Object vbo) {
        if (vbo instanceof VertexBuffer) {
            ((VertexBuffer) vbo).deleteGlBuffers();
        }
    }

    private static int[] tintIndices(IBakedModel model) {
        int[] found = new int[0];
        for (int f = -1; f < FACINGS.length; f++) {
            List<BakedQuad> quads = model.getQuads((IBlockState) null, f < 0 ? null : FACINGS[f], 0L);
            for (int i = 0, n = quads.size(); i < n; i++) {
                BakedQuad quad = quads.get(i);
                if (quad.hasTintIndex() && Arrays.binarySearch(found, quad.getTintIndex()) < 0) {
                    found = Arrays.copyOf(found, found.length + 1);
                    found[found.length - 1] = quad.getTintIndex();
                    Arrays.sort(found);
                }
            }
        }
        return found;
    }
}
