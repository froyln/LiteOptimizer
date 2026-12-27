package dev.froyln.liteoptimizer.boot;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResource;
import net.minecraft.util.ResourceLocation;

/**
 * Caches {@code mcsounddomain:} {@link URL} instances and small {@code .ogg} sound payloads in
 * memory so repeated sound effects avoid {@code String.format}, {@code URLStreamHandler}
 * allocations, and repeated resource-pack ZIP/disk opens.
 */
public final class SoundPredecoder {
    public static final int MAX_URLS = 2048;
    public static final int MAX_CACHED_SOUNDS = 256;
    public static final int MAX_SINGLE_SOUND_BYTES = 256 * 1024;
    public static final int MAX_TOTAL_BYTES = 16 * 1024 * 1024;

    private static final ConcurrentHashMap<ResourceLocation, URL> URL_CACHE = new ConcurrentHashMap<ResourceLocation, URL>();
    private static final LinkedHashMap<ResourceLocation, byte[]> BYTE_CACHE =
        new LinkedHashMap<ResourceLocation, byte[]>(MAX_CACHED_SOUNDS, 0.75F, true);
    private static int cachedBytesTotal;

    private SoundPredecoder() {
    }

    public static URL getCachedSoundUrl(final ResourceLocation location) {
        if (location == null) {
            return null;
        }
        URL existing = URL_CACHE.get(location);
        if (existing != null) {
            return existing;
        }
        String spec = "mcsounddomain:" + location.getNamespace() + ":" + location.getPath();
        URLStreamHandler handler = new URLStreamHandler() {
            @Override
            protected URLConnection openConnection(URL u) {
                return new URLConnection(u) {
                    @Override
                    public void connect() {
                    }

                    @Override
                    public InputStream getInputStream() throws IOException {
                        byte[] cached = getCachedBytes(location);
                        if (cached != null) {
                            return new ByteArrayInputStream(cached);
                        }
                        IResource res = Minecraft.getMinecraft().getResourceManager().getResource(location);
                        try (InputStream raw = res.getInputStream()) {
                            byte[] loaded = readBytesBounded(raw, MAX_SINGLE_SOUND_BYTES + 1);
                            if (loaded.length <= MAX_SINGLE_SOUND_BYTES) {
                                putCachedBytes(location, loaded);
                                return new ByteArrayInputStream(loaded);
                            }
                        }
                        // Large sound (>256 KB): stream fresh without caching.
                        IResource fresh = Minecraft.getMinecraft().getResourceManager().getResource(location);
                        return fresh.getInputStream();
                    }
                };
            }
        };
        try {
            URL created = new URL(null, spec, handler);
            if (URL_CACHE.size() >= MAX_URLS) {
                URL_CACHE.clear();
            }
            URL prev = URL_CACHE.putIfAbsent(location, created);
            return prev != null ? prev : created;
        } catch (MalformedURLException e) {
            throw new Error("Failed to construct sound URL for " + location, e);
        }
    }

    public static byte[] getCachedBytes(ResourceLocation location) {
        synchronized (BYTE_CACHE) {
            return BYTE_CACHE.get(location);
        }
    }

    public static void putCachedBytes(ResourceLocation location, byte[] data) {
        if (data == null || data.length > MAX_SINGLE_SOUND_BYTES) {
            return;
        }
        synchronized (BYTE_CACHE) {
            byte[] prev = BYTE_CACHE.remove(location);
            if (prev != null) {
                cachedBytesTotal -= prev.length;
            }
            while ((BYTE_CACHE.size() >= MAX_CACHED_SOUNDS || cachedBytesTotal + data.length > MAX_TOTAL_BYTES)
                    && !BYTE_CACHE.isEmpty()) {
                Iterator<Map.Entry<ResourceLocation, byte[]>> it = BYTE_CACHE.entrySet().iterator();
                Map.Entry<ResourceLocation, byte[]> eldest = it.next();
                cachedBytesTotal -= eldest.getValue().length;
                it.remove();
            }
            BYTE_CACHE.put(location, data);
            cachedBytesTotal += data.length;
        }
    }

    public static int getCachedBytesTotalForTest() {
        synchronized (BYTE_CACHE) {
            return cachedBytesTotal;
        }
    }

    public static int getCachedSoundCountForTest() {
        synchronized (BYTE_CACHE) {
            return BYTE_CACHE.size();
        }
    }

    public static void clearCache() {
        URL_CACHE.clear();
        synchronized (BYTE_CACHE) {
            BYTE_CACHE.clear();
            cachedBytesTotal = 0;
        }
    }

    private static byte[] readBytesBounded(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
            total += n;
            if (total >= maxBytes) {
                break;
            }
        }
        return out.toByteArray();
    }
}
