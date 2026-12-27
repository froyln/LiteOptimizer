package dev.froyln.liteoptimizer.render.instanced;

import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

/**
 * GPU-instanced dropped-item batcher sharing {@link InstancedEntityShader} and
 * {@link InstancedBatchDrawer}. Reuses {@link GlStateShadowTracker} when active (gracefully falling
 * back to {@code ItemModelVbos} if {@code instanced_entity_models} is disabled).
 */
public final class InstancedItemRenderer {
    private static final int MAX_MODELS = 8192;
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final int[][] SCRATCH_COLORS = new int[8][];
    private static final TintKey SCRATCH_KEY = new TintKey(new int[0]);

    private static final GeometryMegaVbo MEGA_VBO = new GeometryMegaVbo();
    private static final InstancedBatchDrawer DRAWER = new InstancedBatchDrawer();
    private static final IdentityHashMap<IBakedModel, ModelEntry> BY_MODEL =
        new IdentityHashMap<IBakedModel, ModelEntry>();

    private static boolean passActive;
    private static int entityItemDepth;
    private static int meshCount;

    private InstancedItemRenderer() {
    }

    public static void beginFrame() {
        entityItemDepth = 0;
        passActive = !EntityShadowBatcher.isKorisShaderOrShadowActive()
            && InstancedEntityShader.isAvailable();
    }

    public static void enterEntityItem() {
        if (passActive) {
            entityItemDepth++;
        }
    }

    public static void exitEntityItem() {
        if (entityItemDepth > 0) {
            entityItemDepth--;
        }
    }

    public static boolean tryEnqueue(IBakedModel model, ItemStack stack, ItemColors itemColors) {
        if (!passActive
            || entityItemDepth <= 0
            || !GlStateShadowTracker.canInstanceDroppedItem()
            || model == null
            || model.getClass() != SimpleBakedModel.class
            || model.isBuiltInRenderer()) {
            return false;
        }
        int meshId = getOrRegisterMesh(model, stack, itemColors);
        if (meshId < 0) {
            return false;
        }
        int texId = GlStateShadowTracker.getTex0Id();
        if (texId <= 0) {
            return false;
        }
        DRAWER.enqueue(
            meshId,
            texId,
            GlStateShadowTracker.isCullEnabled(),
            GlStateShadowTracker.isAlphaEnabled(),
            GlStateShadowTracker.getAlphaRef(),
            GlStateShadowTracker.currentModelView(),
            GlStateShadowTracker.getPackedColor(),
            GlStateShadowTracker.getBlockLight(),
            GlStateShadowTracker.getSkyLight()
        );
        return true;
    }

    public static void flush(TextureManager textureManager) {
        if (!passActive) {
            return;
        }
        try {
            if (DRAWER.getTotalInstances() == 0) {
                return;
            }
            ITextureObject atlas = textureManager != null
                ? textureManager.getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE)
                : null;
            if (atlas != null) {
                atlas.setBlurMipmap(false, false);
            }
            try {
                DRAWER.flush(MEGA_VBO, true);
            } finally {
                if (atlas != null) {
                    atlas.restoreLastBlurMipmap();
                }
            }
        } finally {
            DRAWER.clearFrame();
            entityItemDepth = 0;
            passActive = false;
        }
    }

    public static void clear() {
        DRAWER.clearFrame();
        BY_MODEL.clear();
        meshCount = 0;
        MEGA_VBO.clear(true);
    }

    static boolean enqueueGui(InstancedBatchDrawer drawer, IBakedModel model, ItemStack stack, ItemColors colors) {
        if (passActive || meshCount >= MAX_MODELS || !GlStateShadowTracker.canInstanceGui()) return false;
        int id = getOrRegisterMesh(model, stack, colors);
        if (id < 0 || !MEGA_VBO.ensureUploaded()) return false;
        drawer.enqueue(id, GlStateShadowTracker.getTex0Id(), GlStateShadowTracker.isCullEnabled(),
            true, GlStateShadowTracker.getAlphaRef(), GlStateShadowTracker.currentModelView(), -1, 0f, 0f);
        return true;
    }

    static void flushGui(InstancedBatchDrawer drawer) {
        drawer.flushGui(MEGA_VBO);
    }

    private static int getOrRegisterMesh(IBakedModel model, ItemStack stack, ItemColors itemColors) {
        ModelEntry entry = BY_MODEL.get(model);
        if (entry == null) {
            if (meshCount >= MAX_MODELS) {
                clear();
            }
            entry = new ModelEntry(findTintIndices(model));
            BY_MODEL.put(model, entry);
        }
        if (entry.tintIndices.length > 0 && stack != null && !stack.isEmpty() && itemColors != null) {
            int[] tints = entry.tintIndices;
            if (tints.length >= SCRATCH_COLORS.length) {
                return -1;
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
                colors[i] = k;
            }
            SCRATCH_KEY.colors = colors;
            SCRATCH_KEY.hash = Arrays.hashCode(colors);
            Integer existing = entry.tinted == null ? null : entry.tinted.get(SCRATCH_KEY);
            if (existing != null) {
                return existing.intValue();
            }
            int id = MEGA_VBO.registerBakedModel(model, stack, itemColors, true);
            if (id >= 0) {
                if (entry.tinted == null) {
                    entry.tinted = new HashMap<TintKey, Integer>(4);
                }
                entry.tinted.put(new TintKey(colors.clone()), Integer.valueOf(id));
                meshCount++;
            }
            return id;
        }
        if (entry.plain == -2) {
            int id = MEGA_VBO.registerBakedModel(model, stack, itemColors, false);
            entry.plain = id;
            if (id >= 0) {
                meshCount++;
            }
        }
        return entry.plain;
    }

    private static int[] findTintIndices(IBakedModel model) {
        int[] found = new int[0];
        for (int f = -1; f < FACINGS.length; f++) {
            List<BakedQuad> quads = model.getQuads((IBlockState) null, f < 0 ? null : FACINGS[f], 0L);
            if (quads == null || quads.isEmpty()) {
                continue;
            }
            for (int i = 0, n = quads.size(); i < n; i++) {
                BakedQuad quad = quads.get(i);
                if (quad != null && quad.hasTintIndex() && Arrays.binarySearch(found, quad.getTintIndex()) < 0) {
                    found = Arrays.copyOf(found, found.length + 1);
                    found[found.length - 1] = quad.getTintIndex();
                    Arrays.sort(found);
                }
            }
        }
        return found;
    }

    private static final class ModelEntry {
        final int[] tintIndices;
        int plain = -2;
        Map<TintKey, Integer> tinted;

        ModelEntry(int[] tintIndices) {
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
}
