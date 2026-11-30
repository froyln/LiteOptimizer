package dev.froyln.liteoptimizer.boot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.util.SearchTreeManager;

import dev.froyln.liteoptimizer.mixin.boot.fast_language_reload.MinecraftSearchTreeAccessor;

/** Bridge outside {@code mixin/} for reloading {@link SearchTreeManager} after a fast language switch. */
public final class FastLanguageBridge {
    private FastLanguageBridge() {
    }

    public static void reloadSearchTrees(IResourceManager resourceManager) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc != null) {
            SearchTreeManager stm = ((MinecraftSearchTreeAccessor) (Object) mc).liteoptimizer$getSearchTreeManager();
            if (stm != null) {
                stm.onResourceManagerReload(resourceManager);
            }
        }
    }
}
