#!/usr/bin/env python3
"""Java 8 atlas-hook regression fixture; does not launch Minecraft or transform Mixins."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'src/main/java'
MOD = 'dev.froyln.liteoptimizer'
TEX = 'net.minecraft.client.renderer.texture'
RES = 'net.minecraft.client.resources'
MIX = 'org.spongepowered.asm.mixin'
PKG = MOD + '.mixin.boot.parallel_texture_load'
STUBS = {
    'javax.annotation.Nullable': 'public @interface Nullable {}',
    f'{MIX}.Mixin': 'public @interface Mixin { Class<?>[] value(); }',
    f'{MIX}.Shadow': 'public @interface Shadow {}',
    f'{MIX}.Final': 'public @interface Final {}',
    f'{MIX}.injection.At': '''import java.lang.annotation.*;
        @Retention(RetentionPolicy.RUNTIME) public @interface At {
            String value(); String target() default ""; int ordinal() default -1;
        }''',
    f'{MIX}.injection.Inject': '''import java.lang.annotation.*;
        @Retention(RetentionPolicy.RUNTIME) public @interface Inject {
            String method(); At at(); boolean cancellable() default false;
        }''',
    f'{MIX}.injection.Redirect': '''import java.lang.annotation.*;
        @Retention(RetentionPolicy.RUNTIME) public @interface Redirect {
            String method(); At at(); int require() default -1;
        }''',
    f'{MIX}.injection.callback.CallbackInfo': 'public class CallbackInfo {}',
    f'{MIX}.injection.callback.CallbackInfoReturnable': '''
        public class CallbackInfoReturnable<T> extends CallbackInfo {
            private T value;
            public void setReturnValue(T value) { this.value = value; }
            public T getReturnValue() { return value; }
        }''',
    'org.apache.commons.io.IOUtils': '''import java.io.*;
        public class IOUtils {
            public static void closeQuietly(Closeable c) {
                if (c != null) try { c.close(); } catch (IOException ignored) {}
            }
        }''',
    f'{MOD}.config.Option': 'public enum Option { RESOURCE_PACK_CACHE }',
    f'{MOD}.config.Config': '''public class Config {
        public static final Config LOG = new Config();
        public static volatile boolean resourcePackCache = true;
        public static boolean isActive(Option option) { return option == Option.RESOURCE_PACK_CACHE && resourcePackCache; }
        public void info(String ignored, Object... args) {}
        public void warn(String ignored, Object... args) {}
    }''',
    f'{MOD}.boot.BootScheduler': '''import java.util.concurrent.*;
        public class BootScheduler {
            public static volatile ThreadPoolExecutor POOL = (ThreadPoolExecutor)
                Executors.newFixedThreadPool(2, task -> {
                    Thread t = new Thread(task, "test-boot-worker"); t.setDaemon(true); return t;
                });
            public static ThreadPoolExecutor getBootPool() { return POOL; }
        }''',
    'net.minecraft.util.ResourceLocation': '''public class ResourceLocation {
        private final String namespace, path;
        public ResourceLocation(String name) {
            String[] parts = name.split(":", 2);
            namespace = parts.length == 2 ? parts[0] : "minecraft";
            path = parts[parts.length - 1];
        }
        public ResourceLocation(String ns, String path) { this(ns + ":" + path); }
        public String getNamespace() { return namespace; }
        public String getPath() { return path; }
        public String toString() { return namespace + ":" + path; }
        public int hashCode() { return toString().hashCode(); }
        public boolean equals(Object o) {
            return o instanceof ResourceLocation && toString().equals(o.toString());
        }
    }''',
    f'{RES}.data.IMetadataSection': 'public interface IMetadataSection {}',
    f'{RES}.data.AnimationMetadataSection': '''
        public class AnimationMetadataSection implements IMetadataSection {}''',
    f'{RES}.IResource': '''import java.io.*;
        import net.minecraft.util.ResourceLocation;
        import net.minecraft.client.resources.data.IMetadataSection;
        public interface IResource extends Closeable {
            ResourceLocation getResourceLocation(); InputStream getInputStream();
            boolean hasMetadata(); String getResourcePackName();
            <T extends IMetadataSection> T getMetadata(String name);
        }''',
    f'{RES}.IResourceManager': '''import java.io.IOException;
        import net.minecraft.util.ResourceLocation;
        public interface IResourceManager { IResource getResource(ResourceLocation loc) throws IOException; }''',
    f'{TEX}.TextureUtil': '''import java.io.*; import java.awt.image.BufferedImage;
        import javax.imageio.ImageIO;
        public class TextureUtil {
            public static BufferedImage readBufferedImage(InputStream stream) throws IOException {
                try (InputStream in = stream) { return ImageIO.read(in); }
            }
        }''',
    f'{TEX}.PngSizeInfo': '''import java.io.*; import net.minecraft.client.resources.IResource;
        public class PngSizeInfo {
            public final int pngWidth, pngHeight;
            public PngSizeInfo(InputStream stream) throws IOException {
                try (DataInputStream in = new DataInputStream(stream)) {
                    if (in.readLong() != 0x89504e470d0a1a0aL || in.readInt() != 13
                        || in.readInt() != 0x49484452) throw new IOException("invalid PNG header");
                    pngWidth = in.readInt(); pngHeight = in.readInt();
                }
            }
            public static PngSizeInfo makeFromResource(IResource res) throws IOException {
                try (IResource r = res) { return new PngSizeInfo(r.getInputStream()); }
            }
        }''',
    f'{TEX}.TextureAtlasSprite': '''import java.io.*; import java.awt.image.BufferedImage;
        import java.util.*;
        import net.minecraft.client.resources.*;
        import net.minecraft.client.resources.data.*;
        public class TextureAtlasSprite {
            private final String name;
            private int width, height;
            public int frameCounter, tickCounter;
            public AnimationMetadataSection animationMetadata;
            public final List<int[][]> frames = new ArrayList<>();
            public final List<Integer> mipCalls = new ArrayList<>();
            public final List<String> mipThreads = new ArrayList<>();
            public int frameLoads;
            public TextureAtlasSprite(String name) { this.name = name; }
            public String getIconName() { return name; }
            public int getIconWidth() { return width; }
            public int getIconHeight() { return height; }
            public void setIconWidth(int width) { this.width = width; }
            public void setIconHeight(int height) { this.height = height; }
            public int getFrameCount() { return frames.size(); }
            public int[][] getFrameTextureData(int frame) { return frames.get(frame); }
            public void setFramesTextureData(List<int[][]> data) { frames.clear(); frames.addAll(data); }
            public void clearFramesTextureData() { frames.clear(); }
            public void loadSprite(PngSizeInfo size, boolean animated) throws IOException {
                animationMetadata = null; frameCounter = tickCounter = 0; frames.clear();
                width = size.pngWidth; height = animated ? width : size.pngHeight;
                if (width != height) throw new RuntimeException("broken aspect ratio and not an animation");
            }
            public void loadSpriteFrames(IResource r, int levels) throws IOException {
                frameLoads++;
                BufferedImage img = AtlasCheck.decode(r.getInputStream());
                AnimationMetadataSection meta = r.getMetadata("animation");
                if (meta != null) animationMetadata = meta;
                for (int y = 0; y < img.getHeight(); y += height) {
                    int[][] frame = new int[levels][];
                    frame[0] = img.getRGB(0, y, width, height, null, 0, width);
                    frames.add(frame);
                }
            }
            public void generateMipmaps(int levels) {
                mipCalls.add(levels); mipThreads.add(Thread.currentThread().getName());
                if (width >> levels == 0) throw new ArithmeticException("width >> mip level is zero");
                for (int[][] frame : frames) {
                    // Vanilla TextureUtil reads through frame[levels] and also uses the input
                    // array length in its alpha probe, so the shape must match vanilla exactly.
                    if (frame.length != levels + 1) {
                        throw new AssertionError("mipmap input has " + frame.length + " slots; expected " + (levels + 1));
                    }
                }
            }
        }''',
    f'{TEX}.TextureMap': '''import net.minecraft.client.resources.IResourceManager;
        public class TextureMap {
            private final Runnable atlas;
            public TextureMap(Runnable atlas) { this.atlas = atlas; }
            public void loadTextureAtlas(IResourceManager resources) { atlas.run(); }
        }''',
}

HARNESS = r'''
import java.awt.image.BufferedImage;
import java.io.*;
import java.lang.reflect.*;
import java.util.*;
import javax.imageio.ImageIO;
import net.minecraft.client.resources.*;
import net.minecraft.client.resources.data.*;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.*;
import dev.froyln.liteoptimizer.mixin.boot.parallel_texture_load.*;

public class AtlasCheck {
    private static final String GET = "IResourceManager;getResource(";
    private static final Object NO_HOOK = new Object();
    private static final TextureAtlasSpriteMixin IMAGE = new TextureAtlasSpriteMixin() {};
    private static final RuntimeException ABORT = new RuntimeException("abort after sprite sizing");
    private static final int PIXEL = 0xff647892;

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static Object invoke(Object mixin, String targetMethod, String point, String target, Object... args) {
        Method match = null;
        for (Method method : mixin.getClass().getSuperclass().getDeclaredMethods()) {
            Inject inject = method.getAnnotation(Inject.class);
            Redirect redirect = method.getAnnotation(Redirect.class);
            if (inject == null && redirect == null) continue;
            At at = inject == null ? redirect.at() : inject.at();
            String selector = inject == null ? redirect.method() : inject.method();
            if (!selector.split("\\(")[0].equals(targetMethod) || !at.value().equals(point)
                || !at.target().contains(target)) continue;
            check(match == null, "ambiguous fixture hook for " + targetMethod + " " + target);
            match = method;
        }
        if (match == null) return NO_HOOK;
        try {
            match.setAccessible(true);
            return match.invoke(mixin, args);
        } catch (InvocationTargetException e) {
            return AtlasCheck.<RuntimeException>rethrow(e.getCause());
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @SuppressWarnings("unchecked")
    static <E extends Throwable> Object rethrow(Throwable e) throws E { throw (E) e; }

    public static BufferedImage decode(InputStream stream) throws IOException {
        Object result = invoke(IMAGE, "loadSpriteFrames", "INVOKE", "TextureUtil;readBufferedImage(", stream);
        check(result != NO_HOOK, "predecoded image hook missing");
        return (BufferedImage) result;
    }

    static ResourceLocation png(TextureAtlasSprite sprite) {
        ResourceLocation name = new ResourceLocation(sprite.getIconName());
        return new ResourceLocation(name.getNamespace(), "textures/" + name.getPath() + ".png");
    }

    static final class Pack implements IResourceManager {
        byte[] bytes;
        final Map<ResourceLocation, byte[]> overrides = new HashMap<>();
        AnimationMetadataSection metadata;
        int opens, closes;
        final List<String> openThreads = new ArrayList<>();
        Pack(int size, boolean animated) throws IOException { set(size, animated); }
        void set(int size, boolean animated) throws IOException {
            metadata = animated ? new AnimationMetadataSection() : null;
            bytes = pngBytes(size, animated);
        }
        static byte[] pngBytes(int size, boolean animated) throws IOException {
            BufferedImage image = new BufferedImage(size, animated ? size * 2 : size, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, PIXEL);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ImageIO.write(image, "png", out);
            return out.toByteArray();
        }
        public IResource getResource(ResourceLocation loc) {
            synchronized (this) {
                opens++;
                openThreads.add(Thread.currentThread().getName());
            }
            return new IResource() {
                private final InputStream input = new ByteArrayInputStream(overrides.getOrDefault(loc, bytes));
                private final AnimationMetadataSection meta = metadata;
                public ResourceLocation getResourceLocation() { return loc; }
                public InputStream getInputStream() { return input; }
                public boolean hasMetadata() { return meta != null; }
                @SuppressWarnings("unchecked")
                public <T extends IMetadataSection> T getMetadata(String name) {
                    check(name.equals("animation"), "wrong metadata section");
                    return (T) meta;
                }
                public String getResourcePackName() { return "fixture pack"; }
                public void close() throws IOException { closes++; input.close(); }
            };
        }
    }

    static final class Atlas {
        final TextureMapMixin hooks = new TextureMapMixin() {};
        final List<TextureAtlasSprite> stitched = new ArrayList<>();
        final Pack pack;
        Map<String, TextureAtlasSprite> registered = new LinkedHashMap<>();
        Atlas(Pack pack, TextureAtlasSprite... sprites) {
            this.pack = pack;
            for (TextureAtlasSprite sprite : sprites) registered.put("registration-" + registered.size(), sprite);
            shadow("mapRegisteredSprites", registered);
            shadow("basePath", "textures");
        }
        void shadow(String name, Object value) {
            try {
                Field field = TextureMapMixin.class.getDeclaredField(name);
                field.setAccessible(true); field.set(hooks, value);
            } catch (NoSuchFieldException e) {
                // Only the old generateMipmaps HEAD hook shadows the mip count.
                if (!name.equals("mipmapLevels")) throw new AssertionError(e);
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        }
        IResource resource(String method, ResourceLocation loc) throws IOException {
            Object result = invoke(hooks, method, "INVOKE", GET, pack, loc);
            return result == NO_HOOK ? pack.getResource(loc) : (IResource) result;
        }
        void load(int requested, boolean abort) {
            shadow("mipmapLevels", requested);
            TextureMap target = new TextureMap(() -> atlas(requested, abort));
            if (invoke(hooks, "loadSprites", "INVOKE", "TextureMap;loadTextureAtlas(", target, pack) == NO_HOOK) {
                target.loadTextureAtlas(pack);
            }
        }
        void atlas(int requested, boolean abort) {
            invoke(hooks, "loadTextureAtlas", "INVOKE", "List;clear()V", pack, new CallbackInfo());
            int levels = requested;
            List<TextureAtlasSprite> accepted = new ArrayList<>();
            for (TextureAtlasSprite sprite : registered.values()) {
                try {
                    ResourceLocation loc = png(sprite);
                    IResource sizeResource = resource("loadTextureAtlas", loc);
                    Object probe = invoke(hooks, "loadTextureAtlas", "INVOKE", "PngSizeInfo;makeFromResource(", sizeResource);
                    PngSizeInfo size = probe == NO_HOOK ? PngSizeInfo.makeFromResource(sizeResource) : (PngSizeInfo) probe;
                    try (IResource meta = resource("loadTextureAtlas", loc)) {
                        boolean animated = meta.getMetadata("animation") != null;
                        if (invoke(hooks, "loadTextureAtlas", "INVOKE", "TextureAtlasSprite;loadSprite(",
                                   sprite, size, animated) == NO_HOOK) sprite.loadSprite(size, animated);
                    }
                    levels = Math.min(levels, Integer.numberOfTrailingZeros(sprite.getIconWidth() | sprite.getIconHeight()));
                    accepted.add(sprite);
                } catch (IOException | RuntimeException ignored) {
                    // Vanilla logs and skips sprites whose size/metadata probes fail.
                }
            }
            if (abort) throw ABORT;
            shadow("mipmapLevels", levels);
            stitched.clear();
            for (TextureAtlasSprite sprite : accepted) if (mip(sprite, levels)) stitched.add(sprite);
            invoke(hooks, "loadTextureAtlas", "RETURN", "", pack, new CallbackInfo());
        }
        boolean mip(TextureAtlasSprite sprite, int levels) {
            CallbackInfoReturnable<Boolean> cir = new CallbackInfoReturnable<>();
            invoke(hooks, "generateMipmaps", "HEAD", "", pack, sprite, cir);
            if (cir.getReturnValue() != null) return cir.getReturnValue();
            try (IResource frames = resource("generateMipmaps", png(sprite))) {
                if (invoke(hooks, "generateMipmaps", "INVOKE", "TextureAtlasSprite;loadSpriteFrames(",
                           sprite, frames, levels + 1) == NO_HOOK) sprite.loadSpriteFrames(frames, levels + 1);
            } catch (IOException | RuntimeException ignored) { return false; }
            sprite.generateMipmaps(levels);
            return true;
        }
    }

    static void negotiated() throws IOException {
        for (int width : new int[] {8, 4, 2, 12}) {
            Pack pack = new Pack(width, false);
            TextureAtlasSprite small = new TextureAtlasSprite("small");
            Atlas atlas = new Atlas(pack, small);
            atlas.load(4, false);
            check(atlas.stitched.equals(Collections.singletonList(small)),
                  width + "x" + width + " did not stitch; mip calls " + small.mipCalls);
            int level = Integer.numberOfTrailingZeros(width);
            check(small.mipCalls.equals(Collections.singletonList(level)), width + " generated mipmaps " + small.mipCalls);
            check(small.mipThreads.equals(Collections.singletonList(Thread.currentThread().getName())),
                  width + " generated mipmaps before the atlas's main-thread pass");
            check(small.frames.get(0).length == level + 1, "wrong final mip chain length");
            check(pack.opens == 1 && pack.closes == 1 && small.frameLoads == 1, "small sprite did not use single-open preload");
        }
        Pack mixed = new Pack(16, false);
        TextureAtlasSprite large = new TextureAtlasSprite("large");
        TextureAtlasSprite small = new TextureAtlasSprite("small");
        mixed.overrides.put(png(small), Pack.pngBytes(8, false));
        Atlas atlas = new Atlas(mixed, large, small);
        atlas.load(4, false);
        check(atlas.stitched.equals(Arrays.asList(large, small)), "mixed sprites did not stitch in original order");
        check(large.mipCalls.equals(Collections.singletonList(3)) && small.mipCalls.equals(Collections.singletonList(3)),
              "both sprites must use the same globally negotiated mip count exactly once");
        check(mixed.opens == 2 && mixed.closes == 2, "mixed atlas lost single-open preload");
    }

    static void reset() throws IOException {
        Pack pack = new Pack(16, true);
        TextureAtlasSprite sprite = new TextureAtlasSprite("reused");
        Atlas atlas = new Atlas(pack, sprite);
        atlas.load(4, false);
        check(sprite.animationMetadata == pack.metadata && sprite.frames.size() == 2, "animation setup failed");
        sprite.frameCounter = 1; sprite.tickCounter = 3;
        pack.set(16, false);
        atlas.load(4, false);
        check(atlas.stitched.equals(Collections.singletonList(sprite)), "reused static sprite did not stitch");
        check(sprite.animationMetadata == null && sprite.frameCounter == 0 && sprite.tickCounter == 0,
              "stale animation metadata=" + (sprite.animationMetadata != null) + " counters=" + sprite.frameCounter + "/" + sprite.tickCounter);
        check(sprite.frames.size() == 1 && sprite.frames.get(0)[0][0] == PIXEL, "stale frame data");
        check(pack.opens == 2 && pack.closes == 2 && sprite.frameLoads == 2, "reuse lost single-open preload");
    }

    static void vanillaResourceAfter(Atlas atlas, TextureAtlasSprite sprite) throws IOException {
        int before = atlas.pack.opens;
        try (IResource r = atlas.resource("loadTextureAtlas", png(sprite))) {
            check("fixture pack".equals(r.getResourcePackName()) && atlas.pack.opens == before + 1,
                  "atlas scope retained a stale resource after exit");
        }
    }

    static void throwing() throws IOException {
        Pack pack = new Pack(16, false);
        TextureAtlasSprite sprite = new TextureAtlasSprite("aborted");
        Atlas atlas = new Atlas(pack, sprite);
        try { atlas.load(4, true); throw new AssertionError("atlas swallowed the abort"); }
        catch (RuntimeException e) { check(e == ABORT, "atlas changed the escaping exception"); }
        check(pack.opens == 1 && pack.closes == 1, "abort was not inside a populated preload scope");
        vanillaResourceAfter(atlas, sprite);
    }

    static void returning() throws IOException {
        TextureAtlasSprite sprite = new TextureAtlasSprite("returned");
        Atlas atlas = new Atlas(new Pack(16, false), sprite);
        atlas.load(4, false);
        check(atlas.stitched.equals(Collections.singletonList(sprite)), "normal atlas return did not stitch");
        vanillaResourceAfter(atlas, sprite);
    }

    static void collision() throws IOException {
        Pack pack = new Pack(16, true);
        TextureAtlasSprite plain = new TextureAtlasSprite("collision");
        TextureAtlasSprite custom = new TextureAtlasSprite("minecraft:collision") {};
        TextureAtlasSprite unique = new TextureAtlasSprite("unique");
        Atlas atlas = new Atlas(pack, plain, custom, unique);
        atlas.load(4, false);
        check(atlas.stitched.equals(Arrays.asList(plain, custom, unique)), "custom sprite sharing a PNG did not stitch in registration order");
        for (TextureAtlasSprite sprite : atlas.stitched) {
            check(sprite.animationMetadata == pack.metadata && sprite.frames.size() == 2, "collision changed animation metadata");
            check(sprite.frameLoads == 1 && sprite.mipCalls.equals(Collections.singletonList(4)), "collision loaded frames or mipmaps twice");
        }
        check(pack.opens == 7 && pack.closes == 7, "collision did not fall back for just the ambiguous sprites");
        check(Collections.frequency(pack.openThreads, "test-boot-worker") == 1, "unique sprite was not preloaded");
    }

    static void preserve() throws IOException {
        Pack pack = new Pack(16, true);
        TextureAtlasSprite sprite = new TextureAtlasSprite("animated");
        Atlas atlas = new Atlas(pack, sprite);
        atlas.load(4, false);
        check(atlas.stitched.equals(Collections.singletonList(sprite)), "animated sprite did not stitch");
        check(sprite.getIconWidth() == 16 && sprite.getIconHeight() == 16, "animated size was not normalized");
        check(sprite.animationMetadata == pack.metadata && sprite.frames.size() == 2, "metadata or frames lost");
        check(sprite.frames.get(0)[0][0] == PIXEL, "predecoded image pixels lost");
        check(pack.openThreads.equals(Collections.singletonList("test-boot-worker")), "animated PNG not opened once on the worker");
        check(pack.closes == 1 && sprite.frameLoads == 1, "resource leak or redundant frame read");
    }

    static void serializedOpenWhenCacheDisabled() throws IOException {
        dev.froyln.liteoptimizer.config.Config.resourcePackCache = false;
        try {
            byte[] png = Pack.pngBytes(16, false);
            java.util.concurrent.atomic.AtomicInteger active = new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger maxActive = new java.util.concurrent.atomic.AtomicInteger();
            IResourceManager slow = loc -> {
                int now = active.incrementAndGet();
                maxActive.accumulateAndGet(now, Math::max);
                try {
                    Thread.sleep(40L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    active.decrementAndGet();
                }
                return new IResource() {
                    private final InputStream in = new ByteArrayInputStream(png);
                    public ResourceLocation getResourceLocation() { return loc; }
                    public InputStream getInputStream() { return in; }
                    public boolean hasMetadata() { return false; }
                    public <T extends IMetadataSection> T getMetadata(String name) { return null; }
                    public String getResourcePackName() { return "slow pack"; }
                    public void close() throws IOException { in.close(); }
                };
            };
            Map<String, TextureAtlasSprite> sprites = new LinkedHashMap<>();
            for (int i = 0; i < 4; i++) {
                sprites.put("s" + i, new TextureAtlasSprite("s" + i));
            }
            try (dev.froyln.liteoptimizer.boot.TexturePreloader.Scope scope =
                    dev.froyln.liteoptimizer.boot.TexturePreloader.beginPreload(new Object(), slow, sprites, "textures")) {
                for (TextureAtlasSprite s : sprites.values()) {
                    check(dev.froyln.liteoptimizer.boot.TexturePreloader.isPreloadedSprite(null, s) || s.getIconWidth() == 16,
                        "sprite was not preloaded");
                }
            }
            check(maxActive.get() == 1, "expected serialized getResource when resource_pack_cache is disabled, got max concurrent=" + maxActive.get());
        } finally {
            dev.froyln.liteoptimizer.config.Config.resourcePackCache = true;
        }
    }

    static void partialWorkerRejection() throws IOException {
        byte[] png = Pack.pngBytes(16, false);
        java.util.concurrent.ThreadPoolExecutor previous = dev.froyln.liteoptimizer.boot.BootScheduler.POOL;
        java.util.concurrent.atomic.AtomicBoolean firstDone = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.ThreadPoolExecutor rejectingPool = new java.util.concurrent.ThreadPoolExecutor(
                1, 1, 0L, java.util.concurrent.TimeUnit.SECONDS, new java.util.concurrent.LinkedBlockingQueue<>()) {
            private int count;
            @Override
            public void execute(Runnable command) {
                if (count++ == 0) {
                    super.execute(() -> {
                        try {
                            Thread.sleep(60L);
                            command.run();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        } finally {
                            firstDone.set(true);
                        }
                    });
                } else {
                    throw new java.util.concurrent.RejectedExecutionException("synthetic rejection");
                }
            }
        };
        IResourceManager mgr = loc -> new IResource() {
            private final InputStream in = new ByteArrayInputStream(png);
            public ResourceLocation getResourceLocation() { return loc; }
            public InputStream getInputStream() { return in; }
            public boolean hasMetadata() { return false; }
            public <T extends IMetadataSection> T getMetadata(String name) { return null; }
            public String getResourcePackName() { return "partial pack"; }
            public void close() throws IOException { in.close(); }
        };
        Object atlas = new Object();
        TextureAtlasSprite s0 = new TextureAtlasSprite("p0");
        TextureAtlasSprite s1 = new TextureAtlasSprite("p1");
        Map<String, TextureAtlasSprite> sprites = new LinkedHashMap<>();
        sprites.put("p0", s0);
        sprites.put("p1", s1);
        dev.froyln.liteoptimizer.boot.BootScheduler.POOL = rejectingPool;
        try (dev.froyln.liteoptimizer.boot.TexturePreloader.Scope scope =
                dev.froyln.liteoptimizer.boot.TexturePreloader.beginPreload(atlas, mgr, sprites, "textures")) {
            check(firstDone.get(), "beginPreload returned before accepted worker finished");
            check(dev.froyln.liteoptimizer.boot.TexturePreloader.isPreloadedSprite(atlas, s0), "first sprite should be preloaded");
            check(!dev.froyln.liteoptimizer.boot.TexturePreloader.isPreloadedSprite(atlas, s1), "rejected sprite must fall back to vanilla");
        } finally {
            dev.froyln.liteoptimizer.boot.BootScheduler.POOL = previous;
            rejectingPool.shutdownNow();
        }
    }

    interface Case { void run() throws IOException; }
    public static void main(String[] args) {
        String[] names = {"negotiated mipmaps", "reused sprite reset", "exceptional scope exit",
                          "normal scope exit", "custom/plain collision", "animated single-open preload",
                          "serialized open without resource_pack_cache", "partial worker rejection"};
        Case[] tests = {AtlasCheck::negotiated, AtlasCheck::reset, AtlasCheck::throwing,
                        AtlasCheck::returning, AtlasCheck::collision, AtlasCheck::preserve,
                        AtlasCheck::serializedOpenWhenCacheDisabled, AtlasCheck::partialWorkerRejection};
        int failures = 0;
        for (int i = 0; i < tests.length; i++) {
            try { tests[i].run(); System.out.println("PASS " + names[i]); }
            catch (AssertionError | IOException | RuntimeException e) {
                failures++; System.err.println("FAIL " + names[i] + ": " + e);
            }
        }
        System.out.println((tests.length - failures) + "/" + tests.length + " atlas hook cases passed");
        if (failures != 0) System.exit(1);
    }
}
'''


def java8():
    candidates = [Path('/usr/lib/jvm/java-8-openjdk/bin')]
    if os.environ.get('JAVA_HOME'):
        candidates.insert(0, Path(os.environ['JAVA_HOME']) / 'bin')
    if shutil.which('javac'):
        candidates.append(Path(shutil.which('javac')).resolve().parent)
    for base in candidates:
        if (base / 'javac').is_file() and (base / 'java').is_file():
            version = subprocess.check_output([base / 'javac', '-version'], stderr=subprocess.STDOUT, text=True)
            if version.startswith('javac 1.8.'):
                return base
    raise SystemExit('A Java 8 JDK is required (set JAVA_HOME)')


def main():
    jdk = java8()
    sources = [SRC / (name.replace('.', '/') + '.java') for name in (
        MOD + '.boot.TexturePreloader', PKG + '.TextureMapMixin', PKG + '.TextureAtlasSpriteMixin')]
    with tempfile.TemporaryDirectory(prefix='texture-preloader-') as scratch:
        tmp = Path(scratch)
        for name, body in {**STUBS, TEX + '.AtlasCheck': HARNESS}.items():
            path = tmp / (name.replace('.', '/') + '.java')
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text('package ' + name.rsplit('.', 1)[0] + ';\n' + body, encoding='utf-8')
            sources.append(path)
        subprocess.run([jdk / 'javac', '-encoding', 'UTF-8', '-d', tmp, *sources], check=True)
        return subprocess.run([jdk / 'java', '-Djava.awt.headless=true', '-cp', tmp, TEX + '.AtlasCheck']).returncode


if __name__ == '__main__':
    raise SystemExit(main())
