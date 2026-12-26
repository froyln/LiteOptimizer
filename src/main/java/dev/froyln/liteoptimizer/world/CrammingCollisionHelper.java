package dev.froyln.liteoptimizer.world;

import com.google.common.base.Predicate;
import com.google.common.base.Predicates;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.scoreboard.Team;

/**
 * Cached, fused team-collision predicates for {@code world/cramming_predicate_cache}.
 *
 * Replaces vanilla's per-entity per-tick {@code Predicates.and(NOT_SPECTATING, new EntitySelectors$7(...))}
 * allocation with singleton predicates when an entity has no team and a single fused predicate
 * (without {@code Predicates.and} indirection) when an entity belongs to a team.
 */
public final class CrammingCollisionHelper {
    private static final Predicate<Entity> NO_TEAM_SERVER = new Predicate<Entity>() {
        @Override
        public boolean apply(Entity other) {
            if (other == null) {
                return false;
            }
            if (other instanceof EntityPlayer && ((EntityPlayer) other).isSpectator()) {
                return false;
            }
            if (!other.canBePushed()) {
                return false;
            }
            Team otherTeam = other.getTeam();
            if (otherTeam == null) {
                return true;
            }
            Team.CollisionRule otherRule = otherTeam.getCollisionRule();
            return otherRule != Team.CollisionRule.NEVER && otherRule != Team.CollisionRule.HIDE_FOR_OTHER_TEAMS;
        }
    };

    private static final Predicate<Entity> NO_TEAM_CLIENT = new Predicate<Entity>() {
        @Override
        public boolean apply(Entity other) {
            if (other == null) {
                return false;
            }
            if (other instanceof EntityPlayer && ((EntityPlayer) other).isSpectator()) {
                return false;
            }
            if (!other.canBePushed()) {
                return false;
            }
            if (!(other instanceof EntityPlayer) || !((EntityPlayer) other).isUser()) {
                return false;
            }
            Team otherTeam = other.getTeam();
            if (otherTeam == null) {
                return true;
            }
            Team.CollisionRule otherRule = otherTeam.getCollisionRule();
            return otherRule != Team.CollisionRule.NEVER && otherRule != Team.CollisionRule.HIDE_FOR_OTHER_TEAMS;
        }
    };

    private CrammingCollisionHelper() {
    }

    public static Predicate<Entity> getTeamCollisionPredicate(Entity entity) {
        if (entity == null || entity.world == null) {
            return null;
        }
        Team team = entity.getTeam();
        if (team == null) {
            return entity.world.isRemote ? NO_TEAM_CLIENT : NO_TEAM_SERVER;
        }
        Team.CollisionRule rule = team.getCollisionRule();
        if (rule == Team.CollisionRule.NEVER) {
            return Predicates.alwaysFalse();
        }
        return new TeamCollisionPredicate(entity.world.isRemote, team, rule);
    }

    public static boolean isAlwaysFalse(Predicate<?> predicate) {
        return predicate == Predicates.alwaysFalse();
    }

    public static final class TeamCollisionPredicate implements Predicate<Entity> {
        private final boolean isRemote;
        private final Team team;
        private final Team.CollisionRule rule;

        public TeamCollisionPredicate(boolean isRemote, Team team, Team.CollisionRule rule) {
            this.isRemote = isRemote;
            this.team = team;
            this.rule = rule;
        }

        @Override
        public boolean apply(Entity other) {
            if (other == null) {
                return false;
            }
            if (other instanceof EntityPlayer && ((EntityPlayer) other).isSpectator()) {
                return false;
            }
            if (!other.canBePushed()) {
                return false;
            }
            if (this.isRemote && (!(other instanceof EntityPlayer) || !((EntityPlayer) other).isUser())) {
                return false;
            }
            Team otherTeam = other.getTeam();
            Team.CollisionRule otherRule = otherTeam == null ? Team.CollisionRule.ALWAYS : otherTeam.getCollisionRule();
            if (otherRule == Team.CollisionRule.NEVER) {
                return false;
            }
            boolean sameTeam = this.team.isSameTeam(otherTeam);
            if ((this.rule == Team.CollisionRule.HIDE_FOR_OWN_TEAM || otherRule == Team.CollisionRule.HIDE_FOR_OWN_TEAM) && sameTeam) {
                return false;
            }
            if ((this.rule == Team.CollisionRule.HIDE_FOR_OTHER_TEAMS || otherRule == Team.CollisionRule.HIDE_FOR_OTHER_TEAMS) && !sameTeam) {
                return false;
            }
            return true;
        }
    }
}
