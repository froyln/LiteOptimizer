package dev.froyln.liteoptimizer.memory;

import java.util.HashMap;
import java.util.Map;

/** Only retain known keys. Arbitrary save and network strings never enter the table. */
public final class CommonNbtKeys {
    private static final Map<String, String> KEYS = new HashMap<>(64);

    static {
        for (String key : new String[] {
                "id", "x", "y", "z", "Count", "Damage", "Pos", "Motion", "Rotation",
                "Sections", "Blocks", "Data", "SkyLight", "BlockLight", "Y", "Level",
                "Entities", "TileEntities", "TileTicks", "Items", "Slot", "tag", "xPos", "zPos",
                "UUIDMost", "UUIDLeast", "OnGround", "Air", "Fire", "FallDistance", "Dimension"
        }) {
            KEYS.put(key, key);
        }
    }

    private CommonNbtKeys() {}

    public static String canonical(String key) {
        return KEYS.getOrDefault(key, key);
    }
}
