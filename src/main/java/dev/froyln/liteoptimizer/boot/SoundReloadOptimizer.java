package dev.froyln.liteoptimizer.boot;

import java.io.FileNotFoundException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import org.apache.commons.io.IOUtils;

import dev.froyln.liteoptimizer.config.Config;

/**
 * RRLS-style sound-reload optimizer: computes a fast SHA-256 fingerprint of all active
 * {@code sounds.json} files across all resource domains. On subsequent resource reloads (e.g.
 * texture-pack switches or {@code F3+T}), if the fingerprint is unchanged and the sound engine is
 * already running, tearing down and restarting OpenAL is skipped completely.
 */
public final class SoundReloadOptimizer {
    private static byte[] lastSoundsFingerprint;

    private SoundReloadOptimizer() {
    }

    /**
     * Returns {@code true} if the active {@code sounds.json} files are identical to the previously
     * loaded set and OpenAL is already initialized (so reloading SoundSystem would be redundant).
     */
    public static boolean shouldSkipReload(IResourceManager resourceManager, boolean soundSystemLoaded) {
        byte[] fp = computeFingerprint(resourceManager);
        if (fp == null) {
            lastSoundsFingerprint = null;
            return false;
        }
        if (soundSystemLoaded && lastSoundsFingerprint != null && MessageDigest.isEqual(fp, lastSoundsFingerprint)) {
            Config.LOG.info("[LiteOptimizer] boot/fast_resource_reload: sounds.json unchanged; skipping OpenAL restart");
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
            byte[] buf = new byte[4096];
            for (int i = 0; i < domains.size(); i++) {
                String domain = domains.get(i);
                md.update(domain.getBytes("UTF-8"));
                md.update((byte) 0);
                List<IResource> resources;
                try {
                    resources = resourceManager.getAllResources(new ResourceLocation(domain, "sounds.json"));
                } catch (FileNotFoundException ignored) {
                    continue;
                }
                for (int j = 0; j < resources.size(); j++) {
                    IResource res = resources.get(j);
                    InputStream in = null;
                    try {
                        String packName = res.getResourcePackName();
                        if (packName != null) {
                            md.update(packName.getBytes("UTF-8"));
                        }
                        md.update((byte) 1);
                        in = res.getInputStream();
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            md.update(buf, 0, n);
                        }
                        md.update((byte) 2);
                    } finally {
                        IOUtils.closeQuietly(in);
                        IOUtils.closeQuietly(res);
                    }
                }
            }
            return md.digest();
        } catch (Throwable t) {
            return null;
        }
    }
}
