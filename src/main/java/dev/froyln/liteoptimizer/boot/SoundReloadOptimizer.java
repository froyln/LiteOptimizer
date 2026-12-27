package dev.froyln.liteoptimizer.boot;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;

import net.minecraft.client.audio.Sound;
import net.minecraft.client.audio.SoundList;
import net.minecraft.client.audio.SoundListSerializer;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import org.apache.commons.io.IOUtils;

import dev.froyln.liteoptimizer.config.Config;

/**
 * RRLS-style sound-reload optimizer: fingerprints active {@code sounds.json} files and whether
 * the sound files they reference are available. An unchanged fingerprint lets a running sound
 * engine skip reload.
 */
public final class SoundReloadOptimizer {
    private static final Gson GSON = new GsonBuilder()
            .registerTypeAdapter(SoundList.class, new SoundListSerializer()).create();
    private static final TypeToken<Map<String, SoundList>> SOUND_LISTS = new TypeToken<Map<String, SoundList>>() {};
    private static final ThreadLocal<Boolean> MANUAL_RELOAD = new ThreadLocal<>();
    private static final ThreadLocal<ResourceAcquisition> ACTIVE_ACQUISITION = new ThreadLocal<>();
    private static byte[] lastSoundsFingerprint;
    private static byte[] pendingSoundsFingerprint;

    private SoundReloadOptimizer() {
    }

    /**
     * Returns {@code true} if the definitions and their referenced files' availability match the
     * previous reload, the sound engine is already running, and the reload wasn't requested with F3+T.
     */
    public static boolean shouldSkipReload(IResourceManager resourceManager, boolean soundSystemLoaded) {
        if (MANUAL_RELOAD.get() == Boolean.TRUE) {
            // The unprobed reload can change what vanilla has registered; don't reuse the old snapshot.
            invalidate();
            return false;
        }
        byte[] fp = computeFingerprint(resourceManager);
        if (fp == null) {
            invalidate();
            return false;
        }
        if (soundSystemLoaded && lastSoundsFingerprint != null && MessageDigest.isEqual(fp, lastSoundsFingerprint)) {
            pendingSoundsFingerprint = null;
            Config.LOG.info("[LiteOptimizer] boot/fast_resource_reload: sound definitions and availability unchanged; skipping OpenAL restart");
            return true;
        }
        // Vanilla SoundHandler clears its registry immediately upon entering reload. Clear the old
        // committed fingerprint now and only promote the new one after onResourceManagerReload returns.
        lastSoundsFingerprint = null;
        pendingSoundsFingerprint = fp;
        return false;
    }

    public static void markReloadSucceeded() {
        if (pendingSoundsFingerprint != null) {
            lastSoundsFingerprint = pendingSoundsFingerprint;
            pendingSoundsFingerprint = null;
        }
    }

    public static void invalidate() {
        lastSoundsFingerprint = null;
        pendingSoundsFingerprint = null;
    }

    /** Scope the F3+T override to the synchronous refresh, including nested calls and exceptions. */
    public static void runManualReload(net.minecraft.client.Minecraft minecraft) {
        runManualReload(minecraft::refreshResources);
    }

    public static void runManualReload(Runnable refresh) {
        if (MANUAL_RELOAD.get() == Boolean.TRUE) {
            refresh.run();
            return;
        }
        MANUAL_RELOAD.set(Boolean.TRUE);
        try {
            refresh.run();
        } finally {
            MANUAL_RELOAD.remove();
        }
    }

    /** Only join the exact lookup forwarded by SimpleReloadableResourceManager. */
    public static ResourceAcquisition activeAcquisition(ResourceLocation requested) {
        ResourceAcquisition acquisition = ACTIVE_ACQUISITION.get();
        return acquisition != null && acquisition.requested == requested ? acquisition : null;
    }

    public static final class ResourceAcquisition {
        private final ResourceLocation requested;
        private final List<InputStream> opened = new ArrayList<>();

        private ResourceAcquisition(ResourceLocation requested) {
            this.requested = requested;
        }

        public InputStream record(InputStream stream) {
            opened.add(stream);
            return stream;
        }
    }

