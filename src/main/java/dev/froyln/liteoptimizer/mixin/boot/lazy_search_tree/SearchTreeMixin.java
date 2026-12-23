package dev.froyln.liteoptimizer.mixin.boot.lazy_search_tree;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.util.SearchTree;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Defers {@link SearchTree#recalculate} until the first {@link SearchTree#search} call and skips
 * redundant {@code index()} calls inside {@link SearchTree#add} (adapted from VintageFix, LGPL-3).
 *
 * <p>No anonymous inner classes here: LiteLoader's bundled Mixin 0.7.5 omits ASM's {@code Remapper}
 * needed by {@code InnerClassGenerator}.
 */
@Mixin(SearchTree.class)
public abstract class SearchTreeMixin<T> {
    /** Non-null ({@link Boolean#TRUE}) only while this thread is running a real lazy recalculate. */
    private static final ThreadLocal<Boolean> LITEOPT_ACTIVE = new ThreadLocal<Boolean>();

    private static final int LITEOPT_CLEAN = 0;
    private static final int LITEOPT_DIRTY = 1;
    private static final int LITEOPT_BUILDING = 2;

    private final AtomicInteger liteoptimizer$recalculateState = new AtomicInteger(LITEOPT_CLEAN);

    @Shadow
    public abstract void recalculate();

    @Redirect(
        method = "add",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/client/util/SearchTree;index(Ljava/lang/Object;)V")
    )
    private void liteoptimizer$skipEagerIndex(SearchTree<T> self, T element) {
        // recalculate() discards byName/byId and re-indexes every element from contents.
        this.liteoptimizer$recalculateState.set(LITEOPT_DIRTY);
    }

    @Inject(method = "recalculate", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$deferRecalculate(CallbackInfo ci) {
        if (LITEOPT_ACTIVE.get() == null) {
            this.liteoptimizer$recalculateState.set(LITEOPT_DIRTY);
            ci.cancel();
        } else {
            // Consume permission before indexing calls into mods. Nested invalidations must defer.
            LITEOPT_ACTIVE.remove();
        }
    }

    @Inject(method = "search", at = @At("HEAD"))
    private void liteoptimizer$ensureCalculated(String searchText, CallbackInfoReturnable<List<T>> cir) {
        // Searches seeing a build in progress must also wait for the rebuild lock.
        if (this.liteoptimizer$recalculateState.get() != LITEOPT_CLEAN) {
            synchronized (this) {
                if (this.liteoptimizer$recalculateState.compareAndSet(LITEOPT_DIRTY, LITEOPT_BUILDING)) {
                    try {
                        LITEOPT_ACTIVE.set(Boolean.TRUE);
                        this.recalculate();
                    } catch (Throwable failure) {
                        this.liteoptimizer$recalculateState.set(LITEOPT_DIRTY);
                        throw failure;
                    } finally {
                        LITEOPT_ACTIVE.remove();
                    }
                    // A concurrent recalculate changes BUILDING to DIRTY without taking this lock.
                    this.liteoptimizer$recalculateState.compareAndSet(LITEOPT_BUILDING, LITEOPT_CLEAN);
                }
            }
        }
    }
}
