package dev.froyln.liteoptimizer.boot;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;

import javax.annotation.Nullable;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;

import org.apache.commons.io.IOUtils;

import dev.froyln.liteoptimizer.config.Config;

/**
 * Single-open, bounded parallel texture preloader for {@code TextureMap.loadTextureAtlas}.
 *
 * <p>Vanilla opens every sprite PNG three times ({@code PngSizeInfo}, animation metadata check,
 * then {@code loadSpriteFrames}) and decodes + mipmaps single-threaded. This preloader decodes
 * every plain {@link TextureAtlasSprite} once on {@link BootScheduler#getBootPool()} (bounded,
 * low-priority workers so CPU stays smooth), then lets vanilla's main-thread loop run in exact
 * original iteration order for {@code Stitcher.addSprite} and GL upload.
 */
public final class TexturePreloader {
    /** Hands the already-decoded {@link BufferedImage} to vanilla {@code TextureAtlasSprite.loadSpriteFrames}. */
    public static final ThreadLocal<BufferedImage> PENDING_IMAGE = new ThreadLocal<BufferedImage>();

    /** No-op placeholder returned to vanilla's metadata probe loop for preloaded sprites. */
    public static final IResource EMPTY_RESOURCE = new IResource() {
        private final ResourceLocation stub = new ResourceLocation("liteoptimizer", "preloaded");

        @Override
        public ResourceLocation getResourceLocation() {
            return stub;
        }

        @Override
        public InputStream getInputStream() {
            return null;
        }

        @Override
        public boolean hasMetadata() {
            return false;
        }

        @Nullable
        @Override
        public <T extends IMetadataSection> T getMetadata(String sectionName) {
            return null;
        }

        @Override
        public String getResourcePackName() {
            return "liteoptimizer";
        }

        @Override
        public void close() {
        }
    };

    private static final Object METADATA_LOCK = new Object();
    private static final ThreadLocal<Batch> ACTIVE = new ThreadLocal<Batch>();

    private TexturePreloader() {
    }

