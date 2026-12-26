package dev.froyln.liteoptimizer.mixin.world.cramming_predicate_cache;

import com.google.common.base.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.util.EntitySelectors;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.CrammingCollisionHelper;

/**
 * Catalog row world/cramming_predicate_cache.
 */
@Mixin(EntitySelectors.class)
public abstract class EntitySelectorsMixin {
    @Inject(method = "getTeamCollisionPredicate", at = @At("HEAD"), cancellable = true)
    private static <T extends Entity> void liteoptimizer$cachedTeamCollisionPredicate(
            Entity entityIn,
            CallbackInfoReturnable<Predicate<T>> cir) {
        @SuppressWarnings("unchecked")
        Predicate<T> predicate = (Predicate<T>) CrammingCollisionHelper.getTeamCollisionPredicate(entityIn);
        if (predicate != null) {
            cir.setReturnValue(predicate);
        }
    }
}
