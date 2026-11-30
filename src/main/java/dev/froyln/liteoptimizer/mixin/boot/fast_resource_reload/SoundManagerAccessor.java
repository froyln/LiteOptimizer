package dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload;

import net.minecraft.client.audio.SoundManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes {@code SoundManager.loaded} to {@code SoundReloadBridge}. */
@Mixin(SoundManager.class)
public interface SoundManagerAccessor {
    @Accessor("loaded")
    boolean liteoptimizer$isLoaded();
}
