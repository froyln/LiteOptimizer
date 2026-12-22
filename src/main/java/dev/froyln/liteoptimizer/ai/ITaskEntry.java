package dev.froyln.liteoptimizer.ai;

import net.minecraft.entity.ai.EntityAIBase;

public interface ITaskEntry {
    EntityAIBase liteoptimizer$getAction();

    int liteoptimizer$getPriority();

    boolean liteoptimizer$isUsing();

    void liteoptimizer$setUsing(boolean using);
}
