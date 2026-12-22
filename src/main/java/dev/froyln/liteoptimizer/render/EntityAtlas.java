package dev.froyln.liteoptimizer.render;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Map;
import net.minecraft.client.renderer.entity.RenderShulker;
import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.util.ResourceLocation;

/** Entity textures on the block atlas. Square padding prevents Stitcher rotating a wide skin. */
public final class EntityAtlas extends TextureAtlasSprite {
    static final String[] CHESTS = {
        "entity/chest/normal", "entity/chest/normal_double", "entity/chest/trapped",
        "entity/chest/trapped_double", "entity/chest/christmas", "entity/chest/christmas_double",
        "entity/chest/ender"
    };
    static final String[] SKULLS = {
        "entity/skeleton/skeleton", "entity/skeleton/wither_skeleton", "entity/zombie/zombie",
        null, "entity/creeper/creeper"
    };
    static final String[] BEDS = new String[16], BOXES = new String[16];
    static final String SIGN = "entity/sign", BANNER = "entity/banner_base", FONT = "font/ascii";
    private int imageWidth, imageHeight;
    private boolean mergedSides;

    private EntityAtlas(String name) {
        super("minecraft:" + name);
    }

    public static void register(Map<String, TextureAtlasSprite> sprites) {
        for (EnumDyeColor dye : EnumDyeColor.values()) {
            int i = dye.getMetadata();
            BEDS[i] = "entity/bed/" + dye.getDyeColorName();
            ResourceLocation skin = RenderShulker.SHULKER_ENDERGOLEM_TEXTURE[i];
            String path = skin.getPath();
            BOXES[i] = path.substring("textures/".length(), path.length() - 4);
        }
        for (String[] group : new String[][] { CHESTS, SKULLS, BEDS, BOXES, { SIGN, BANNER, FONT } }) {
            for (String name : group) {
                if (name == null) continue;
                EntityAtlas sprite = new EntityAtlas(name);
                sprites.putIfAbsent(sprite.getIconName(), sprite);
            }
        }
    }

    static EntityAtlas lookup(TextureMap map, String name) {
        TextureAtlasSprite sprite = map.getAtlasSprite("minecraft:" + name);
        return sprite instanceof EntityAtlas && sprite.getFrameCount() != 0 ? (EntityAtlas) sprite : null;
    }

    @Override
    public void loadSprite(PngSizeInfo info, boolean animated) throws IOException {
        imageWidth = info.pngWidth;
        imageHeight = info.pngHeight;
        int side = Math.max(imageWidth, imageHeight);
        if (animated || side > 512 || Integer.bitCount(side) != 1) {
            throw new IOException("Unsupported entity sprite dimensions or animation: " + getIconName());
        }
        width = height = side;
    }

    @Override
    public void loadSpriteFrames(IResource resource, int levels) throws IOException {
        mergedSides = false;
        BufferedImage image = TextureUtil.readBufferedImage(resource.getInputStream());
        int[][] pixels = new int[levels][];
        pixels[0] = image.getRGB(0, 0, imageWidth, imageHeight, new int[width * height], 0, width);
        if ("Default".equals(resource.getResourcePackName()) && imageHeight == 64) {
            // Closed storage uses a continuous strip starting at row 48. Keep cap and latch UVs.
            if (getIconName().startsWith("minecraft:entity/chest/") && (imageWidth == 64 || imageWidth == 128)) {
                System.arraycopy(pixels[0], 14 * width, pixels[0], 48 * width, 4 * width);
                System.arraycopy(pixels[0], 33 * width, pixels[0], 52 * width, 10 * width);
                mergedSides = true;
            } else if (getIconName().startsWith("minecraft:entity/shulker/") && imageWidth == 64) {
                // The lid and base have complementary cutouts in their four overlapping rows.
                int[] data = pixels[0];
                System.arraycopy(data, 48 * width, data, 60 * width, 4 * width);
                for (int i = 0; i < 12 * width; i++) {
                    int lid = data[16 * width + i];
                    data[48 * width + i] = (lid >>> 24) != 0 ? lid : data[36 * width + i];
                }
                mergedSides = true;
            }
        }
        framesTextureData.clear();
        framesTextureData.add(pixels);
    }

    boolean hasMergedSides() {
        return mergedSides;
    }

    float u(float value) {
        return getMinU() + value * (getMaxU() - getMinU()) * imageWidth / width;
    }

    float v(float value) {
        return getMinV() + value * (getMaxV() - getMinV()) * imageHeight / height;
    }
}
