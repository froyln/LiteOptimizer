package dev.froyln.liteoptimizer.mixin.world.fast_explosions;

import java.util.List;

import dev.froyln.liteoptimizer.world.CarpetCompat;
import dev.froyln.liteoptimizer.world.FastExplosionRays;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Explosion;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Explosion.class)
public abstract class ExplosionMixin {
    @Shadow @Final private World world;
    @Shadow @Final private double x;
    @Shadow @Final private double y;
    @Shadow @Final private double z;
    @Shadow @Final private Entity exploder;
    @Shadow @Final private float size;
    @Shadow @Final private List<BlockPos> affectedBlockPositions;

    @Unique private boolean liteoptimizer$usedFastRays;

    @Inject(method = "doExplosionA", at = @At("HEAD"))
    private void liteoptimizer$collectAffectedBlocksFast(CallbackInfo ci) {
        if (CarpetCompat.hasActiveTntRandomRange(this.world)) {
            this.liteoptimizer$usedFastRays = false;
            return;
        }
        this.liteoptimizer$usedFastRays = true;
        FastExplosionRays.collectAffectedBlocks(
                (Explosion) (Object) this,
                this.world,
                this.exploder,
                this.x,
                this.y,
                this.z,
                this.size,
                this.affectedBlockPositions
        );
    }

    @ModifyConstant(method = "doExplosionA", constant = @Constant(intValue = 16))
    private int liteoptimizer$skipVanillaRayLoop(int original) {
        return this.liteoptimizer$usedFastRays ? 0 : original;
    }
}
