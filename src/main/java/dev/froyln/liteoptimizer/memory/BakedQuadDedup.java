package dev.froyln.liteoptimizer.memory;

import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import dev.froyln.liteoptimizer.config.Config;
import net.minecraft.client.renderer.block.model.BakedQuad;

/**
 * Helper for memory/baked_quad_dedup. Lives only while ModelBakery.setupModelRegistry runs: every
 * quad FaceBakery bakes is replaced by the first quad with the same vertex data, tint, face and
 * sprite. BakedQuad is immutable in vanilla (every reader copies vertexData), so sharing one
 * instance across models cannot change what is rendered.
 *
 * <p>Scoped via {@link ThreadLocal} so unrelated background threads are never affected while
 * {@code ParallelModelBaker} worker threads explicitly inherit the calling thread's concurrent
 * bake scope through {@link #currentScope()} and {@link #attachScope(Object)}.
 */
public final class BakedQuadDedup {
    private static final ThreadLocal<Bake> ACTIVE = new ThreadLocal<Bake>();

    private BakedQuadDedup() {
    }

    public static <T> T duringBake(Supplier<T> bake) {
        Bake previous = ACTIVE.get();
        Bake scope = new Bake();
        ACTIVE.set(scope);
        try {
            return bake.get();
        } finally {
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
            scope.logSummary();
        }
    }

    /** Returns the calling thread's active bake scope token, or {@code null} outside baking. */
    public static Object currentScope() {
        return ACTIVE.get();
    }

    /** Attaches a parent bake scope on a worker thread; pass the returned token to {@link #detachScope(Object)}. */
    public static Object attachScope(Object scope) {
        Bake previous = ACTIVE.get();
        if (scope instanceof Bake) {
            ACTIVE.set((Bake) scope);
        } else if (scope == null) {
            ACTIVE.remove();
        }
        return previous;
    }

    /** Restores the worker thread's previous bake scope token. */
    public static void detachScope(Object previousToken) {
        if (previousToken instanceof Bake) {
            ACTIVE.set((Bake) previousToken);
        } else {
            ACTIVE.remove();
        }
    }

    public static BakedQuad intern(BakedQuad quad) {
        Bake bake = ACTIVE.get();
        if (bake == null || quad == null || quad.getClass() != BakedQuad.class) {
            return quad;  // subclasses (BakedQuadRetextured) carry extra state — leave them alone
        }
        bake.seen.incrementAndGet();
        Key key = new Key(quad);
        BakedQuad canonical = bake.quads.putIfAbsent(key, quad);
        return canonical == null ? quad : canonical;
    }

    private static final class Bake {
        private final ConcurrentHashMap<Key, BakedQuad> quads = new ConcurrentHashMap<Key, BakedQuad>(1 << 14);
        private final AtomicInteger seen = new AtomicInteger();

        void logSummary() {
            int total = this.seen.get();
            if (total > 0) {
                int unique = this.quads.size();
                Config.LOG.info("baked_quad_dedup: {} quads baked, {} unique ({} shared)", total, unique, total - unique);
            }
        }
    }

    private static final class Key {
        private final BakedQuad quad;
        private final int hash;

        Key(BakedQuad quad) {
            this.quad = quad;
            int h = Arrays.hashCode(quad.getVertexData());
            h = h * 31 + quad.getTintIndex();
            h = h * 31 + quad.getFace().ordinal();
            h = h * 31 + System.identityHashCode(quad.getSprite());
            this.hash = h;
        }

        @Override
        public int hashCode() {
            return this.hash;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Key)) {
                return false;
            }
            BakedQuad a = this.quad;
            BakedQuad b = ((Key) o).quad;
            return a.getTintIndex() == b.getTintIndex()
                && a.getFace() == b.getFace()
                && a.getSprite() == b.getSprite()
                && Arrays.equals(a.getVertexData(), b.getVertexData());
        }
    }
}
