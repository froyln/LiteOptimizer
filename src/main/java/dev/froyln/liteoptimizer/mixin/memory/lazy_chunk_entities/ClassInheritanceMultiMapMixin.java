package dev.froyln.liteoptimizer.mixin.memory.lazy_chunk_entities;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.common.collect.Sets;

import net.minecraft.util.ClassInheritanceMultiMap;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lazily allocates {@link ClassInheritanceMultiMap} backing collections so empty chunk sections
 * retain zero {@code HashMap}, {@code IdentityHashSet}, or {@code ArrayList} instances and avoid
 * eagerly iterating {@code ALL_KNOWN} on construction.
 */
@Mixin(ClassInheritanceMultiMap.class)
public abstract class ClassInheritanceMultiMapMixin<T> {
    @Shadow @Final
    private static Set<Class<?>> ALL_KNOWN;

    @Shadow @Mutable @Final
    private Map<Class<?>, List<T>> map;

    @Shadow @Mutable @Final
    private Set<Class<?>> knownKeys;

    @Shadow @Final
    private Class<T> baseClass;

    @Shadow @Mutable @Final
    private List<T> values;

    @Unique
    private boolean liteoptimizer$initialized;

    @Redirect(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/common/collect/Maps;newHashMap()Ljava/util/HashMap;"
        )
    )
    private HashMap<Class<?>, List<T>> liteoptimizer$deferMap() {
        return null;
    }

    @Redirect(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/common/collect/Sets;newIdentityHashSet()Ljava/util/Set;"
        )
    )
    private Set<Class<?>> liteoptimizer$deferKnownKeys() {
        return null;
    }

    @Redirect(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Lcom/google/common/collect/Lists;newArrayList()Ljava/util/ArrayList;"
        )
    )
    private ArrayList<T> liteoptimizer$deferValues() {
        return null;
    }

    @Redirect(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/Set;add(Ljava/lang/Object;)Z"
        )
    )
    private boolean liteoptimizer$skipInitialAdd(Set<Class<?>> set, Object element) {
        return false;
    }

    @Redirect(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"
        )
    )
    private Object liteoptimizer$skipInitialPut(Map<Class<?>, List<T>> map, Object key, Object value) {
        return null;
    }

    @Redirect(
        method = "<init>",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/Set;iterator()Ljava/util/Iterator;"
        )
    )
    private Iterator<Class<?>> liteoptimizer$skipInitialKnownIteration(Set<Class<?>> set) {
        return Collections.emptyIterator();
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void liteoptimizer$assignEmptyDefaults(Class<T> baseClassIn, CallbackInfo ci) {
        this.map = Collections.emptyMap();
        this.knownKeys = Collections.emptySet();
        this.values = Collections.emptyList();
    }

    @Unique
    private void liteoptimizer$ensureInitialized() {
        if (!this.liteoptimizer$initialized) {
            this.liteoptimizer$initialized = true;
            this.values = new ArrayList<T>(4);
            this.map = new HashMap<Class<?>, List<T>>(4);
            this.knownKeys = Sets.newIdentityHashSet();
            this.knownKeys.add(this.baseClass);
            this.map.put(this.baseClass, this.values);
        }
    }

    @Redirect(
        method = "createLookup",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/Set;add(Ljava/lang/Object;)Z",
            ordinal = 0
        )
    )
    private boolean liteoptimizer$syncAllKnownAdd(Set<Class<?>> set, Object element) {
        synchronized (ALL_KNOWN) {
            return set.add((Class<?>) element);
        }
    }

    @Inject(method = "createLookup", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$deferCreateLookup(Class<?> clazz, CallbackInfo ci) {
        if (!this.liteoptimizer$initialized) {
            synchronized (ALL_KNOWN) {
                ALL_KNOWN.add(clazz);
            }
            ci.cancel();
        }
    }

    @Inject(method = "initializeClassLookup", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$emptyInitializeLookup(Class<?> clazz, CallbackInfoReturnable<Class<?>> cir) {
        if (!this.liteoptimizer$initialized) {
            if (!this.baseClass.isAssignableFrom(clazz)) {
                throw new IllegalArgumentException("Don't know how to search for " + clazz);
            }
            cir.setReturnValue(clazz);
        }
    }

    @Inject(method = "add", at = @At("HEAD"))
    private void liteoptimizer$initOnAdd(T element, CallbackInfoReturnable<Boolean> cir) {
        this.liteoptimizer$ensureInitialized();
    }

    @Inject(method = "remove", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$emptyRemove(Object element, CallbackInfoReturnable<Boolean> cir) {
        if (!this.liteoptimizer$initialized) {
            if (element == null) {
                throw new NullPointerException();
            }
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "contains", at = @At("HEAD"), cancellable = true)
    private void liteoptimizer$emptyContains(Object element, CallbackInfoReturnable<Boolean> cir) {
        if (!this.liteoptimizer$initialized) {
            if (element == null) {
                throw new NullPointerException();
            }
            if (!this.baseClass.isAssignableFrom(element.getClass())) {
                throw new IllegalArgumentException("Don't know how to search for " + element.getClass());
            }
            cir.setReturnValue(false);
        }
    }
}
