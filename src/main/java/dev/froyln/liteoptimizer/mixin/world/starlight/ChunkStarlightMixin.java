package dev.froyln.liteoptimizer.mixin.world.starlight;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import dev.froyln.liteoptimizer.world.starlight.StarlightEngine;

/**
 * Replaces vanilla {@code Chunk} skylight generation, column relighting, gap rechecks, and
 * chunk-population lighting with batched Starlight passes. Priority 1100 lets Tweakeroo's
 * {@code MixinChunk} ({@code DISABLE_LIGHT_UPDATES_ALL}) run first.
 */
@Mixin(value = Chunk.class, priority = 1100)
public abstract class ChunkStarlightMixin {
    @Shadow @Final private int[] heightMap;
    @Shadow @Final private int[] precipitationHeightMap;
    @Shadow @Final private boolean[] updateSkylightColumns;
    @Shadow @Final private World world;
    @Shadow private int heightMapMinimum;

    @Shadow public abstract int getTopFilledSegment();

    @Inject(method = "getLightFor(Lnet/minecraft/world/EnumSkyBlock;Lnet/minecraft/util/math/BlockPos;)I", at = @At("HEAD"))
    private void liteoptimizer$flushBeforeChunkGetLightFor(EnumSkyBlock type, BlockPos pos, CallbackInfoReturnable<Integer> cir) {
        StarlightEngine.flushWorld(this.world);
    }

    @Inject(method = "getLightSubtracted(Lnet/minecraft/util/math/BlockPos;I)I", at = @At("HEAD"))
    private void liteoptimizer$flushBeforeChunkGetLightSubtracted(BlockPos pos, int amount, CallbackInfoReturnable<Integer> cir) {
        StarlightEngine.flushWorld(this.world);
    }

    @Inject(method = "generateSkylightMap()V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$starlightGenerateSkylightMap(CallbackInfo ci) {
        StarlightEngine.generateSkylightMap(
                (Chunk) (Object) this,
                this.heightMap,
                this.precipitationHeightMap,
                this.getTopFilledSegment());
        this.heightMapMinimum = StarlightEngine.computeHeightMapMinimum(this.heightMap);
        ci.cancel();
    }

    @Inject(method = "relightBlock(III)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$starlightRelightBlock(int x, int y, int z, CallbackInfo ci) {
        this.heightMapMinimum = StarlightEngine.relightBlock(
                (Chunk) (Object) this,
                x,
                y,
                z,
                this.heightMap,
                this.heightMapMinimum);
        ci.cancel();
    }

    @Inject(method = "checkLight()V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$starlightCheckLight(CallbackInfo ci) {
        StarlightEngine.populateChunkLight((Chunk) (Object) this);
        ci.cancel();
    }

    @Inject(method = "recheckGaps(Z)V", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$starlightRecheckGaps(boolean onlyOne, CallbackInfo ci) {
        StarlightEngine.recheckGaps((Chunk) (Object) this, this.updateSkylightColumns);
        ci.cancel();
    }
}
