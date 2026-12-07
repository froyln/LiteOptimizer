package dev.froyln.liteoptimizer.render;

import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GLAllocation;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

/**
 * Helper for render/model_display_lists. RenderItem.renderModel tessellates every quad of
 * an item model through the BufferBuilder on every call — per item frame per frame. For known
 * static baked geometry, the draw is compiled once into a display list keyed by model, colour
 * argument and the ItemColors result per tint index.
 * GL state (matrices, lightmap, texture, GlStateManager colour) stays outside the list, as in
 * vanilla. Lists are dropped on resource reload (models are rebaked) and when the cache grows
 * past {@link #MAX_LISTS}.
 */
public final class ItemModelLists {
    private static final int MAX_LISTS = 8192;
    private static final int UNTINTED_DEFAULT = -1;
    private static final int GLINT = -8372020;

    private static final class Lists {
        final int[] tintIndices;      // distinct tint indices used by the model's quads, sorted; empty = none
        int plain;                    // colour -1, no tints (or tints unused because stack is empty)
        int glint;                    // colour -8372020
        HashMap<TintKey, Integer> tinted;  // colour -1 with tints: key = resolved colours

        Lists(int[] tintIndices) {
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

    private static final IdentityHashMap<IBakedModel, Lists> BY_MODEL = new IdentityHashMap<IBakedModel, Lists>();
    private static int listCount;
    private static final ThreadLocal<Boolean> FIXED = new ThreadLocal<>();
    private static boolean rendering;
    // Reuse the tint key and color arrays for cache hits (one array per tint count).
    private static final int[][] SCRATCH_COLORS = new int[8][];
    private static final TintKey SCRATCH = new TintKey(new int[0]);

    private ItemModelLists() {}

    /** Set the current render transform's eligibility and return the enclosing scope's value. */
    public static boolean setFixedTransform(boolean fixed) {
        boolean previous = FIXED.get() == Boolean.TRUE;
        if (fixed) {
            FIXED.set(Boolean.TRUE);
        } else {
            FIXED.remove();
        }
        return previous;
    }

    public static void render(IBakedModel model, int color, ItemStack stack, ItemColors itemColors, Runnable draw) {
        // Only the exact vanilla implementation is known to return baked geometry. Subclasses,
        // wrappers and other implementations may return different quads on the same instance.
        if (FIXED.get() != Boolean.TRUE || rendering || BlockModelLists.isCompiling()
                || model.getClass() != SimpleBakedModel.class || (color != UNTINTED_DEFAULT && color != GLINT)) {
            draw.run();
            return;
        }
        rendering = true; // A modded color provider can reenter before GL compilation starts.
        try {
            renderStable(model, color, stack, itemColors, draw);
        } finally {
            rendering = false;
        }
    }

    private static void renderStable(IBakedModel model, int color, ItemStack stack, ItemColors itemColors, Runnable draw) {
        Lists cached = BY_MODEL.get(model);
        Lists lists = cached == null ? new Lists(tintIndices(model)) : cached;
        int slot;
        TintKey key = null;
        int id;
        if (color == UNTINTED_DEFAULT && !stack.isEmpty() && lists.tintIndices.length > 0) {
            int[] tints = lists.tintIndices;
            if (tints.length >= SCRATCH_COLORS.length) {
                draw.run();  // absurd tint count (mods): not cached
                return;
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
            Integer boxed = lists.tinted == null ? null : lists.tinted.get(SCRATCH);
            id = boxed == null ? 0 : boxed;
            slot = 2;
            if (id == 0) {
                key = new TintKey(colors.clone());
            }
        } else if (color == UNTINTED_DEFAULT) {
            id = lists.plain;
            slot = 0;
        } else {
            id = lists.glint;
            slot = 1;
        }
        if (id != 0) {
            BlockModelLists.replay(id);
            return;
        }
        final Lists target;
        if (listCount >= MAX_LISTS) {
            clear();
            target = new Lists(lists.tintIndices);
        } else {
            target = lists;
        }
        final TintKey tint = key;
        BlockModelLists.compile(draw, compiledId -> {
            if (slot == 0) {
                target.plain = compiledId;
            } else if (slot == 1) {
                target.glint = compiledId;
            } else {
                if (target.tinted == null) {
                    target.tinted = new HashMap<TintKey, Integer>(4);
                }
                target.tinted.put(tint, compiledId);
            }
            BY_MODEL.put(model, target);
            listCount++;
        });
    }

    /** Resource reload (models rebaked) or cache full: free every list. */
    public static void clear() {
        for (Lists lists : BY_MODEL.values()) {
            if (lists.plain != 0) GLAllocation.deleteDisplayLists(lists.plain);
            if (lists.glint != 0) GLAllocation.deleteDisplayLists(lists.glint);
            if (lists.tinted != null) {
                for (int id : lists.tinted.values()) {
                    GLAllocation.deleteDisplayLists(id);
                }
            }
        }
        BY_MODEL.clear();
        listCount = 0;
    }

    private static int[] tintIndices(IBakedModel model) {
        int[] found = new int[0];
        EnumFacing[] facings = EnumFacing.values();
        for (int f = -1; f < 6; f++) {
            List<BakedQuad> quads = model.getQuads((IBlockState) null, f < 0 ? null : facings[f], 0L);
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
