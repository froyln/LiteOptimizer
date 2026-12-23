package dev.froyln.liteoptimizer.mixin.ai.fast_pathfinding;

import dev.froyln.liteoptimizer.ai.PathNodeCache;
import net.minecraft.block.Block;
import net.minecraft.block.BlockRailBase;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLiving;
import net.minecraft.init.Blocks;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.WalkNodeProcessor;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.IBlockAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(WalkNodeProcessor.class)
public abstract class WalkNodeProcessorMixin extends NodeProcessor {
    private static final long FENCE_BIT = 1L << PathNodeType.FENCE.ordinal();

    @Shadow
    protected abstract PathNodeType getPathNodeTypeRaw(IBlockAccess acc, int x, int y, int z);

    @Shadow
    public abstract PathNodeType getPathNodeType(IBlockAccess blockaccessIn, int x, int y, int z);

    @Shadow
    public abstract PathNodeType checkNeighborBlocks(IBlockAccess p_193578_1_, int p_193578_2_, int p_193578_3_, int p_193578_4_, PathNodeType p_193578_5_);

    private final BlockPos.MutableBlockPos liteoptimizer$rawPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos liteoptimizer$belowPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos liteoptimizer$neighborPos = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos liteoptimizer$entityPos = new BlockPos.MutableBlockPos();