    public static void beginPreload(
        final IResourceManager resourceManager,
        Map<String, TextureAtlasSprite> registeredSprites,
        final String basePath,
        final int mipmapLevels
    ) {
        final Batch batch = new Batch(mipmapLevels);
        ACTIVE.set(batch);

        if (registeredSprites == null || registeredSprites.isEmpty()) {
            return;
        }

        final List<SpriteTask> tasks = new ArrayList<SpriteTask>(registeredSprites.size());
        for (TextureAtlasSprite sprite : registeredSprites.values()) {
            if (sprite != null && sprite.getClass() == TextureAtlasSprite.class) {
                ResourceLocation loc = resolveLocation(basePath, sprite);
                tasks.add(new SpriteTask(sprite, loc));
            }
        }
        if (tasks.isEmpty()) {
            return;
        }

        long startNs = System.nanoTime();
        ThreadPoolExecutor pool = BootScheduler.getBootPool();
        final CountDownLatch latch = new CountDownLatch(tasks.size());

        for (int i = 0; i < tasks.size(); i++) {
            final SpriteTask task = tasks.get(i);
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        preloadOne(resourceManager, task, mipmapLevels, batch);
                    } finally {
                        latch.countDown();
                    }
                }
            });
        }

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

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        Config.LOG.info("[LiteOptimizer] boot/parallel_texture_load: preloaded {} sprites for '{}' in {} ms",
            batch.preloadedSprites.size(), basePath, elapsedMs);
    }

    private static void preloadOne(
        IResourceManager resourceManager,
        SpriteTask task,
        int mipmapLevels,
        Batch batch
    ) {
        IResource resource = null;
        try {
            resource = resourceManager.getResource(task.location);
            BufferedImage image = TextureUtil.readBufferedImage(resource.getInputStream());
            if (image == null) {
                throw new IOException("Unable to decode image " + task.location);
            }
            AnimationMetadataSection meta = null;
            if (resource.hasMetadata()) {
                synchronized (METADATA_LOCK) {
                    meta = (AnimationMetadataSection) resource.getMetadata("animation");
                }
            }
            int width = image.getWidth();
            int height = image.getHeight();
            if (meta != null) {
                height = width;
            } else if (height != width) {
                throw new RuntimeException("broken aspect ratio and not an animation");
            }
            task.sprite.clearFramesTextureData();
            task.sprite.setIconWidth(width);
            task.sprite.setIconHeight(height);
            PENDING_IMAGE.set(image);
            try {
                if (resource.hasMetadata()) {
                    synchronized (METADATA_LOCK) {
                        task.sprite.loadSpriteFrames(resource, mipmapLevels + 1);
                    }
                } else {
                    task.sprite.loadSpriteFrames(resource, mipmapLevels + 1);
                }
            } finally {
                PENDING_IMAGE.remove();
            }
            task.sprite.generateMipmaps(mipmapLevels);
            batch.outcomesByLocation.put(task.location, Outcome.SUCCESS);
            batch.preloadedSprites.put(task.sprite, Boolean.TRUE);
        } catch (IOException e) {
            task.sprite.clearFramesTextureData();
            batch.outcomesByLocation.put(task.location, new Outcome(e, null));
        } catch (RuntimeException e) {
            task.sprite.clearFramesTextureData();
            batch.outcomesByLocation.put(task.location, new Outcome(null, e));
        } catch (Throwable t) {
            // Unexpected error: leave un-preloaded so vanilla's main-thread path handles/reports it.
            task.sprite.clearFramesTextureData();
        } finally {
            IOUtils.closeQuietly(resource);
        }
    }

    public static IResource interceptGetResource(IResourceManager manager, ResourceLocation location) throws IOException {
        Batch batch = ACTIVE.get();
        if (batch != null) {
            Outcome outcome = batch.outcomesByLocation.get(location);
            if (outcome != null) {
                if (outcome.ioError != null) {
                    throw outcome.ioError;
                }
                if (outcome.runtimeError != null) {
                    throw outcome.runtimeError;
                }
                return EMPTY_RESOURCE;
            }
        }
        return manager.getResource(location);
    }

    public static boolean isPreloadedSprite(TextureAtlasSprite sprite) {
        Batch batch = ACTIVE.get();
        return batch != null && batch.preloadedSprites.containsKey(sprite);
    }

    /**
     * Returns true if {@code sprite} was already decoded & mipmapped during preload (re-mipmapping
     * first if {@code TextureMap} lowered {@code mipmapLevels} after inspecting sprite sizes).
     */
    public static boolean consumePreloadedSprite(TextureAtlasSprite sprite, int finalMipmapLevels) {
        Batch batch = ACTIVE.get();
        if (batch == null || batch.preloadedSprites.remove(sprite) == null) {
            return false;
        }
        if (finalMipmapLevels != batch.initialMipmapLevels) {
            sprite.generateMipmaps(finalMipmapLevels);
        }
        return true;
    }

    public static void endPreload() {
        ACTIVE.remove();
    }

    private static ResourceLocation resolveLocation(String basePath, TextureAtlasSprite sprite) {
        ResourceLocation res = new ResourceLocation(sprite.getIconName());
        return new ResourceLocation(res.getNamespace(), String.format("%s/%s%s", basePath, res.getPath(), ".png"));
    }

    private static final class SpriteTask {
        final TextureAtlasSprite sprite;
        final ResourceLocation location;

        SpriteTask(TextureAtlasSprite sprite, ResourceLocation location) {
            this.sprite = sprite;
            this.location = location;
        }
    }

    private static final class Outcome {
        static final Outcome SUCCESS = new Outcome(null, null);
        final IOException ioError;
        final RuntimeException runtimeError;

        Outcome(IOException ioError, RuntimeException runtimeError) {
            this.ioError = ioError;
            this.runtimeError = runtimeError;
        }
    }

    private static final class Batch {
        final int initialMipmapLevels;
        final ConcurrentHashMap<ResourceLocation, Outcome> outcomesByLocation = new ConcurrentHashMap<ResourceLocation, Outcome>();
        final ConcurrentHashMap<TextureAtlasSprite, Boolean> preloadedSprites = new ConcurrentHashMap<TextureAtlasSprite, Boolean>();

        Batch(int initialMipmapLevels) {
            this.initialMipmapLevels = initialMipmapLevels;
        }
    }
}
