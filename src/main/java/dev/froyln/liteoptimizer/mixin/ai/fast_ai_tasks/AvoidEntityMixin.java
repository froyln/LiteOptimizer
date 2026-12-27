package dev.froyln.liteoptimizer.mixin.ai.fast_ai_tasks;

import com.google.common.base.Predicate;
import com.google.common.base.Predicates;
import net.minecraft.entity.ai.EntityAIAvoidEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(EntityAIAvoidEntity.class)
public abstract class AvoidEntityMixin {
    private Predicate<?>[] liteoptimizer$parts;
    private Predicate<?> liteoptimizer$combined;

    // Visibility and custom selectors still run on every candidate.
    @Redirect(method = "shouldExecute", at = @At(value = "INVOKE",
            target = "Lcom/google/common/base/Predicates;and([Lcom/google/common/base/Predicate;)Lcom/google/common/base/Predicate;",
            remap = false))
    private <T> Predicate<?> liteoptimizer$reuseSelectors(Predicate<? super T>[] parts) {
        Predicate<?>[] previous = liteoptimizer$parts;
        if (previous != null && parts.length == 3 && previous.length == 3
                && parts[0] == previous[0] && parts[1] == previous[1] && parts[2] == previous[2]) {
            return liteoptimizer$combined;
        }
        Predicate<T> combined = Predicates.and(parts);
        liteoptimizer$parts = parts;
        liteoptimizer$combined = combined;
        return combined;
    }
}
