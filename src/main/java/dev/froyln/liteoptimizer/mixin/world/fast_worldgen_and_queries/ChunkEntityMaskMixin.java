package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.IChunkEntityMask;
import net.minecraft.entity.Entity;
import net.minecraft.util.ClassInheritanceMultiMap;
import net.minecraft.world.chunk.Chunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Maintains a 16-bit non-empty entity slice bitmask on {@link Chunk}, marking it dirty if a caller
 * obtains the raw {@code entityLists} array so direct external mutations remain 100% safe.
 */
@Mixin(Chunk.class)
public abstract class ChunkEntityMaskMixin implements IChunkEntityMask {
    @Shadow @Final
    private ClassInheritanceMultiMap<Entity>[] entityLists;

    @Unique
    private int liteoptimizer$entitySliceMask;

    @Unique
    private boolean liteoptimizer$maskDirty = true;

    @Inject(method = "addEntity", at = @At("TAIL"))
    private void liteoptimizer$markSliceAdded(Entity entityIn, CallbackInfo ci) {
        if (!this.liteoptimizer$maskDirty && entityIn != null && entityIn.addedToChunk) {
            int sy = entityIn.chunkCoordY;
            if (sy < 0) sy = 0;
            if (sy >= this.entityLists.length) sy = this.entityLists.length - 1;
            this.liteoptimizer$entitySliceMask |= (1 << sy);
        }
    }

    @Inject(method = "removeEntityAtIndex", at = @At("TAIL"))
    private void liteoptimizer$markSliceRemoved(Entity entityIn, int index, CallbackInfo ci) {
        if (!this.liteoptimizer$maskDirty) {
            int sy = index;
            if (sy < 0) sy = 0;
            if (sy >= this.entityLists.length) sy = this.entityLists.length - 1;
            if (this.entityLists[sy].isEmpty()) {
                this.liteoptimizer$entitySliceMask &= ~(1 << sy);
            }
        }
    }

    @Inject(method = "getEntityLists", at = @At("HEAD"))
    private void liteoptimizer$invalidateMaskOnRawAccess(CallbackInfoReturnable<ClassInheritanceMultiMap<Entity>[]> cir) {
        this.liteoptimizer$maskDirty = true;
    }

    @Override
    public int liteoptimizer$getEntitySliceMask() {
        if (this.liteoptimizer$maskDirty) {
            int mask = 0;
            int len = this.entityLists.length;
            if (len > 32) len = 32;
            for (int i = 0; i < len; i++) {
                if (!this.entityLists[i].isEmpty()) {
                    mask |= (1 << i);
                }
            }
            this.liteoptimizer$entitySliceMask = mask;
            this.liteoptimizer$maskDirty = false;
        }
        return this.liteoptimizer$entitySliceMask;
    }
}
