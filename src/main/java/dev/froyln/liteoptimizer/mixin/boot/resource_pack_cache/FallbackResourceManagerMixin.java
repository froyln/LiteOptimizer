package dev.froyln.liteoptimizer.mixin.boot.resource_pack_cache;

import java.io.FileNotFoundException;

import net.minecraft.client.resources.FallbackResourceManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import dev.froyln.liteoptimizer.boot.FastFileNotFoundException;

/** Avoids expensive stack-trace capture for expected missing-resource probes during boot. */
@Mixin(FallbackResourceManager.class)
public abstract class FallbackResourceManagerMixin {
    @Redirect(
        method = {"getResource", "getAllResources"},
        at = @At(value = "NEW", target = "java/io/FileNotFoundException")
    )
    private FileNotFoundException liteoptimizer$fastFileNotFound(String message) {
        return new FastFileNotFoundException(message);
    }
}
