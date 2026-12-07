package dev.froyln.liteoptimizer.memory;

import java.util.Arrays;
import java.util.HashMap;
import java.util.function.Supplier;

import dev.froyln.liteoptimizer.config.Config;
import net.minecraft.client.renderer.block.model.BakedQuad;

/**
 * Helper for memory/baked_quad_dedup. Lives only while ModelBakery.setupModelRegistry runs: every
 * quad FaceBakery bakes is replaced by the first quad with the same vertex data, tint, face and
 * sprite. BakedQuad is immutable in vanilla (every reader copies vertexData), so sharing one
 * instance across models cannot change what is rendered.
 */
public final class BakedQuadDedup {
    private static final ThreadLocal<Bake> ACTIVE = new ThreadLocal<>();

    private BakedQuadDedup() {}

    public static <T> T duringBake(Supplier<T> bake) {
        try (Bake scope = new Bake()) {
            ACTIVE.set(scope);
            return bake.get();
        }
    }

    public static BakedQuad intern(BakedQuad quad) {
        Bake bake = ACTIVE.get();
        if (bake == null || quad.getClass() != BakedQuad.class) {
            return quad;  // subclasses (BakedQuadRetextured) carry extra state — leave them alone
        }
        bake.seen++;
        Key key = new Key(quad);
        BakedQuad canonical = bake.quads.putIfAbsent(key, quad);
        return canonical == null ? quad : canonical;
    }

    private static final class Bake implements AutoCloseable {
        private final Bake previous = ACTIVE.get();
        private final HashMap<Key, BakedQuad> quads = new HashMap<>(1 << 14);
        private int seen;

        @Override
        public void close() {
            if (previous == null) {
                ACTIVE.remove();
            } else {
                ACTIVE.set(previous);
            }
            if (seen > 0) {
                int unique = quads.size();
                Config.LOG.info("baked_quad_dedup: {} quads baked, {} unique ({} shared)", seen, unique, seen - unique);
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
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof Key)) return false;
            BakedQuad a = quad, b = ((Key) o).quad;
            return a.getTintIndex() == b.getTintIndex()
                && a.getFace() == b.getFace()
                && a.getSprite() == b.getSprite()
                && Arrays.equals(a.getVertexData(), b.getVertexData());
        }
    }
}
