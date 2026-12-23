package dev.froyln.liteoptimizer.boot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.client.util.SearchTreeManager;

import dev.froyln.liteoptimizer.config.Config;

/**
 * Defers eager model, render, and search reloads until LiteLoader has registered mod resource packs.
 *
 * <p>Sound retains vanilla eager registration and reload. LiteLoader temporarily removes the
 * sound listener before its late-init callbacks, so relying on the startup refresh would leave
 * those callbacks without the initial sound state. LiteLoader's later uninhibit reload is unchanged.
 */
public final class BootReloadDeferrer {
    private static boolean deferring;
    private static final List<IResourceManagerReloadListener> DEFERRED = new ArrayList<IResourceManagerReloadListener>();
    private static final Set<IResourceManagerReloadListener> RELOADED = Collections.newSetFromMap(
        new IdentityHashMap<IResourceManagerReloadListener, Boolean>()
    );

    private BootReloadDeferrer() {
    }

    public static void beginInit() {
        DEFERRED.clear();
        RELOADED.clear();
        deferring = true;
    }

    public static boolean shouldDefer(IResourceManagerReloadListener listener) {
        if (!deferring || listener == null) {
            return false;
        }
        if (listener instanceof ModelManager
            || listener instanceof RenderItem
            || listener instanceof BlockRendererDispatcher
            || listener instanceof RenderGlobal
            || listener instanceof SearchTreeManager) {
            DEFERRED.add(listener);
            return true;
        }
        return false;
    }

    public static void markReloaded(IResourceManagerReloadListener listener) {
        for (int i = 0; i < DEFERRED.size(); i++) {
            if (DEFERRED.get(i) == listener) {
                RELOADED.add(listener);
                return;
            }
        }
    }

    /** Called at {@code Minecraft.init()} RETURN before LiteLoader's {@code onStartupComplete()}. */
    public static void beforeStartupComplete() {
        deferring = false;
    }

    /**
     * Called at {@code Minecraft.init()} RETURN after LiteLoader's {@code onStartupComplete()}.
     * Any deferred listener that was not already reloaded by LiteLoader is reloaded now.
     */
    public static void endInit(IResourceManager resourceManager) {
        deferring = false;
        try {
            int flushed = 0;
            for (int i = 0; i < DEFERRED.size(); i++) {
                IResourceManagerReloadListener listener = DEFERRED.get(i);
                if (!RELOADED.contains(listener)) {
                    listener.onResourceManagerReload(resourceManager);
                    flushed++;
                }
            }
            if (!DEFERRED.isEmpty()) {
                Config.LOG.info("[LiteOptimizer] boot/defer_initial_reload: skipped {} redundant initial reloads (fallback flushed: {})",
                    DEFERRED.size() - flushed, flushed);
            }
        } finally {
            DEFERRED.clear();
            RELOADED.clear();
        }
    }
}
