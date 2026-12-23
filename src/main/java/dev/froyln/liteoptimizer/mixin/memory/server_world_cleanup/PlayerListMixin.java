package dev.froyln.liteoptimizer.mixin.memory.server_world_cleanup;

import java.util.Map;
import java.util.UUID;

import net.minecraft.advancements.PlayerAdvancements;
import net.minecraft.server.management.PlayerList;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
public abstract class PlayerListMixin {
    @Shadow @Final private Map<UUID, PlayerAdvancements> advancements;

    @Inject(method = "removeAllPlayers", at = @At("RETURN"))
    private void liteoptimizer$disposeAdvancements(CallbackInfo ci) {
        // Shutdown can finish before the normal playerLoggedOut callback runs.
        for (PlayerAdvancements progress : this.advancements.values()) {
            progress.dispose();
        }
    }
}
