package dev.froyln.liteoptimizer.boot;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.DigestInputStream;
import java.security.MessageDigest;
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
    private static byte[] lastSoundsFingerprint;

    private SoundReloadOptimizer() {
    }

    /**
     * Returns {@code true} if the definitions and their referenced files' availability match the
     * previous reload and the sound engine is already running.
     */
    public static boolean shouldSkipReload(IResourceManager resourceManager, boolean soundSystemLoaded) {
        byte[] fp = computeFingerprint(resourceManager);
        if (fp == null) {
            lastSoundsFingerprint = null;
            return false;
        }
        if (soundSystemLoaded && lastSoundsFingerprint != null && MessageDigest.isEqual(fp, lastSoundsFingerprint)) {
            Config.LOG.info("[LiteOptimizer] boot/fast_resource_reload: sound definitions and availability unchanged; skipping OpenAL restart");
            return true;
        }
        lastSoundsFingerprint = fp;
        return false;
    }

    public static void invalidate() {
        lastSoundsFingerprint = null;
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
                    resources = resourceManager.getAllResources(new ResourceLocation(domain, "sounds.json"));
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
                        InputStream in = res.getInputStream();
                        try {
                            // Read and hash the same bytes while using vanilla's sound definitions.
                            Map<String, SoundList> lists = GSON.fromJson(new InputStreamReader(
                                    new DigestInputStream(in, md), StandardCharsets.UTF_8), SOUND_LISTS.getType());
                            for (SoundList list : lists.values()) {
                                for (Sound sound : list.getSounds()) {
                                    if (sound.getType() == Sound.Type.FILE) {
                                        soundFiles.add(sound.getSoundAsOggLocation());
                                    }
                                }
                            }
                        } finally {
                            IOUtils.closeQuietly(in);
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
                md.update((byte) (isAvailable(resourceManager, file) ? 1 : 0));
            }
            return md.digest();
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isAvailable(IResourceManager resourceManager, ResourceLocation file) throws IOException {
        IResource resource = null;
        try {
            resource = resourceManager.getResource(file);
            // Vanilla validates the resource stream without reading or decoding the OGG.
            resource.getInputStream();
            return true;
        } catch (FileNotFoundException ignored) {
            return false;
        } finally {
            IOUtils.closeQuietly(resource);
        }
    }
}
