package dev.froyln.liteoptimizer.mixin.world.cramming_predicate_cache;

import com.google.common.base.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.scoreboard.Team;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.CrammingCollisionHelper;

/**
 * Catalog row world/cramming_predicate_cache: per-entity predicate cache and NEVER fast-exit.
 */
@Mixin(EntityLivingBase.class)
public abstract class EntityLivingBaseMixin {
    private Team liteoptimizer$lastTeam;
    private Team.CollisionRule liteoptimizer$lastRule;
    private boolean liteoptimizer$lastRemote;
    private Predicate<Entity> liteoptimizer$cachedPredicate;

    private Predicate<Entity> liteoptimizer$resolvePredicate() {
        Entity self = (Entity) (Object) this;
        if (self.world == null) {
            return null;
        }
        Team team = self.getTeam();
        boolean isRemote = self.world.isRemote;
        if (team == null) {
            return CrammingCollisionHelper.getTeamCollisionPredicate(self);
        }
        Team.CollisionRule rule = team.getCollisionRule();
        if (rule == Team.CollisionRule.NEVER) {
            return CrammingCollisionHelper.getTeamCollisionPredicate(self);
        }
        if (this.liteoptimizer$cachedPredicate == null
                || this.liteoptimizer$lastTeam != team
                || this.liteoptimizer$lastRule != rule
                || this.liteoptimizer$lastRemote != isRemote) {
            this.liteoptimizer$lastTeam = team;
            this.liteoptimizer$lastRule = rule;
            this.liteoptimizer$lastRemote = isRemote;
            this.liteoptimizer$cachedPredicate = CrammingCollisionHelper.getTeamCollisionPredicate(self);
        }
        return this.liteoptimizer$cachedPredicate;
    }

    @Inject(method = "collideWithNearbyEntities", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$skipNeverCollidingEntities(CallbackInfo ci) {
        if (CrammingCollisionHelper.isAlwaysFalse(this.liteoptimizer$resolvePredicate())) {
            ci.cancel();
        }
    }

    @Redirect(
        method = "collideWithNearbyEntities",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/util/EntitySelectors;getTeamCollisionPredicate(Lnet/minecraft/entity/Entity;)Lcom/google/common/base/Predicate;"
        )
    )
    private Predicate<Entity> liteoptimizer$reuseTeamCollisionPredicate(Entity entity) {
        Predicate<Entity> resolved = this.liteoptimizer$resolvePredicate();
        return resolved != null ? resolved : CrammingCollisionHelper.getTeamCollisionPredicate(entity);
    }
}
