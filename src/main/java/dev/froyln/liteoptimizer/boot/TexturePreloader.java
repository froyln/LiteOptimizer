package dev.froyln.liteoptimizer.boot;

import java.awt.image.BufferedImage;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

import javax.annotation.Nullable;

import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.util.ResourceLocation;

import org.apache.commons.io.IOUtils;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;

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

    /** No-op placeholder for vanilla's size, metadata and frame reads of preloaded sprites. */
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
    private static final Object RESOURCE_OPEN_LOCK = new Object();
    private static final ThreadLocal<Batch> ACTIVE = new ThreadLocal<Batch>();

    private TexturePreloader() {
    }

    public static Scope beginPreload(
        Object atlas,
        final IResourceManager resourceManager,
        Map<String, TextureAtlasSprite> registeredSprites,
        String basePath
    ) {
        final Batch batch = new Batch(atlas, resourceManager);
        preload(resourceManager, registeredSprites, basePath, batch);
        Scope scope = new Scope(ACTIVE.get());
        ACTIVE.set(batch);
        return scope;
    }

    private static void preload(
        final IResourceManager resourceManager,
        Map<String, TextureAtlasSprite> registeredSprites,
        String basePath,
        final Batch batch
    ) {
        if (registeredSprites == null || registeredSprites.isEmpty()) {
            return;
        }

        final List<SpriteTask> tasks = new ArrayList<SpriteTask>(registeredSprites.size());
        Set<ResourceLocation> seen = new HashSet<ResourceLocation>();
        Set<ResourceLocation> ambiguous = new HashSet<ResourceLocation>();
        for (TextureAtlasSprite sprite : registeredSprites.values()) {
            if (sprite == null) {
                continue;
            }
            ResourceLocation loc = resolveLocation(basePath, sprite);
            if (!seen.add(loc)) {
                ambiguous.add(loc);
            }
            if (sprite.getClass() == TextureAtlasSprite.class) {
                tasks.add(new SpriteTask(sprite, loc));
            }
        }
        // Resource redirects only know the PNG location, not the current sprite. Leave every
        // sprite at an ambiguous location to vanilla, including aliases of plain sprites.
        tasks.removeIf(task -> ambiguous.contains(task.location));
        if (tasks.isEmpty()) {
            return;
        }

        long startNs = System.nanoTime();
        final boolean serializeOpen = !Config.isActive(Option.RESOURCE_PACK_CACHE);
        ThreadPoolExecutor pool = BootScheduler.getBootPool();
        final CountDownLatch latch = new CountDownLatch(tasks.size());
        int uncounted = tasks.size();
        try {
            for (int i = 0; i < tasks.size(); i++) {
                final SpriteTask task = tasks.get(i);
                pool.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            preloadOne(resourceManager, task, batch, serializeOpen);
                        } finally {
                            latch.countDown();
                        }
                    }
                });
                uncounted--;
            }
        } catch (RejectedExecutionException | OutOfMemoryError submitFailure) {
            Config.LOG.warn(
                "[LiteOptimizer] boot/parallel_texture_load worker submission failed ({} sprites falling back to vanilla): {}",
                uncounted, submitFailure.toString()
            );
        } finally {
            while (uncounted > 0) {
                uncounted--;
                latch.countDown();
            }
            awaitUninterruptibly(latch);
        }

        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        Config.LOG.info("[LiteOptimizer] boot/parallel_texture_load: preloaded {} sprites for '{}' in {} ms",
            batch.preloadedSprites.size(), basePath, elapsedMs);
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

    private static void preloadOne(IResourceManager resourceManager, SpriteTask task, Batch batch, boolean serializeOpen) {
        IResource resource = null;
        try {
            if (serializeOpen) {
                synchronized (RESOURCE_OPEN_LOCK) {
                    resource = resourceManager.getResource(task.location);
                }
            } else {
                resource = resourceManager.getResource(task.location);
            }
            PngSizeInfo size;
            BufferedImage image;
            try (BufferedInputStream stream = new BufferedInputStream(resource.getInputStream())) {
                // PngSizeInfo closes its stream after the signature, IHDR prefix and dimensions.
                // Give it a copy of just that prefix so decoding still uses the same resource.
                byte[] prefix = new byte[24];
                stream.mark(prefix.length);
                new DataInputStream(stream).readFully(prefix);
                stream.reset();
                size = new PngSizeInfo(new ByteArrayInputStream(prefix));
                image = TextureUtil.readBufferedImage(stream);
            }
            if (image == null) {
                throw new IOException("Unable to decode image " + task.location);
            }
            boolean hasMetadata = resource.hasMetadata();
            AnimationMetadataSection meta = null;
            if (hasMetadata) {
                synchronized (METADATA_LOCK) {
                    meta = resource.getMetadata("animation");
                }
            }
            // Use vanilla's loadSprite reset, including animation metadata and both counters.
            task.sprite.loadSprite(size, meta != null);
            PENDING_IMAGE.set(image);
            try {
                // Decode base frames only. The atlas will generate the negotiated mip chain.
                if (hasMetadata) {
                    synchronized (METADATA_LOCK) {
                        task.sprite.loadSpriteFrames(resource, 1);
                    }
                } else {
                    task.sprite.loadSpriteFrames(resource, 1);
                }
            } finally {
                PENDING_IMAGE.remove();
            }
            batch.preloadedSprites.add(task.sprite);
            batch.preloadedLocations.add(task.location);
        } catch (Throwable t) {
            // Leave failures to vanilla, in the same size/metadata or frame phase as usual.
            task.sprite.clearFramesTextureData();
        } finally {
            IOUtils.closeQuietly(resource);
        }
    }

    public static IResource interceptGetResource(Object atlas, IResourceManager manager, ResourceLocation location) throws IOException {
        Batch batch = ACTIVE.get();
        if (batch != null && batch.atlas == atlas && batch.resourceManager == manager && batch.preloadedLocations.contains(location)) {
            return EMPTY_RESOURCE;
        }
        return manager.getResource(location);
    }

    public static boolean isPreloadedSprite(Object atlas, TextureAtlasSprite sprite) {
        Batch batch = ACTIVE.get();
        return batch != null && batch.atlas == atlas && batch.preloadedSprites.contains(sprite);
    }

    public static void preparePreloadedFrames(TextureAtlasSprite sprite, int frameLevels) {
        if (frameLevels == 1) {
            return;
        }
        // TextureUtil reads each slot up to the requested mip level. Match the shape vanilla
        // loadSpriteFrames would have produced with the final count, retaining sparse frames.
        int frameCount = sprite.getFrameCount();
        List<int[][]> frames = new ArrayList<int[][]>(frameCount);
        for (int index = 0; index < frameCount; index++) {
            int[][] frame = sprite.getFrameTextureData(index);
            frames.add(frame == null ? null : Arrays.copyOf(frame, frameLevels));
        }
        sprite.setFramesTextureData(frames);
    }

    public static final class Scope implements AutoCloseable {
        private final Batch previous;

        private Scope(Batch previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
        }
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

    private static final class Batch {
        final Object atlas;
        final IResourceManager resourceManager;
        final Set<ResourceLocation> preloadedLocations = ConcurrentHashMap.newKeySet();
        final Set<TextureAtlasSprite> preloadedSprites = ConcurrentHashMap.newKeySet();

        Batch(Object atlas, IResourceManager resourceManager) {
            this.atlas = atlas;
            this.resourceManager = resourceManager;
        }
    }
}
