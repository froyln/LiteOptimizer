package dev.froyln.liteoptimizer.mixin.boot.resource_pack_cache;

import java.io.IOException;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import net.minecraft.client.resources.FileResourcePack;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Caches zip entry names per open {@link FileResourcePack} so {@code hasResourceName} is a
 * lock-free O(1) hash lookup instead of synchronized native {@code ZipFile.getEntry} calls across
 * every resource pack during boot and model/texture reloads.
 */
@Mixin(FileResourcePack.class)
public abstract class FileResourcePackMixin {
    private volatile Set<String> liteoptimizer$entries;

    @Shadow
    private ZipFile getResourcePackZipFile() throws IOException {
        throw new AssertionError();
    }

    private Set<String> liteoptimizer$getEntries() throws IOException {
        Set<String> cached = this.liteoptimizer$entries;
        if (cached != null) {
            return cached;
        }
        synchronized (this) {
            cached = this.liteoptimizer$entries;
            if (cached != null) {
                return cached;
            }
            ZipFile zip = this.getResourcePackZipFile();
            Set<String> names = new HashSet<String>(Math.max(16, (int) (zip.size() / 0.75f) + 1));
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                names.add(entries.nextElement().getName());
            }
            this.liteoptimizer$entries = names;
            return names;
        }
    }

    @Inject(method = "hasResourceName", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastHasResourceName(String name, CallbackInfoReturnable<Boolean> cir) {
        try {
            cir.setReturnValue(this.liteoptimizer$getEntries().contains(name));
        } catch (IOException e) {
            cir.setReturnValue(Boolean.FALSE);
        }
    }

    @Shadow private ZipFile resourcePackZipFile;

    /**
     * @author LiteOptimizer
     * @reason Keep the ZIP handle and its entry cache in sync with concurrent cache construction.
     */
    @Overwrite
    public void close() throws IOException {
        synchronized (this) {
            ZipFile zip = this.resourcePackZipFile;
            this.resourcePackZipFile = null;
            this.liteoptimizer$entries = null;
            if (zip != null) {
                zip.close();
            }
        }
    }
}
