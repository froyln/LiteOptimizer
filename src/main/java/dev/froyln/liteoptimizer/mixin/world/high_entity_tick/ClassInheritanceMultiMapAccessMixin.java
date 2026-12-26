package dev.froyln.liteoptimizer.mixin.world.high_entity_tick;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import net.minecraft.util.ClassInheritanceMultiMap;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.froyln.liteoptimizer.world.IEntityMultiMapAccess;

@Mixin(ClassInheritanceMultiMap.class)
public abstract class ClassInheritanceMultiMapAccessMixin<T> implements IEntityMultiMapAccess {
    @Shadow @Final private Map<Class<?>, List<T>> map;
    @Shadow @Final private Class<T> baseClass;
    @Shadow @Final private List<T> values;

    @Shadow protected abstract Class<?> initializeClassLookup(Class<?> clazz);

    @Override
    public boolean liteoptimizer$isEmptyFast() {
        return this.values.isEmpty();
    }

    @Override
    public List<?> liteoptimizer$getRawValues() {
        return this.values;
    }

    @Override
    @SuppressWarnings("unchecked")
    public <S> List<S> liteoptimizer$getRawListByClass(Class<S> clazz) {
        if (this.values.isEmpty()) {
            if (!this.baseClass.isAssignableFrom(clazz)) {
                throw new IllegalArgumentException("Don't know how to search for " + clazz);
            }
            return Collections.emptyList();
        }
        List<?> list = this.map.get(this.initializeClassLookup(clazz));
        return list == null ? Collections.<S>emptyList() : (List<S>) list;
    }
}
