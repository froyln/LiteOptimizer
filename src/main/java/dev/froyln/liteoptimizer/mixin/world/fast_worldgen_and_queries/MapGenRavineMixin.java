package dev.froyln.liteoptimizer.mixin.world.fast_worldgen_and_queries;

import dev.froyln.liteoptimizer.world.worldgen.TerrainPositions;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.gen.MapGenRavine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MapGenRavine.class)
public abstract class MapGenRavineMixin {
    @Redirect(method = "addTunnel", at = @At(value = "NEW", target = "net/minecraft/util/math/BlockPos$MutableBlockPos"))
    private BlockPos.MutableBlockPos liteoptimizer$scratch() {
        return TerrainPositions.scratch(true);
    }

    @Redirect(method = "addTunnel", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/math/BlockPos$MutableBlockPos;setPos(III)Lnet/minecraft/util/math/BlockPos$MutableBlockPos;"))
    private BlockPos.MutableBlockPos liteoptimizer$position(BlockPos.MutableBlockPos pos, int x, int y, int z) {
        return TerrainPositions.use(pos, x, y, z);
    }
}
