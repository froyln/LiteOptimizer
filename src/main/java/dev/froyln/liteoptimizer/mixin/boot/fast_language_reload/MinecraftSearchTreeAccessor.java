package dev.froyln.liteoptimizer.mixin.boot.fast_language_reload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.util.SearchTreeManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Exposes {@code Minecraft.searchTreeManager} to {@code FastLanguageBridge}. */
@Mixin(Minecraft.class)
public interface MinecraftSearchTreeAccessor {
    @Accessor("searchTreeManager")
    SearchTreeManager liteoptimizer$getSearchTreeManager();
}
