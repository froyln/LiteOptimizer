package dev.froyln.liteoptimizer.boot;

import dev.froyln.liteoptimizer.config.Config;
import net.minecraft.client.Minecraft;

/** Reloads translations in place of the full resource refresh at the language-list call site. */
public final class FastLanguageReload {
    private FastLanguageReload() {
    }

    public static void reloadTranslations(Minecraft mc) {
        long startNs = System.nanoTime();
        mc.getLanguageManager().onResourceManagerReload(mc.getResourceManager());
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        Config.LOG.info("[LiteOptimizer] boot/fast_language_reload: switched language in {} ms (skipped full resource reload)", elapsedMs);
    }
}
