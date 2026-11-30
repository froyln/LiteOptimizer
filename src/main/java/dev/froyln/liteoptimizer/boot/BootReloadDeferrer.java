package dev.froyln.liteoptimizer.boot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import net.minecraft.client.audio.SoundHandler;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourceManagerReloadListener;
import net.minecraft.client.util.SearchTreeManager;

import dev.froyln.liteoptimizer.config.Config;

/**
 * Eliminates LiteLoader's redundant first resource reload during {@code Minecraft.init()}.
 *
 * <p>Vanilla {@code Minecraft.init()} eagerly calls {@code onResourceManagerReload} inside
 * {@code registerReloadListener} for {@link SoundHandler}, {@link ModelManager},
 * {@link RenderItem}, {@link BlockRendererDispatcher}, {@link RenderGlobal}, and
 * {@link SearchTreeManager}. Immediately afterwards, LiteLoader registers mod resource packs
 * (including its own internal pack) and triggers a full {@code refreshResources()} +
 * {@code SoundHandler} reload in {@code onStartupComplete()}, throwing away the entire first load.
 *
 * <p>This helper defers those 6 eager reloads during {@code Minecraft.init()}, lets LiteLoader's
 * {@code onStartupComplete()} perform the single reload with all mod resource packs active, and
 * flushes any deferred listener that wasn't invoked as a safety net right after startup completes.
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
        if (listener instanceof SoundHandler
            || listener instanceof ModelManager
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
        if (listener != null && !DEFERRED.isEmpty()) {
            RELOADED.add(listener);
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
        DEFERRED.clear();
        RELOADED.clear();
    }
}
