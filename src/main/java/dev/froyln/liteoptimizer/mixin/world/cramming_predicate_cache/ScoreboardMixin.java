package dev.froyln.liteoptimizer.mixin.world.cramming_predicate_cache;

import java.util.Map;

import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Catalog row world/cramming_predicate_cache: skip HashMap lookup when no teams exist.
 */
@Mixin(Scoreboard.class)
public abstract class ScoreboardMixin {
    @Shadow @Final private Map<String, ScorePlayerTeam> teamMemberships;

    @Inject(method = "getPlayersTeam", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastEmptyTeamLookup(String username, CallbackInfoReturnable<ScorePlayerTeam> cir) {
        if (this.teamMemberships.isEmpty()) {
            cir.setReturnValue(null);
        }
    }
}
