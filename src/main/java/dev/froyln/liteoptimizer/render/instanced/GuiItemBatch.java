package dev.froyln.liteoptimizer.render.instanced;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiChest;
import net.minecraft.client.gui.inventory.GuiShulkerBox;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemTransformVec3f;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;

/** Only vanilla grids with disjoint, flat, untransformed icons can reorder draws. */
public final class GuiItemBatch {
    private static final InstancedBatchDrawer DRAWER = new InstancedBatchDrawer();
    private static final EnumFacing[] FACES = EnumFacing.values();
    private static boolean active;
    private static IBakedModel icon;

    private GuiItemBatch() {}

    public static void begin(Object screen) {
        if ((screen.getClass() != GuiChest.class && screen.getClass() != GuiShulkerBox.class)
                || !Config.isActive(Option.BATCHED_ITEMS_XPORBS)
                || !Config.isActive(Option.INSTANCED_ENTITY_MODELS)
                || !Config.isActive(Option.EXTENDED_AZDO_INSTANCING)
                || GlStateShadowTracker.isPassActive() || EntityShadowBatcher.isKorisShaderOrShadowActive()
                || !Minecraft.getMinecraft().player.inventory.getItemStack().isEmpty()
                || !InstancedEntityShader.isAvailable()) return;
        GlStateShadowTracker.beginPass();
        active = true;
    }

    public static void prepare(Object renderer, ItemStack stack, IBakedModel model) {
        if (!active) return;
        icon = renderer.getClass() == RenderItem.class && stack.getItem().getClass() == Item.class
            && !stack.hasTagCompound() && eligible(model) ? model : null;
        if (icon == null) flush();
    }

    private static boolean eligible(IBakedModel model) {
        if (model.getClass() != SimpleBakedModel.class || model.isGui3d() || model.isBuiltInRenderer()
                || model.getItemCameraTransforms().gui != ItemTransformVec3f.DEFAULT) return false;
        for (EnumFacing side : FACES) if (!model.getQuads(null, side, 0L).isEmpty()) return false;
        for (BakedQuad quad : model.getQuads(null, null, 0L)) {
            if (quad.getClass() != BakedQuad.class) return false;
            int[] data = quad.getVertexData();
            if (data.length != 28) return false;
            for (int i = 0; i < 28; i += 7) {
                for (int axis = 0; axis < 3; axis++) {
                    float v = Float.intBitsToFloat(data[i + axis]);
                    if (!(v >= 0 && v <= 1)) return false;
                }
            }
        }
        return true;
    }

    public static boolean enqueue(IBakedModel model, ItemStack stack, ItemColors colors) {
        if (icon == null || icon != model) return false;
        resetIcon();
        return InstancedItemRenderer.enqueueGui(DRAWER, model, stack, colors);
    }

    public static void resetIcon() { icon = null; }

    public static void flush() {
        if (!active || DRAWER.getTotalInstances() == 0) return;
        TextureManager textures = Minecraft.getMinecraft().getTextureManager();
        textures.bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        ITextureObject atlas = textures.getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        atlas.setBlurMipmap(false, false);
        try {
            InstancedItemRenderer.flushGui(DRAWER);
        } finally {
            DRAWER.clearFrame();
            atlas.restoreLastBlurMipmap();
        }
    }

    public static void end() {
        if (!active) return;
        try {
            flush();
        } finally {
            active = false;
            resetIcon();
            GlStateShadowTracker.endPass();
        }
    }
}