    @Inject(method = "getPathNodeTypeRaw", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getRawCached(IBlockAccess acc, int x, int y, int z, CallbackInfoReturnable<PathNodeType> cir) {
        BlockPos.MutableBlockPos pos = this.liteoptimizer$rawPos.setPos(x, y, z);
        cir.setReturnValue(PathNodeCache.getRaw(acc, acc.getBlockState(pos), pos));
    }

    @Inject(method = "getPathNodeType(Lnet/minecraft/world/IBlockAccess;III)Lnet/minecraft/pathfinding/PathNodeType;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getNodeTypeFast(IBlockAccess blockaccessIn, int x, int y, int z, CallbackInfoReturnable<PathNodeType> cir) {
        PathNodeType type = this.getPathNodeTypeRaw(blockaccessIn, x, y, z);
        if (type == PathNodeType.OPEN && y >= 1) {
            BlockPos.MutableBlockPos belowPos = this.liteoptimizer$belowPos.setPos(x, y - 1, z);
            IBlockState belowState = blockaccessIn.getBlockState(belowPos);
            PathNodeType belowType = ((Object) this.getClass() == WalkNodeProcessor.class)
                    ? PathNodeCache.getRaw(blockaccessIn, belowState, belowPos)
                    : this.getPathNodeTypeRaw(blockaccessIn, x, y - 1, z);
            type = belowType != PathNodeType.WALKABLE
                    && belowType != PathNodeType.OPEN
                    && belowType != PathNodeType.WATER
                    && belowType != PathNodeType.LAVA
                    ? PathNodeType.WALKABLE
                    : PathNodeType.OPEN;
            if (belowType == PathNodeType.DAMAGE_FIRE || belowState.getBlock() == Blocks.MAGMA) {
                type = PathNodeType.DAMAGE_FIRE;
            }
            if (belowType == PathNodeType.DAMAGE_CACTUS) {
                type = PathNodeType.DAMAGE_CACTUS;
            }
        }
        cir.setReturnValue(this.checkNeighborBlocks(blockaccessIn, x, y, z, type));
    }

    @Inject(method = "checkNeighborBlocks", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$checkNeighborsNoPool(IBlockAccess blockaccessIn, int x, int y, int z, PathNodeType nodeType, CallbackInfoReturnable<PathNodeType> cir) {
        if (nodeType != PathNodeType.WALKABLE) {
            cir.setReturnValue(nodeType);
            return;
        }
        BlockPos.MutableBlockPos pos = this.liteoptimizer$neighborPos;
        for (int i = -1; i <= 1; ++i) {
            for (int j = -1; j <= 1; ++j) {
                if (i != 0 || j != 0) {
                    Block block = blockaccessIn.getBlockState(pos.setPos(i + x, y, j + z)).getBlock();
                    if (block == Blocks.CACTUS) {
                        nodeType = PathNodeType.DANGER_CACTUS;
                    } else if (block == Blocks.FIRE) {
                        nodeType = PathNodeType.DANGER_FIRE;
                    }
                }
            }
        }
        cir.setReturnValue(nodeType);
    }

    @Inject(method = "getPathNodeType(Lnet/minecraft/world/IBlockAccess;IIILnet/minecraft/entity/EntityLiving;IIIZZ)Lnet/minecraft/pathfinding/PathNodeType;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$getEntityNodeTypeFast(IBlockAccess blockaccessIn, int x, int y, int z,
                                                     EntityLiving entitylivingIn, int xSize, int ySize, int zSize,
                                                     boolean canBreakDoorsIn, boolean canEnterDoorsIn,
                                                     CallbackInfoReturnable<PathNodeType> cir) {
        if ((Object) this.getClass() != WalkNodeProcessor.class) {
            return;
        }
        long typeMask = 0L;
        PathNodeType originType = PathNodeType.BLOCKED;
        byte entityOnRail = -1;

        for (int i = 0; i < xSize; ++i) {
            for (int j = 0; j < ySize; ++j) {
                for (int k = 0; k < zSize; ++k) {
                    PathNodeType t = this.getPathNodeType(blockaccessIn, i + x, j + y, k + z);
                    if (t == PathNodeType.DOOR_WOOD_CLOSED && canBreakDoorsIn && canEnterDoorsIn) {
                        t = PathNodeType.WALKABLE;
                    }
                    if (t == PathNodeType.DOOR_OPEN && !canEnterDoorsIn) {
                        t = PathNodeType.BLOCKED;
                    }
                    if (t == PathNodeType.RAIL) {
                        if (entityOnRail < 0) {
                            int ex = MathHelper.floor(entitylivingIn.posX);
                            int ey = MathHelper.floor(entitylivingIn.posY);
                            int ez = MathHelper.floor(entitylivingIn.posZ);
                            BlockPos.MutableBlockPos ePos = this.liteoptimizer$entityPos;
                            boolean onRail = blockaccessIn.getBlockState(ePos.setPos(ex, ey, ez)).getBlock() instanceof BlockRailBase
                                    || blockaccessIn.getBlockState(ePos.setPos(ex, ey - 1, ez)).getBlock() instanceof BlockRailBase;
                            entityOnRail = (byte) (onRail ? 1 : 0);
                        }
                        if (entityOnRail == 0) {
                            t = PathNodeType.FENCE;
                        }
                    }
                    if (i == 0 && j == 0 && k == 0) {
                        originType = t;
                    }
                    int ordinal = t.ordinal();
                    if (ordinal >= 64) {
                        return;
                    }
                    typeMask |= (1L << ordinal);
                }
            }
        }

        if ((typeMask & FENCE_BIT) != 0L) {
            cir.setReturnValue(PathNodeType.FENCE);
            return;
        }

        PathNodeType best = PathNodeType.BLOCKED;
        float bestPrio = entitylivingIn.getPathPriority(best);
        long bits = typeMask;
        while (bits != 0L) {
            int ordinal = Long.numberOfTrailingZeros(bits);
            bits &= bits - 1L;
            PathNodeType candidate = PathNodeCache.byOrdinal(ordinal);
            float prio = entitylivingIn.getPathPriority(candidate);
            if (prio < 0.0F) {
                cir.setReturnValue(candidate);
                return;
            }
            if (prio >= bestPrio) {
                best = candidate;
                bestPrio = prio;
            }
        }

        if (originType == PathNodeType.OPEN && bestPrio == 0.0F) {
            cir.setReturnValue(PathNodeType.OPEN);
        } else {
            cir.setReturnValue(best);
        }
    }
}
