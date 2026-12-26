package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.WorldProvider;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.starlight.IStarlightWorld;
import dev.froyln.liteoptimizer.world.starlight.StarlightBatchQueue;
import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Replaces vanilla {@code World.checkLightFor} and {@code markBlocksDirtyVertical} with the
 * Starlight direct-nibble solver and burst-coalescing queue. Priority 1100 lets Kisde-Carpet's
 * {@code WorldLightMixin} ({@code disableLightUpdates}) run first.
 */
@Mixin(value = World.class, priority = 1100)
public abstract class WorldStarlightMixin implements IStarlightWorld {
    @Shadow @Final public WorldProvider provider;
    @Unique private StarlightBatchQueue liteoptimizer$starlightQueue;

    @Override
    public StarlightBatchQueue liteoptimizer$getStarlightQueue() {
        if (this.liteoptimizer$starlightQueue == null) {
            this.liteoptimizer$starlightQueue = new StarlightBatchQueue();
        }
        return this.liteoptimizer$starlightQueue;
    }

    @Shadow public abstract void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2);

    @Inject(
        method = "checkLightFor(Lnet/minecraft/world/EnumSkyBlock;Lnet/minecraft/util/math/BlockPos;)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$starlightCheckLightFor(
            EnumSkyBlock lightType,
            BlockPos pos,
            CallbackInfoReturnable<Boolean> cir) {
        cir.setReturnValue(StarlightEngine.checkLightFor((World) (Object) this, lightType, pos));
    }

    @Inject(
        method = "markBlocksDirtyVertical(IIII)V",
        at = @At("HEAD"),
        cancellable = true
    )
    private void liteoptimizer$starlightMarkBlocksDirtyVertical(
            int x,
            int z,
            int y1,
            int y2,
            CallbackInfo ci) {
        int minY = y1;
        int maxY = y2;
        if (minY > maxY) {
            minY = y2;
            maxY = y1;
        }
        if (this.provider.hasSkyLight()) {
            StarlightEngine.checkLightColumn((World) (Object) this, EnumSkyBlock.SKY, x, z, minY, maxY);
        }
        this.markBlockRangeForRenderUpdate(x, minY, z, x, maxY, z);
        ci.cancel();
    }
}
