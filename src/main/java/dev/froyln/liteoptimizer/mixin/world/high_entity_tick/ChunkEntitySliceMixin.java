package dev.froyln.liteoptimizer.mixin.world.high_entity_tick;

import java.util.List;

import com.google.common.base.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import dev.froyln.liteoptimizer.world.IEntityMultiMapAccess;

/**
 * Eliminates {@code ClassInheritanceMultiMap$1} and {@code Iterator} allocations in chunk entity
 * slice AABB queries while preserving exact vanilla bounds, multipart handling, and exceptions.
 */
@Mixin(Chunk.class)
public abstract class ChunkEntitySliceMixin {
    @Shadow @Final private ClassInheritanceMultiMap<Entity>[] entityLists;

    @Inject(method = "getEntitiesWithinAABBForEntity", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastEntitySliceQuery(
            Entity entityIn, AxisAlignedBB aabb, List<Entity> listToFill,
            Predicate<? super Entity> filter, CallbackInfo ci) {
        int maxIdx = this.entityLists.length - 1;
        int minY = MathHelper.clamp(MathHelper.floor((aabb.minY - 2.0D) / 16.0D), 0, maxIdx);
        int maxY = MathHelper.clamp(MathHelper.floor((aabb.maxY + 2.0D) / 16.0D), 0, maxIdx);

        for (int sy = minY; sy <= maxY; sy++) {
            IEntityMultiMapAccess access = (IEntityMultiMapAccess) (Object) this.entityLists[sy];
            if (access.liteoptimizer$isEmptyFast()) {
                continue;
            }
            List<?> raw = access.liteoptimizer$getRawValues();
            for (int i = 0, n = raw.size(); i < n; i++) {
                Entity entity = (Entity) raw.get(i);
                if (entity.getEntityBoundingBox().intersects(aabb) && entity != entityIn) {
                    if (filter == null || filter.apply(entity)) {
                        listToFill.add(entity);
                    }
                    Entity[] parts = entity.getParts();
                    if (parts != null) {
                        for (int p = 0; p < parts.length; p++) {
                            Entity part = parts[p];
                            if (part != entityIn && part.getEntityBoundingBox().intersects(aabb)
                                    && (filter == null || filter.apply(part))) {
                                listToFill.add(part);
                            }
                        }
                    }
                }
            }
        }
        ci.cancel();
    }

    @Inject(method = "getEntitiesOfTypeWithinAABB", at = @At("HEAD"), cancellable = true)
    private <T extends Entity> void liteoptimizer$fastTypedSliceQuery(
            Class<? extends T> entityClass, AxisAlignedBB aabb, List<T> listToFill,
            Predicate<? super T> filter, CallbackInfo ci) {
        int maxIdx = this.entityLists.length - 1;
        int minY = MathHelper.clamp(MathHelper.floor((aabb.minY - 2.0D) / 16.0D), 0, maxIdx);
        int maxY = MathHelper.clamp(MathHelper.floor((aabb.maxY + 2.0D) / 16.0D), 0, maxIdx);

        for (int sy = minY; sy <= maxY; sy++) {
            IEntityMultiMapAccess access = (IEntityMultiMapAccess) (Object) this.entityLists[sy];
            List<? extends T> list = access.liteoptimizer$getRawListByClass(entityClass);
            if (list.isEmpty()) {
                continue;
            }
            for (int i = 0, n = list.size(); i < n; i++) {
                T entity = list.get(i);
                if (entity.getEntityBoundingBox().intersects(aabb) && (filter == null || filter.apply(entity))) {
                    listToFill.add(entity);
                }
            }
        }
        ci.cancel();
    }
}
