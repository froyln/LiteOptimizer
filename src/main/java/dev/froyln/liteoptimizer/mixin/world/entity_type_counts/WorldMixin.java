package dev.froyln.liteoptimizer.mixin.world.entity_type_counts;

import java.util.List;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.EntityTypeCounts;
import dev.froyln.liteoptimizer.world.ICountedEntity;
import dev.froyln.liteoptimizer.world.ICountingWorld;

/**
 * Catalog row world/entity_type_counts (audit H4; Lithium collections.entity_by_type).
 *
 * WorldEntitySpawner calls World.countEntities(class) once per creature type per tick — a full
 * scan of loadedEntityList with isAssignableFrom. The first call for a class scans the list;
 * later calls use counters maintained at entity callbacks and persistence flag changes.
 * A removal callback is not necessarily a removal from loadedEntityList.
 */
@Mixin(World.class)
public abstract class WorldMixin implements ICountingWorld {
    @Shadow @Final public List<Entity> loadedEntityList;

    private final EntityTypeCounts liteoptimizer$counts = new EntityTypeCounts();

    @Override
    public EntityTypeCounts liteoptimizer$counts() {
        return this.liteoptimizer$counts;
    }

    @Inject(method = "countEntities(Ljava/lang/Class;)I", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$countFromCounters(Class<?> type, CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(this.liteoptimizer$counts.count(type, this.loadedEntityList));
    }

    @Inject(method = "onEntityAdded", at = @At("HEAD"))
    private void liteoptimizer$onAdded(Entity entity, CallbackInfo ci) {
        ICountedEntity counted = (ICountedEntity) entity;
        if (!counted.liteoptimizer$isCounted()) {
            counted.liteoptimizer$setCounted(true);
            this.liteoptimizer$counts.added(entity);
        }
    }

    @Inject(method = "onEntityRemoved", at = @At("HEAD"))
    private void liteoptimizer$onRemoved(Entity entity, CallbackInfo ci) {
        ICountedEntity counted = (ICountedEntity) entity;
        if (!counted.liteoptimizer$isCounted()) {
            return;
        }
        // removeEntity notifies listeners for players before the tick removes them from the list.
        // Search by identity: another entity that compares equal does not keep this one counted.
        if (entity instanceof EntityPlayer) {
            for (int i = 0, size = this.loadedEntityList.size(); i < size; i++) {
                if (this.loadedEntityList.get(i) == entity) {
                    return;
                }
            }
        }
        counted.liteoptimizer$setCounted(false);
        this.liteoptimizer$counts.removed(entity);
    }
}
