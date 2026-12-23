package dev.froyln.liteoptimizer.mixin.ai.fast_ai_tasks;

import java.util.Set;

import dev.froyln.liteoptimizer.ai.FastTaskSet;
import dev.froyln.liteoptimizer.ai.ITaskEntry;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.profiler.Profiler;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityAITasks.class)
public abstract class EntityAITasksMixin {
    @Shadow @Final @Mutable private Set<?> taskEntries;
    @Shadow @Final @Mutable private Set<?> executingTaskEntries;
    @Shadow @Final private Profiler profiler;
    @Shadow private int tickCount;
    @Shadow private int tickRate;

    @Shadow
    public abstract boolean isControlFlagDisabled(int p_188528_1_);

    private FastTaskSet liteoptimizer$tasks;
    private FastTaskSet liteoptimizer$executing;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void liteoptimizer$replaceSets(Profiler profilerIn, CallbackInfo ci) {
        this.liteoptimizer$tasks = new FastTaskSet(8);
        this.liteoptimizer$executing = new FastTaskSet(4);
        this.taskEntries = this.liteoptimizer$tasks;
        this.executingTaskEntries = this.liteoptimizer$executing;
    }

    @Inject(method = "removeTask", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$removeTaskFast(EntityAIBase task, CallbackInfo ci) {
        FastTaskSet tasks = this.liteoptimizer$tasks;
        FastTaskSet executing = this.liteoptimizer$executing;
        if (this.taskEntries != tasks || this.executingTaskEntries != executing) {
            return;
        }
        for (int i = 0, n = tasks.fastSize(); i < n; i++) {
            ITaskEntry entry = (ITaskEntry) tasks.getAt(i);
            if (entry.liteoptimizer$getAction() == task) {
                if (entry.liteoptimizer$isUsing()) {
                    entry.liteoptimizer$setUsing(false);
                    task.resetTask();
                    executing.removeIdentity(entry);
                }
                if (i < tasks.fastSize() && tasks.getAt(i) == entry) {
                    tasks.removeAt(i);
                } else {
                    tasks.removeIdentity(entry);
                }
                ci.cancel();
                return;
            }
        }
        ci.cancel();
    }

    @Inject(method = "onUpdateTasks", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$onUpdateTasksFast(CallbackInfo ci) {
        FastTaskSet tasks = this.liteoptimizer$tasks;
        FastTaskSet executing = this.liteoptimizer$executing;
        if (this.taskEntries != tasks || this.executingTaskEntries != executing) {
            return;
        }

        this.profiler.startSection("goalSetup");
        // A callback can repeatedly replace its own entry. Bound each pass by its initial size.

        if (this.tickCount++ % this.tickRate == 0) {
            for (int i = 0, left = tasks.fastSize(); left > 0 && i < tasks.fastSize(); left--) {
                ITaskEntry entry = (ITaskEntry) tasks.getAt(i);
                Object nextEntry = (i + 1 < tasks.fastSize()) ? tasks.getAt(i + 1) : null;
                int beforeMod = tasks.modCount();
                EntityAIBase action = entry.liteoptimizer$getAction();
                if (entry.liteoptimizer$isUsing()) {
                    if ((!this.liteoptimizer$canUse(entry, executing) || !action.shouldContinueExecuting())
                            && entry.liteoptimizer$isUsing()) {
                        entry.liteoptimizer$setUsing(false);
                        action.resetTask();
                        executing.removeIdentity(entry);
                    }
                } else if (this.liteoptimizer$canUse(entry, executing) && action.shouldExecute()
                        && (tasks.modCount() == beforeMod || tasks.indexOfIdentity(entry) >= 0)) {
                    entry.liteoptimizer$setUsing(true);
                    action.startExecuting();
                    // Both callbacks may unregister the goal or install a replacement.
                    if (entry.liteoptimizer$isUsing()
                            && (tasks.modCount() == beforeMod || tasks.indexOfIdentity(entry) >= 0)) {
                        executing.addUnique(entry);
                    }
                }
                i = liteoptimizer$nextIndex(tasks, i, beforeMod, entry, nextEntry);
            }
        } else {
            for (int i = 0, left = executing.fastSize(); left > 0 && i < executing.fastSize(); left--) {
                ITaskEntry entry = (ITaskEntry) executing.getAt(i);
                Object nextEntry = (i + 1 < executing.fastSize()) ? executing.getAt(i + 1) : null;
                int beforeMod = executing.modCount();
                EntityAIBase action = entry.liteoptimizer$getAction();
                if (!action.shouldContinueExecuting() && entry.liteoptimizer$isUsing()) {
                    entry.liteoptimizer$setUsing(false);
                    action.resetTask();
                    if (i < executing.fastSize() && executing.getAt(i) == entry) {
                        executing.removeAt(i);
                    } else {
                        executing.removeIdentity(entry);
                    }
                }
                i = liteoptimizer$nextIndex(executing, i, beforeMod, entry, nextEntry);
            }
        }

        this.profiler.endSection();

        if (!executing.isEmpty()) {
            this.profiler.startSection("goalTick");
            for (int i = 0, left = executing.fastSize(); left > 0 && i < executing.fastSize(); left--) {
                ITaskEntry entry = (ITaskEntry) executing.getAt(i);
                Object nextEntry = (i + 1 < executing.fastSize()) ? executing.getAt(i + 1) : null;
                int beforeMod = executing.modCount();
                entry.liteoptimizer$getAction().updateTask();
                i = liteoptimizer$nextIndex(executing, i, beforeMod, entry, nextEntry);
            }
            this.profiler.endSection();
        }

        ci.cancel();
    }

    private static int liteoptimizer$nextIndex(FastTaskSet set, int i, int beforeMod, Object entry, Object nextEntry) {
        if (set.modCount() == beforeMod) {
            return i + 1;
        }
        int idx = set.indexOfIdentity(entry);
        if (idx >= 0) {
            return idx + 1;
        }
        if (nextEntry != null) {
            int nextIdx = set.indexOfIdentity(nextEntry);
            if (nextIdx >= 0) {
                return nextIdx;
            }
        }
        return i;
    }

    private boolean liteoptimizer$canUse(ITaskEntry taskEntry, FastTaskSet executing) {
        if (executing.isEmpty()) {
            return true;
        }
        int mutex = taskEntry.liteoptimizer$getAction().getMutexBits();
        if (this.isControlFlagDisabled(mutex)) {
            return false;
        }
        int priority = taskEntry.liteoptimizer$getPriority();
        for (int i = 0, left = executing.fastSize(); left > 0 && i < executing.fastSize(); left--) {
            ITaskEntry other = (ITaskEntry) executing.getAt(i);
            if (other == taskEntry) {
                i++;
                continue;
            }
            int beforeMod = executing.modCount();
            Object nextEntry = i + 1 < executing.fastSize() ? executing.getAt(i + 1) : null;
            EntityAIBase otherAction = other.liteoptimizer$getAction();
            if (priority >= other.liteoptimizer$getPriority()) {
                if ((mutex & otherAction.getMutexBits()) != 0) {
                    return false;
                }
            } else if (!otherAction.isInterruptible()) {
                return false;
            }
            i = liteoptimizer$nextIndex(executing, i, beforeMod, other, nextEntry);
        }
        return true;
    }
}
