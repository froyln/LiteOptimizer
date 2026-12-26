package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Flushes coalesced Starlight light updates before external light queries. Priority 900 runs
 * ahead of {@code WorldLightBlockPosMixin}.
 */
@Mixin(value = World.class, priority = 900)
public abstract class WorldStarlightReadFlushMixin {
    @Inject(method = "getLightFor(Lnet/minecraft/world/EnumSkyBlock;Lnet/minecraft/util/math/BlockPos;)I", at = @At("HEAD"))
    private void liteoptimizer$flushBeforeGetLightFor(EnumSkyBlock type, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        StarlightEngine.flushWorld((World) (Object) this);
    }

    @Inject(method = "getLightFromNeighborsFor(Lnet/minecraft/world/EnumSkyBlock;Lnet/minecraft/util/math/BlockPos;)I", at = @At("HEAD"))
    private void liteoptimizer$flushBeforeGetLightFromNeighborsFor(EnumSkyBlock type, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        StarlightEngine.flushWorld((World) (Object) this);
    }

    @Inject(method = "getLight(Lnet/minecraft/util/math/BlockPos;Z)I", at = @At("HEAD"))
    private void liteoptimizer$flushBeforeGetLight(BlockPos pos, boolean checkNeighbors, CallbackInfoReturnable<Integer> cir) {
        StarlightEngine.flushWorld((World) (Object) this);
    }
}
