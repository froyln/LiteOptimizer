package dev.froyln.liteoptimizer.render.texture;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.render.SodiumWorldRenderer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.EnumFacing;

/**
 * Tracks animated block/item/fluid/particle sprites that are actually visible or sampled each
 * tick so off-screen sprites skip {@code glTexSubImage2D} uploads.
 */
public final class AnimatedTextureTracker {
    private static final int MAX_MODEL_CACHE = 16384;
    private static final TextureAtlasSprite[] EMPTY = new TextureAtlasSprite[0];
    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final IdentityHashMap<IBakedModel, TextureAtlasSprite[]> MODEL_SPRITES =
            new IdentityHashMap<IBakedModel, TextureAtlasSprite[]>();

    private AnimatedTextureTracker() {
    }

    public static boolean shouldFilter() {
        Minecraft mc = Minecraft.getMinecraft();
        return mc != null
                && mc.world != null
                && SodiumWorldRenderer.getInstanceNullable() != null
                && SodiumClientMod.options().advanced.animateOnlyVisibleTextures;
    }

    public static void markActive(TextureAtlasSprite sprite) {
        if (sprite instanceof IAnimatedSpriteTrackable) {
            ((IAnimatedSpriteTrackable) sprite).liteoptimizer$markActive();
        }
    }

    public static void markModelSpritesActive(IBakedModel model) {
        if (model == null) {
            return;
        }
        if (model.getClass() == SimpleBakedModel.class) {
            TextureAtlasSprite[] cached = MODEL_SPRITES.get(model);
            if (cached == null) {
                if (MODEL_SPRITES.size() >= MAX_MODEL_CACHE) {
                    MODEL_SPRITES.clear();
                }
                cached = collectModelSprites(model);
                MODEL_SPRITES.put(model, cached);
            }
            for (int i = 0; i < cached.length; i++) {
                markActive(cached[i]);
            }
            return;
        }
        markDynamicModelSprites(model);
    }

    public static void clearModelCache() {
        MODEL_SPRITES.clear();
    }

    public static int cachedModelCount() {
        return MODEL_SPRITES.size();
    }

    public static TextureAtlasSprite[] collectModelSprites(IBakedModel model) {
        List<TextureAtlasSprite> found = null;
        for (int f = -1; f < FACINGS.length; f++) {
            EnumFacing face = f < 0 ? null : FACINGS[f];
            List<BakedQuad> quads = model.getQuads((IBlockState) null, face, 0L);
            if (quads == null || quads.isEmpty()) {
                continue;
            }
            for (int i = 0, n = quads.size(); i < n; i++) {
                BakedQuad quad = quads.get(i);
                if (quad == null) {
                    continue;
                }
                TextureAtlasSprite sprite = quad.getSprite();
                if (sprite == null || !(sprite instanceof IAnimatedSpriteTrackable)
                        || !((IAnimatedSpriteTrackable) sprite).liteoptimizer$isAnimated()) {
                    continue;
                }
                if (found == null) {
                    found = new ArrayList<TextureAtlasSprite>(4);
                    found.add(sprite);
                } else if (!containsIdentity(found, sprite)) {
                    found.add(sprite);
                }
            }
        }
        return found == null ? EMPTY : found.toArray(new TextureAtlasSprite[found.size()]);
    }

    private static void markDynamicModelSprites(IBakedModel model) {
        for (int f = -1; f < FACINGS.length; f++) {
            EnumFacing face = f < 0 ? null : FACINGS[f];
            List<BakedQuad> quads = model.getQuads((IBlockState) null, face, 0L);
            if (quads == null || quads.isEmpty()) {
                continue;
            }
            for (int i = 0, n = quads.size(); i < n; i++) {
                BakedQuad quad = quads.get(i);
                if (quad != null) {
                    markActive(quad.getSprite());
                }
            }
        }
    }

    private static boolean containsIdentity(List<TextureAtlasSprite> list, TextureAtlasSprite target) {
        for (int i = 0, n = list.size(); i < n; i++) {
            if (list.get(i) == target) {
                return true;
            }
        }
        return false;
    }

    public static int updateFilteredAnimations(int glTextureId, List<TextureAtlasSprite> sprites, boolean filter) {
        boolean bound = false;
        int updated = 0;
        for (int i = 0, n = sprites.size(); i < n; i++) {
            TextureAtlasSprite sprite = sprites.get(i);
            if (filter && sprite instanceof IAnimatedSpriteTrackable) {
                if (!((IAnimatedSpriteTrackable) sprite).liteoptimizer$consumeActive()) {
                    continue;
                }
            }
            if (!bound) {
                TextureUtil.bindTexture(glTextureId);
                bound = true;
            }
            sprite.updateAnimation();
            updated++;
        }
        return updated;
    }
}
