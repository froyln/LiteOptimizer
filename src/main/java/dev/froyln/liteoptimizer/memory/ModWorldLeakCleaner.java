package dev.froyln.liteoptimizer.memory;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

import com.mumfrey.liteloader.LiteMod;
import com.mumfrey.liteloader.core.LiteLoader;

import net.minecraft.entity.Entity;
import net.minecraft.world.World;

import dev.froyln.liteoptimizer.config.Config;

/**
 * Reflection-based cleanup for third-party LiteLoader mods that retain strong {@link World} /
 * {@link Entity} references after {@code Minecraft.loadWorld(null)} (disconnecting to the menu),
 * preventing the entire {@code WorldClient} and all loaded {@code Chunk}s from being collected.
 */
public final class ModWorldLeakCleaner {
    private static final String WORLDEDITCUI_CLASS = "com.mumfrey.worldeditcui.LiteModWorldEditCUI";
    private static final String VOXELMAP_MOD_CLASS = "com.mamiyaotaru.voxelmap.litemod.LiteModVoxelMap";
    private static final String VOXELMAP_MAP_INTERFACE = "com.mamiyaotaru.voxelmap.interfaces.i";

    private static boolean wecuiProbed;
    private static Object wecuiInstance;
    private static Field[] wecuiClearFields;

    private static boolean voxelMapProbed;
    private static Object voxelMapInstance;
    private static Field voxelMapMasterField;
    private static Field[] voxelMapMasterWorldFields;
    private static Field voxelMapMapField;
    private static Field[] voxelMapMapWorldFields;

    private ModWorldLeakCleaner() {
    }

    /** Clears WorldEditCUI's {@code lastWorld} and {@code lastPlayer} fields on world unload. */
    public static void clearWorldEditCui() {
        try {
            if (!wecuiProbed) {
                probeWorldEditCui();
            }
            if (wecuiInstance == null || wecuiClearFields == null) {
                return;
            }
            for (int i = 0; i < wecuiClearFields.length; i++) {
                wecuiClearFields[i].set(wecuiInstance, null);
            }
        } catch (Throwable t) {
            Config.LOG.debug("[LiteOptimizer] memory/worldeditcui_leak_fix: cleanup failed", t);
        }
    }

    /** Clears VoxelMap's retained {@link World} references on world unload. */
    public static void clearVoxelMap() {
        try {
            if (!voxelMapProbed) {
                probeVoxelMap();
            }
            if (voxelMapInstance == null || voxelMapMasterField == null) {
                return;
            }
            Object master = voxelMapMasterField.get(voxelMapInstance);
            if (master == null) {
                return;
            }
            if (voxelMapMasterWorldFields == null) {
                resolveVoxelMapMasterFields(master);
            }
            if (voxelMapMasterWorldFields != null) {
                for (int i = 0; i < voxelMapMasterWorldFields.length; i++) {
                    voxelMapMasterWorldFields[i].set(master, null);
                }
            }
            if (voxelMapMapField != null) {
                Object map = voxelMapMapField.get(master);
                if (map != null) {
                    if (voxelMapMapWorldFields == null) {
                        voxelMapMapWorldFields = findInstanceFieldsOfType(map.getClass(), World.class);
                    }
                    for (int i = 0; i < voxelMapMapWorldFields.length; i++) {
                        voxelMapMapWorldFields[i].set(map, null);
                    }
                }
            }
        } catch (Throwable t) {
            Config.LOG.debug("[LiteOptimizer] memory/voxelmap_leak_fix: cleanup failed", t);
        }
    }

    private static void probeWorldEditCui() {
        wecuiProbed = true;
        LiteLoader loader = LiteLoader.getInstance();
        if (loader == null) {
            return;
        }
        for (LiteMod mod : loader.getLoadedMods()) {
            if (mod != null && WORLDEDITCUI_CLASS.equals(mod.getClass().getName())) {
                wecuiInstance = mod;
                List<Field> fields = new ArrayList<Field>(2);
                for (Field f : mod.getClass().getDeclaredFields()) {
                    if (Modifier.isStatic(f.getModifiers())) {
                        continue;
                    }
                    Class<?> type = f.getType();
                    if (World.class.isAssignableFrom(type) || Entity.class.isAssignableFrom(type)) {
                        f.setAccessible(true);
                        fields.add(f);
                    }
                }
                wecuiClearFields = fields.toArray(new Field[fields.size()]);
                return;
            }
        }
    }

    private static void probeVoxelMap() {
        voxelMapProbed = true;
        LiteLoader loader = LiteLoader.getInstance();
        if (loader == null) {
            return;
        }
        for (LiteMod mod : loader.getLoadedMods()) {
            if (mod != null && VOXELMAP_MOD_CLASS.equals(mod.getClass().getName())) {
                voxelMapInstance = mod;
                for (Field f : mod.getClass().getDeclaredFields()) {
                    if (!Modifier.isStatic(f.getModifiers()) && "master".equals(f.getName())) {
                        f.setAccessible(true);
                        voxelMapMasterField = f;
                        break;
                    }
                }
                return;
            }
        }
    }

    private static void resolveVoxelMapMasterFields(Object master) {
        Class<?> cls = master.getClass();
        voxelMapMasterWorldFields = findInstanceFieldsOfType(cls, World.class);
        for (Field f : cls.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) && VOXELMAP_MAP_INTERFACE.equals(f.getType().getName())) {
                f.setAccessible(true);
                voxelMapMapField = f;
                break;
            }
        }
    }

    private static Field[] findInstanceFieldsOfType(Class<?> cls, Class<?> targetType) {
        List<Field> matched = new ArrayList<Field>(2);
        for (Class<?> cur = cls; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            for (Field f : cur.getDeclaredFields()) {
                if (!Modifier.isStatic(f.getModifiers()) && targetType.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    matched.add(f);
                }
            }
        }
        return matched.toArray(new Field[matched.size()]);
    }
}
