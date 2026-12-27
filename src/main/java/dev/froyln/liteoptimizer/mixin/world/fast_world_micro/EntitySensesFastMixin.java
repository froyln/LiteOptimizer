package dev.froyln.liteoptimizer.mixin.world.fast_world_micro;

import java.util.List;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.ai.EntitySenses;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Replaces {@link EntitySenses#canSee(Entity)}'s O(N) {@code ArrayList.contains} scans with O(1)
 * {@link ReferenceOpenHashSet} lookups while keeping the vanilla lists synchronized for mods.
 */
@Mixin(EntitySenses.class)
public abstract class EntitySensesFastMixin {
    @Shadow EntityLiving entity;
    @Shadow List<Entity> seenEntities;
    @Shadow List<Entity> unseenEntities;

    @Unique private final ReferenceOpenHashSet<Entity> liteoptimizer$seenSet = new ReferenceOpenHashSet<Entity>();
    @Unique private final ReferenceOpenHashSet<Entity> liteoptimizer$unseenSet = new ReferenceOpenHashSet<Entity>();

    @Inject(method = "clearSensingCache", at = @At("HEAD"))
    private void liteoptimizer$clearSets(CallbackInfo ci) {
        this.liteoptimizer$seenSet.clear();
        this.liteoptimizer$unseenSet.clear();
    }

    @Inject(method = "canSee", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$fastCanSee(Entity entityIn, CallbackInfoReturnable<Boolean> cir) {
        if (this.liteoptimizer$seenSet.size() != this.seenEntities.size()) {
            this.liteoptimizer$seenSet.clear();
            this.liteoptimizer$seenSet.addAll(this.seenEntities);
        }
        if (this.liteoptimizer$unseenSet.size() != this.unseenEntities.size()) {
            this.liteoptimizer$unseenSet.clear();
            this.liteoptimizer$unseenSet.addAll(this.unseenEntities);
        }
        if (this.liteoptimizer$seenSet.contains(entityIn)) {
            cir.setReturnValue(Boolean.TRUE);
            return;
        }
        if (this.liteoptimizer$unseenSet.contains(entityIn)) {
            cir.setReturnValue(Boolean.FALSE);
            return;
        }
        this.entity.world.profiler.startSection("canSee");
        boolean seen = this.entity.canEntityBeSeen(entityIn);
        this.entity.world.profiler.endSection();
        if (seen) {
            this.seenEntities.add(entityIn);
            this.liteoptimizer$seenSet.add(entityIn);
        } else {
            this.unseenEntities.add(entityIn);
            this.liteoptimizer$unseenSet.add(entityIn);
        }
        cir.setReturnValue(Boolean.valueOf(seen));
    }
}
