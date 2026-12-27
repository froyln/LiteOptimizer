package dev.froyln.liteoptimizer.mixin.world.high_entity_tick;

import java.util.ArrayList;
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

import dev.froyln.liteoptimizer.world.IChunkEntityMask;
import dev.froyln.liteoptimizer.world.IEntityMultiMapAccess;

/**
 * Eliminates {@code ClassInheritanceMultiMap$1} and {@code Iterator} allocations in chunk entity
 * slice AABB queries, skips empty slices in O(1) via {@link IChunkEntityMask}, and hoists AABB
 * bounds while preserving exact vanilla ordering, multipart handling, and exceptions.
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
        int mask = ((Object) this instanceof IChunkEntityMask)
            ? ((IChunkEntityMask) (Object) this).liteoptimizer$getEntitySliceMask()
            : -1;
        int rangeBits = ((1 << (maxY - minY + 1)) - 1) << minY;
        if ((mask & rangeBits) == 0) {
            ci.cancel();
            return;
        }
        final double qMinX = aabb.minX, qMinY = aabb.minY, qMinZ = aabb.minZ;
        final double qMaxX = aabb.maxX, qMaxY = aabb.maxY, qMaxZ = aabb.maxZ;

        for (int sy = minY; sy <= maxY; sy++) {
            if ((mask & (1 << sy)) == 0) {
                continue;
            }
            IEntityMultiMapAccess access = (IEntityMultiMapAccess) (Object) this.entityLists[sy];
            if (access.liteoptimizer$isEmptyFast()) {
                continue;
            }
            List<?> raw = access.liteoptimizer$getRawValues();
            if (raw.getClass() == ArrayList.class) {
                ArrayList<?> list = (ArrayList<?>) raw;
                for (int i = 0, n = list.size(); i < n; i++) {
                    Entity entity = (Entity) list.get(i);
                    AxisAlignedBB eb = entity.getEntityBoundingBox();
                    if (eb.maxX > qMinX && eb.minX < qMaxX && eb.maxY > qMinY && eb.minY < qMaxY && eb.maxZ > qMinZ && eb.minZ < qMaxZ && entity != entityIn) {
                        if (filter == null || filter.apply(entity)) {
                            listToFill.add(entity);
                        }
                        Entity[] parts = entity.getParts();
                        if (parts != null) {
                            for (int p = 0; p < parts.length; p++) {
                                Entity part = parts[p];
                                if (part != entityIn) {
                                    AxisAlignedBB pb = part.getEntityBoundingBox();
                                    if (pb.maxX > qMinX && pb.minX < qMaxX && pb.maxY > qMinY && pb.minY < qMaxY && pb.maxZ > qMinZ && pb.minZ < qMaxZ
                                            && (filter == null || filter.apply(part))) {
                                        listToFill.add(part);
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                for (int i = 0, n = raw.size(); i < n; i++) {
                    Entity entity = (Entity) raw.get(i);
                    AxisAlignedBB eb = entity.getEntityBoundingBox();
                    if (eb.maxX > qMinX && eb.minX < qMaxX && eb.maxY > qMinY && eb.minY < qMaxY && eb.maxZ > qMinZ && eb.minZ < qMaxZ && entity != entityIn) {
                        if (filter == null || filter.apply(entity)) {
                            listToFill.add(entity);
                        }
                        Entity[] parts = entity.getParts();
                        if (parts != null) {
                            for (int p = 0; p < parts.length; p++) {
                                Entity part = parts[p];
                                if (part != entityIn) {
                                    AxisAlignedBB pb = part.getEntityBoundingBox();
                                    if (pb.maxX > qMinX && pb.minX < qMaxX && pb.maxY > qMinY && pb.minY < qMaxY && pb.maxZ > qMinZ && pb.minZ < qMaxZ
                                            && (filter == null || filter.apply(part))) {
                                        listToFill.add(part);
                                    }
                                }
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
        int mask = ((Object) this instanceof IChunkEntityMask)
            ? ((IChunkEntityMask) (Object) this).liteoptimizer$getEntitySliceMask()
            : -1;
        int rangeBits = ((1 << (maxY - minY + 1)) - 1) << minY;
        if ((mask & rangeBits) == 0) {
            ci.cancel();
            return;
        }
        final double qMinX = aabb.minX, qMinY = aabb.minY, qMinZ = aabb.minZ;
        final double qMaxX = aabb.maxX, qMaxY = aabb.maxY, qMaxZ = aabb.maxZ;

        for (int sy = minY; sy <= maxY; sy++) {
            if ((mask & (1 << sy)) == 0) {
                continue;
            }
            IEntityMultiMapAccess access = (IEntityMultiMapAccess) (Object) this.entityLists[sy];
            List<? extends T> list = access.liteoptimizer$getRawListByClass(entityClass);
            if (list.isEmpty()) {
                continue;
            }
            for (int i = 0, n = list.size(); i < n; i++) {
                T entity = list.get(i);
                AxisAlignedBB eb = entity.getEntityBoundingBox();
                if (eb.maxX > qMinX && eb.minX < qMaxX && eb.maxY > qMinY && eb.minY < qMaxY && eb.maxZ > qMinZ && eb.minZ < qMaxZ
                        && (filter == null || filter.apply(entity))) {
                    listToFill.add(entity);
                }
            }
        }
        ci.cancel();
    }
}
