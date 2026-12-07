package dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;

import net.minecraft.client.resources.FallbackResourceManager;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.SoundReloadOptimizer;
import dev.froyln.liteoptimizer.boot.SoundReloadOptimizer.ResourceAcquisition;

/** Track data and metadata until the sound fingerprint lookup actually returns its resources. */
@Mixin(FallbackResourceManager.class)
public abstract class FallbackResourceManagerSoundIoMixin {
    @Shadow
    protected abstract InputStream getInputStream(ResourceLocation location, IResourcePack pack) throws IOException;

    @Redirect(
        method = {
            "getAllResources(Lnet/minecraft/util/ResourceLocation;)Ljava/util/List;",
            "getResource(Lnet/minecraft/util/ResourceLocation;)Lnet/minecraft/client/resources/IResource;"
        },
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/resources/FallbackResourceManager;getInputStream(Lnet/minecraft/util/ResourceLocation;Lnet/minecraft/client/resources/IResourcePack;)Ljava/io/InputStream;"),
        require = 4, allow = 4
    )
    private InputStream liteoptimizer$trackSoundStream(FallbackResourceManager manager, ResourceLocation location,
            IResourcePack pack, ResourceLocation requested) throws IOException {
        ResourceAcquisition acquisition = SoundReloadOptimizer.activeAcquisition(requested);
        if (acquisition == null) {
            return this.getInputStream(location, pack);
        }
        try {
            return acquisition.record(this.getInputStream(location, pack));
        } catch (FileNotFoundException e) {
            // A pack claimed this entry exists; a failure to open it isn't normal absence.
            throw new IOException("Failed to open sound fingerprint resource " + location, e);
        }
    }
}
