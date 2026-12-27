package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.worldgen.TerrainPositions;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.gen.feature.WorldGenMinable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(WorldGenMinable.class)
public abstract class WorldGenMinableMixin {
    @Redirect(method = "generate", at = @At(value = "NEW", target = "net/minecraft/util/math/BlockPos"))
    private BlockPos liteoptimizer$orePosition(int x, int y, int z) {
        return TerrainPositions.ore(x, y, z);
    }
}
