package dev.froyln.liteoptimizer.render;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.world.storage.MapData;

/**
 * Skips redundant 128x128 CPU conversion and GPU texture uploads in
 * {@code MapItemRenderer.updateMapTexture} when {@link MapData#colors} is unchanged.
 */
public final class MapTextureCache {
    private static final Map<MapData, byte[]> LAST_COLORS = new IdentityHashMap<MapData, byte[]>();

    private MapTextureCache() {
    }

    public static boolean hasColorsChanged(byte[] previous, byte[] current) {
        if (current == null) {
            return false;
        }
        return previous == null || previous.length != current.length || !Arrays.equals(previous, current);
    }

    public static boolean shouldSkipUpload(MapData mapData) {
        if (mapData == null || mapData.colors == null) {
            return false;
        }
        byte[] current = mapData.colors;
        byte[] prev = LAST_COLORS.get(mapData);
        if (!hasColorsChanged(prev, current)) {
            return true;
        }
        if (prev == null || prev.length != current.length) {
            prev = current.clone();
            LAST_COLORS.put(mapData, prev);
        } else {
            System.arraycopy(current, 0, prev, 0, current.length);
        }
        return false;
    }

    public static void clear() {
        LAST_COLORS.clear();
    }
}
