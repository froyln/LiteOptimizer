package dev.froyln.liteoptimizer.mixin.ai.fast_pathfinding;

import dev.froyln.liteoptimizer.ai.IPathNodeState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(targets = "net.minecraft.block.state.BlockStateContainer$StateImplementation")
public abstract class StateImplementationPathMixin implements IPathNodeState {
    private Object liteoptimizer$pathNodeCache;

    @Override
    public Object liteoptimizer$getPathNodeCache() {
        return this.liteoptimizer$pathNodeCache;
    }

    @Override
    public void liteoptimizer$setPathNodeCache(Object value) {
        this.liteoptimizer$pathNodeCache = value;
    }
}
