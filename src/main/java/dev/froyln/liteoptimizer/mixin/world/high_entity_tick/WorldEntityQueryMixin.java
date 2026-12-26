package dev.froyln.liteoptimizer.mixin.world.high_entity_tick;

import java.util.ArrayList;
import java.util.List;

import com.google.common.base.Predicate;

import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Eliminates the duplicate chunk-map lookup ({@code isChunkLoaded} + {@code getChunk}) in
 * {@code World.getEntitiesInAABBexcluding} and {@code World.getEntitiesWithinAABB}, preserving
 * vanilla's exact floor/ceil loop bounds.
 */
@Mixin(World.class)
public abstract class WorldEntityQueryMixin {
    @Shadow protected IChunkProvider chunkProvider;

    @Inject(method = "getEntitiesInAABBexcluding", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$singleLookupEntitiesExcluding(
            Entity entityIn, AxisAlignedBB boundingBox, Predicate<? super Entity> predicate,
            CallbackInfoReturnable<List<Entity>> cir) {
        List<Entity> list = new ArrayList<Entity>();
        int minCX = MathHelper.floor((boundingBox.minX - 2.0D) / 16.0D);
        int maxCX = MathHelper.floor((boundingBox.maxX + 2.0D) / 16.0D);
        int minCZ = MathHelper.floor((boundingBox.minZ - 2.0D) / 16.0D);
        int maxCZ = MathHelper.floor((boundingBox.maxZ + 2.0D) / 16.0D);

        for (int cx = minCX; cx <= maxCX; cx++) {
            for (int cz = minCZ; cz <= maxCZ; cz++) {
                Chunk chunk = this.chunkProvider.getLoadedChunk(cx, cz);
                if (chunk != null) {
                    chunk.getEntitiesWithinAABBForEntity(entityIn, boundingBox, list, predicate);
                }
            }
        }
        cir.setReturnValue(list);
    }

    @Inject(
        method = "getEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/math/AxisAlignedBB;Lcom/google/common/base/Predicate;)Ljava/util/List;",
        at = @At("HEAD"),
        cancellable = true
    )
    private <T extends Entity> void liteoptimizer$singleLookupEntitiesOfType(
            Class<? extends T> classEntity, AxisAlignedBB bb, Predicate<? super T> filter,
            CallbackInfoReturnable<List<T>> cir) {
        int minCX = MathHelper.floor((bb.minX - 2.0D) / 16.0D);
        int maxCX = MathHelper.ceil((bb.maxX + 2.0D) / 16.0D);
        int minCZ = MathHelper.floor((bb.minZ - 2.0D) / 16.0D);
        int maxCZ = MathHelper.ceil((bb.maxZ + 2.0D) / 16.0D);
        List<T> list = new ArrayList<T>();

        for (int cx = minCX; cx < maxCX; cx++) {
            for (int cz = minCZ; cz < maxCZ; cz++) {
                Chunk chunk = this.chunkProvider.getLoadedChunk(cx, cz);
                if (chunk != null) {
                    chunk.getEntitiesOfTypeWithinAABB(classEntity, bb, list, filter);
                }
            }
        }
        cir.setReturnValue(list);
    }
}
