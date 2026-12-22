package dev.froyln.liteoptimizer.mixin.ai.fast_ai_tasks;

import dev.froyln.liteoptimizer.ai.ITaskEntry;
import net.minecraft.entity.ai.EntityAIBase;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(targets = "net.minecraft.entity.ai.EntityAITasks$EntityAITaskEntry")
public abstract class EntityAITaskEntryMixin implements ITaskEntry {
    @Shadow(aliases = "a") @Final public EntityAIBase action;
    @Shadow(aliases = "b") @Final public int priority;
    @Shadow(aliases = "c") public boolean using;

    @Override
    public EntityAIBase liteoptimizer$getAction() {
        return this.action;
    }

    @Override
    public int liteoptimizer$getPriority() {
        return this.priority;
    }

    @Override
    public boolean liteoptimizer$isUsing() {
        return this.using;
    }

    @Override
    public void liteoptimizer$setUsing(boolean using) {
        this.using = using;
    }
}
