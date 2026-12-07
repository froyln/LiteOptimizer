package dev.froyln.liteoptimizer.mixin.memory.entity_data_manager;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReferenceArray;

import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.EntityDataManager;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Catalog row memory/entity_data_manager (audit A3; FoamFix fasterEntityDataManager, Lithium
 * entity.data_tracker).
 *
 * Every entity flag read ({@code isSneaking}, {@code isInvisible}, item-entity {@code getItem}, …)
 * goes through {@code getEntry}: a ReentrantReadWriteLock acquire/release around a
 * {@code HashMap<Integer, …>} lookup with a boxed key. Mirror registered entries by parameter ID
 * so hits can return the very same DataEntry without the lock. Misses and negative IDs still use
 * vanilla's locked map lookup and exception handling. Dirty tracking and packet handling are unchanged.
 *
 * Registration updates the mirror under the vanilla write lock, serializing writers. The volatile
 * reference publishes a fully populated array on growth; atomic slot access publishes subsequent
 * registrations that fit without changing the array reference.
 */
@Mixin(EntityDataManager.class)
public abstract class EntityDataManagerMixin {
    @Shadow @Final private Map<Integer, EntityDataManager.DataEntry<?>> entries;

    @Unique private volatile AtomicReferenceArray<EntityDataManager.DataEntry<?>> liteoptimizer$byId =
            new AtomicReferenceArray<>(0);

    @Inject(method = "setEntry", at = @At(value = "INVOKE",
            target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;",
            shift = At.Shift.AFTER), require = 1)
    private <T> void liteoptimizer$mirror(DataParameter<T> key, T value, CallbackInfo ci) {
        int id = key.getId();
        if (id < 0) {
            return;
        }
        EntityDataManager.DataEntry<?> entry = this.entries.get(Integer.valueOf(id));
        AtomicReferenceArray<EntityDataManager.DataEntry<?>> byId = this.liteoptimizer$byId;
        if (id < byId.length()) {
            byId.set(id, entry);
        } else {
            AtomicReferenceArray<EntityDataManager.DataEntry<?>> grown =
                    new AtomicReferenceArray<>(Math.max(id + 1, byId.length() * 2));
            for (int i = 0; i < byId.length(); i++) {
                grown.set(i, byId.get(i));
            }
            grown.set(id, entry);
            this.liteoptimizer$byId = grown;
        }
    }

    @Inject(method = "getEntry", at = @At("HEAD"), cancellable = true)
    private <T> void liteoptimizer$readMirror(DataParameter<T> key,
            CallbackInfoReturnable<EntityDataManager.DataEntry<T>> cir) {
        int id = key.getId();
        AtomicReferenceArray<EntityDataManager.DataEntry<?>> byId = this.liteoptimizer$byId;
        if (id >= 0 && id < byId.length()) {
            @SuppressWarnings("unchecked")
            EntityDataManager.DataEntry<T> entry = (EntityDataManager.DataEntry<T>) byId.get(id);
            if (entry != null) {
                cir.setReturnValue(entry);
            }
        }
    }
}
