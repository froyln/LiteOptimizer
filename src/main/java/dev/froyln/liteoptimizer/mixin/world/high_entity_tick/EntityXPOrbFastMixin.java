package dev.froyln.liteoptimizer.mixin.world.high_entity_tick;

import net.minecraft.entity.item.EntityXPOrb;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Skips the ground-block slipperiness {@code BlockPos} allocation and {@code getBlockState}
 * lookup for resting {@link EntityXPOrb} instances with zero horizontal velocity.
 */
@Mixin(EntityXPOrb.class)
public abstract class EntityXPOrbFastMixin {
    @Redirect(
        method = "onUpdate",
        at = @At(
            value = "FIELD",
            target = "Lnet/minecraft/entity/item/EntityXPOrb;onGround:Z",
            opcode = Opcodes.GETFIELD,
            ordinal = 0
        )
    )
    private boolean liteoptimizer$skipIdleXpSlipperiness(EntityXPOrb self) {
        return self.onGround && (self.motionX != 0.0D || self.motionZ != 0.0D);
    }
}
