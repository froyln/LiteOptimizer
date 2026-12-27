package dev.froyln.liteoptimizer.mixin.world.falling_block_movement;

import dev.froyln.liteoptimizer.world.MoveBoxPool;
import java.util.ArrayList;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(World.class)
public abstract class WorldMixin {
    @Redirect(method = "getCollisionBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;",
            at = @At(value = "INVOKE", target = "Lcom/google/common/collect/Lists;newArrayList()Ljava/util/ArrayList;", remap = false))
    private ArrayList<AxisAlignedBB> liteoptimizer$moveList(Entity entity, AxisAlignedBB box) {
        return MoveBoxPool.allocate(box);
    }
}
