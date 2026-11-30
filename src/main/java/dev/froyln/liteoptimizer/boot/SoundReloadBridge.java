package dev.froyln.liteoptimizer.boot;

import net.minecraft.client.audio.SoundManager;

import dev.froyln.liteoptimizer.mixin.boot.fast_resource_reload.SoundManagerAccessor;

/** Bridge outside {@code mixin/} for reading {@link SoundManagerAccessor}. */
public final class SoundReloadBridge {
    private SoundReloadBridge() {
    }

    public static boolean isSoundSystemLoaded(SoundManager manager) {
        return manager != null && ((SoundManagerAccessor) (Object) manager).liteoptimizer$isLoaded();
    }
}
