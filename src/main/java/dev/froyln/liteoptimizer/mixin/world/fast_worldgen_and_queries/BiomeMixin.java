package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.worldgen.TerrainPositions;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Biome.class)
public abstract class BiomeMixin {
    @Redirect(method = "generateBiomeTerrain", at = @At(value = "NEW", target = "net/minecraft/util/math/BlockPos$MutableBlockPos"))
    private BlockPos.MutableBlockPos liteoptimizer$scratch() {
        return TerrainPositions.scratch(false);
    }

    @Redirect(method = "generateBiomeTerrain", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/math/BlockPos$MutableBlockPos;setPos(III)Lnet/minecraft/util/math/BlockPos$MutableBlockPos;"))
    private BlockPos.MutableBlockPos liteoptimizer$position(BlockPos.MutableBlockPos pos, int x, int y, int z) {
        return TerrainPositions.use(pos, x, y, z);
    }
}