    @FunctionalInterface
    private interface ResourceLookup<T> {
        T get(ResourceLocation requested) throws IOException;
    }

    private static <T> T acquire(ResourceLocation requested, ResourceLookup<T> lookup) throws IOException {
        ResourceAcquisition previous = ACTIVE_ACQUISITION.get();
        ResourceAcquisition acquisition = new ResourceAcquisition(requested);
        ACTIVE_ACQUISITION.set(acquisition);
        boolean returned = false;
        try {
            T result = lookup.get(requested);
            returned = true;
            return result;
        } finally {
            if (previous == null) {
                ACTIVE_ACQUISITION.remove();
            } else {
                ACTIVE_ACQUISITION.set(previous);
            }
            // A returned IResource owns its streams. On failure there is no resource to close.
            if (!returned) {
                for (InputStream stream : acquisition.opened) {
                    IOUtils.closeQuietly(stream);
                }
            }
        }
    }

    private static byte[] computeFingerprint(IResourceManager resourceManager) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            List<String> domains = new ArrayList<String>(resourceManager.getResourceDomains());
            Collections.sort(domains);
            Set<ResourceLocation> soundFiles = new LinkedHashSet<>();
            for (String domain : domains) {
                md.update(domain.getBytes(StandardCharsets.UTF_8));
                md.update((byte) 0);
                List<IResource> resources;
                try {
                    resources = acquire(new ResourceLocation(domain, "sounds.json"), resourceManager::getAllResources);
                } catch (FileNotFoundException ignored) {
                    continue;
                }
                try {
                    for (IResource res : resources) {
                        String packName = res.getResourcePackName();
                        if (packName != null) {
                            md.update(packName.getBytes(StandardCharsets.UTF_8));
                        }
                        md.update((byte) 1);
                        // Read and hash the same bytes while using vanilla's sound definitions.
                        // The IResource below owns both the data stream and its optional metadata.
                        InputStreamReader reader = new InputStreamReader(
                                new DigestInputStream(res.getInputStream(), md), StandardCharsets.UTF_8);
                        Map<String, SoundList> lists;
                        try {
                            lists = GSON.fromJson(reader, SOUND_LISTS.getType());
                        } catch (RuntimeException malformedOrUnreadable) {
                            // Gson wraps reader I/O errors, and vanilla's serializer can fail validation.
                            return null;
                        }
                        if (lists == null) {
                            return null;
                        }
                        for (SoundList list : lists.values()) {
                            if (list == null) {
                                return null;
                            }
                            for (Sound sound : list.getSounds()) {
                                if (sound.getType() == Sound.Type.FILE) {
                                    soundFiles.add(sound.getSoundAsOggLocation());
                                }
                            }
                        }
                        md.update((byte) 2);
                    }
                } finally {
                    for (IResource res : resources) {
                        IOUtils.closeQuietly(res);
                    }
                }
            }
            for (ResourceLocation file : soundFiles) {
                updateSoundSource(md, resourceManager, file);
            }
            return md.digest();
        } catch (IOException | NoSuchAlgorithmException e) {
            return null;
        }
    }

    private static void updateSoundSource(MessageDigest md, IResourceManager resourceManager, ResourceLocation file) throws IOException {
        IResource resource = null;
        try {
            resource = acquire(file, resourceManager::getResource);
            // Vanilla validates the resource stream without reading or decoding the OGG.
            resource.getInputStream();
            // Audio-only packs can override a file without changing sounds.json or availability.
            String pack = resource.getResourcePackName();
            if (pack == null) throw new IOException("Unknown sound resource pack");
            byte[] name = pack.getBytes(StandardCharsets.UTF_8);
            md.update((byte) 1);
            md.update((byte) (name.length >>> 24));
            md.update((byte) (name.length >>> 16));
            md.update((byte) (name.length >>> 8));
            md.update((byte) name.length);
            md.update(name);
        } catch (FileNotFoundException ignored) {
            md.update((byte) 0);
        } finally {
            IOUtils.closeQuietly(resource);
        }
    }
}
