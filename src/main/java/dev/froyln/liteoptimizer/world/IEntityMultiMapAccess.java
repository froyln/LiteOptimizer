package dev.froyln.liteoptimizer.world;

import java.util.List;

/**
 * Allocation-free access bridge for {@code ClassInheritanceMultiMap} used by
 * {@code world/high_entity_tick} chunk entity queries.
 */
public interface IEntityMultiMapAccess {
    boolean liteoptimizer$isEmptyFast();

    List<?> liteoptimizer$getRawValues();

    <S> List<S> liteoptimizer$getRawListByClass(Class<S> clazz);
}
