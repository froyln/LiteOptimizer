package dev.froyln.liteoptimizer.boot;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

import com.google.common.collect.MapMaker;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import org.apache.commons.io.IOUtils;

import dev.froyln.liteoptimizer.config.Config;

/**
 * Generates stitched texture atlas mipmap chains in parallel on {@link BootScheduler#getBootPool()}
 * after {@code Stitcher.doStitch()} finalizes {@code mipmapLevels}, keeping OpenGL uploads and
 * error/crash reporting on the main thread in vanilla order.
 */
public final class ParallelMipmapGenerator {
    private static final Map<Object, Set<TextureAtlasSprite>> COMPLETED =
        Collections.synchronizedMap(new WeakHashMap<Object, Set<TextureAtlasSprite>>());

    private ParallelMipmapGenerator() {
    }

    public static void clear(Object atlas) {
        if (atlas != null) {
            COMPLETED.remove(atlas);
        }
    }

    public static boolean consumeCompleted(Object atlas, TextureAtlasSprite sprite) {
        Set<TextureAtlasSprite> set = COMPLETED.get(atlas);
        return set != null && set.remove(sprite);
    }

    public static void generateParallel(
        Object atlas,
        IResourceManager resourceManager,
        List<TextureAtlasSprite> slots,
        TextureAtlasSprite missingImage,
        final int mipmapLevels,
        String basePath
    ) {
        COMPLETED.remove(atlas);
        if (mipmapLevels <= 0 || slots == null || slots.size() <= 1) {
            return;
        }

        // A mod can register the same sprite instance under several keys. Keep all its
        // slots on vanilla's sequential path, including the initial frame load.
        Map<TextureAtlasSprite, Boolean> unique = new IdentityHashMap<>(slots.size());
        for (TextureAtlasSprite sprite : slots) {
            if (unique.put(sprite, Boolean.TRUE) != null) unique.put(sprite, Boolean.FALSE);
        }
        List<Task> tasks = new ArrayList<Task>(slots.size());
        for (int i = 0; i < slots.size(); i++) {
            TextureAtlasSprite sprite = slots.get(i);
            if (sprite == null || sprite == missingImage || !unique.get(sprite)) {
                continue;
            }
            if (TexturePreloader.isPreloadedSprite(atlas, sprite)) {
                tasks.add(new Task(sprite, true));
            } else if (sprite.getClass() == TextureAtlasSprite.class && resourceManager != null) {
                if (loadBaseFramesOnMainThread(resourceManager, basePath, sprite, mipmapLevels + 1)) {
                    tasks.add(new Task(sprite, false));
                }
            }
        }
        if (tasks.isEmpty()) {
            return;
        }

        long startNs = System.nanoTime();
        ThreadPoolExecutor pool = BootScheduler.getBootPool();
        // A failed upload can skip the atlas RETURN hook. Keep only sprites still owned by the stitcher.
        final Set<TextureAtlasSprite> done = Collections.newSetFromMap(
                new MapMaker().weakKeys().<TextureAtlasSprite, Boolean>makeMap());
        final CountDownLatch latch = new CountDownLatch(tasks.size());
        int submitted = 0;
        int uncounted = tasks.size();
        try {
            for (int i = 0; i < tasks.size(); i++) {
                final Task task = tasks.get(i);
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            if (task.needsPrepareFrames) {
                                TexturePreloader.preparePreloadedFrames(task.sprite, mipmapLevels + 1);
                            }
                            task.sprite.generateMipmaps(mipmapLevels);
                            done.add(task.sprite);
                        } catch (Throwable t) {
                            if (!task.needsPrepareFrames) {
                                task.sprite.clearFramesTextureData();
                            }
                            // Leave uncompleted so vanilla generateMipmaps runs on the main thread
                            // and produces the exact vanilla CrashReport / ReportedException.
                        } finally {
                            latch.countDown();
                        }
                    }
                });
                submitted = i + 1;
                uncounted--;
            }
        } catch (RejectedExecutionException | OutOfMemoryError submitFailure) {
            Config.LOG.warn(
                "[LiteOptimizer] boot/parallel_mipmaps worker submission failed ({} sprites falling back to vanilla): {}",
                uncounted, submitFailure.toString()
            );
        } finally {
            for (int i = submitted; i < tasks.size(); i++) {
                Task task = tasks.get(i);
                if (!task.needsPrepareFrames) {
                    task.sprite.clearFramesTextureData();
                }
            }
            while (uncounted > 0) {
                uncounted--;
                latch.countDown();
            }
            awaitUninterruptibly(latch);
        }

        if (!done.isEmpty()) {
            COMPLETED.put(atlas, done);
        }
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        Config.LOG.info("[LiteOptimizer] boot/parallel_mipmaps: generated mipmaps for {} sprites in '{}' in {} ms",
            done.size(), basePath, elapsedMs);
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean loadBaseFramesOnMainThread(
        IResourceManager resourceManager,
        String basePath,
        TextureAtlasSprite sprite,
        int frameLevels
    ) {
        ResourceLocation location = resolveLocation(basePath, sprite);
        IResource resource = null;
        try {
            resource = resourceManager.getResource(location);
            sprite.loadSpriteFrames(resource, frameLevels);
            return true;
        } catch (RuntimeException e) {
            sprite.clearFramesTextureData();
            return false;
        } catch (IOException e) {
            sprite.clearFramesTextureData();
            return false;
        } finally {
            IOUtils.closeQuietly(resource);
        }
    }

    private static ResourceLocation resolveLocation(String basePath, TextureAtlasSprite sprite) {
        ResourceLocation res = new ResourceLocation(sprite.getIconName());
        return new ResourceLocation(res.getNamespace(), String.format("%s/%s%s", basePath, res.getPath(), ".png"));
    }

    private static final class Task {
        final TextureAtlasSprite sprite;
        final boolean needsPrepareFrames;

        Task(TextureAtlasSprite sprite, boolean needsPrepareFrames) {
            this.sprite = sprite;
            this.needsPrepareFrames = needsPrepareFrames;
        }
    }
}
