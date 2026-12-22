package dev.froyln.liteoptimizer.mixin.ai.fast_pathfinding;

import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathFinder;
import net.minecraft.pathfinding.PathHeap;
import net.minecraft.pathfinding.PathPoint;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PathFinder.class)
public abstract class PathFinderMixin {
    @Shadow @Final private PathHeap path;
    @Shadow @Final private PathPoint[] pathOptions;
    @Shadow @Final private NodeProcessor nodeProcessor;

    @Shadow
    private Path createPath(PathPoint start, PathPoint end) {
        throw new AssertionError();
    }

    @Inject(method = "findPath(Lnet/minecraft/pathfinding/PathPoint;Lnet/minecraft/pathfinding/PathPoint;F)Lnet/minecraft/pathfinding/Path;", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$findPathFast(PathPoint pathFrom, PathPoint pathTo, float maxDistance, CallbackInfoReturnable<Path> cir) {
        pathFrom.totalPathDistance = 0.0F;
        pathFrom.distanceToNext = pathFrom.distanceManhattan(pathTo);
        pathFrom.distanceToTarget = pathFrom.distanceToNext;
        this.path.clearPath();
        this.path.addPoint(pathFrom);
        PathPoint best = pathFrom;
        float bestDist = pathFrom.distanceToNext;
        int iterations = 0;

        while (!this.path.isPathEmpty()) {
            ++iterations;
            if (iterations >= 200) {
                break;
            }

            PathPoint current = this.path.dequeue();
            if (current.equals(pathTo)) {
                best = pathTo;
                break;
            }

            float currentDist = current.distanceManhattan(pathTo);
            if (currentDist < bestDist) {
                best = current;
                bestDist = currentDist;
            }

            current.visited = true;
            int optionCount = this.nodeProcessor.findPathOptions(this.pathOptions, current, pathTo, maxDistance);

            for (int i = 0; i < optionCount; ++i) {
                PathPoint next = this.pathOptions[i];
                float stepDist = current.distanceManhattan(next);
                next.distanceFromOrigin = current.distanceFromOrigin + stepDist;
                next.cost = stepDist + next.costMalus;
                float totalCost = current.totalPathDistance + next.cost;

                if (next.distanceFromOrigin < maxDistance && (!next.isAssigned() || totalCost < next.totalPathDistance)) {
                    next.previous = current;
                    next.totalPathDistance = totalCost;
                    next.distanceToNext = next.distanceManhattan(pathTo) + next.costMalus;

                    if (next.isAssigned()) {
                        this.path.changeDistance(next, next.totalPathDistance + next.distanceToNext);
                    } else {
                        next.distanceToTarget = next.totalPathDistance + next.distanceToNext;
                        this.path.addPoint(next);
                    }
                }
            }
        }

        if (best == pathFrom) {
            cir.setReturnValue(null);
        } else {
            cir.setReturnValue(this.createPath(pathFrom, best));
        }
    }
}
