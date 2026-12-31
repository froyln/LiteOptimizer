package dev.froyln.liteoptimizer.memory;

import java.lang.ref.PhantomReference;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Pure-Java {@link PhantomReference} tracker for OpenGL object handles (GpuTape-style VRAM leak
 * prevention). Handles whose owner is garbage-collected without an explicit GL delete are queued
 * and freed later on the OpenGL render thread via {@link #drain(Releaser)}.
 */
public final class GpuResourceTracker {
    public static final int KIND_TEXTURE = 1;
    public static final int KIND_VBO = 2;
    public static final int KIND_FBO = 3;
    public static final int KIND_RBO = 4;

    public interface Releaser {
        void release(int kind, int id);
    }

    public static final class Handle extends PhantomReference<Object> {
        final int kind;
        volatile int id;

        Handle(Object owner, ReferenceQueue<Object> queue, int kind, int id) {
            super(owner, queue);
            this.kind = kind;
            this.id = id;
        }
    }

    private static final ReferenceQueue<Object> QUEUE = new ReferenceQueue<Object>();
    private static final ConcurrentHashMap<Long, Handle> LIVE = new ConcurrentHashMap<Long, Handle>();

    private GpuResourceTracker() {
    }

    public static Handle track(Object owner, int kind, int id) {
        if (owner == null || id <= 0) {
            return null;
        }
        Handle h = new Handle(owner, QUEUE, kind, id);
        disarm(LIVE.put(key(kind, id), h));
        return h;
    }

    /**
     * The driver just deleted or handed out this ID, so whoever was tracked with it no longer owns it.
     * Without this, a texture deleted behind its owner's back would later take its successor down with it.
     */
    public static void forget(int kind, int id) {
        if (id > 0) {
            disarm(LIVE.remove(key(kind, id)));
        }
    }

    private static Long key(int kind, int id) {
        return Long.valueOf((long) kind << 32 | id);
    }

    private static void disarm(Handle handle) {
        if (handle != null) {
            handle.id = -1;
            handle.clear();
        }
    }

    /** Marks a handle as already freed so a reused GL integer ID is never double-deleted. */
    public static void cancel(Handle handle) {
        if (handle == null) {
            return;
        }
        LIVE.remove(key(handle.kind, handle.id), handle);
        disarm(handle);
    }

    /** Drains all GC'd orphaned handles on the caller's thread (must be the GL render thread). */
    public static int drain(Releaser releaser) {
        Reference<?> ref = QUEUE.poll();
        if (ref == null) {
            return 0;
        }
        int freed = 0;
        do {
            Handle h = (Handle) ref;
            int id = h.id;
            LIVE.remove(key(h.kind, id), h);
            h.id = -1;
            if (id > 0) {
                releaser.release(h.kind, id);
                freed++;
            }
            h.clear();
            ref = QUEUE.poll();
        } while (ref != null);
        return freed;
    }

    /** Pure-Java self-check. */
    public static void main(String[] args) throws Exception {
        assert track(new Object(), KIND_TEXTURE, 0) == null && track(new Object(), KIND_TEXTURE, -1) == null : "invalid GL handles must be ignored";
        Object leaked = new Object();
        Object properlyDeleted = new Object();
        Handle hLeaked = track(leaked, KIND_TEXTURE, 42);
        Handle hDeleted = track(properlyDeleted, KIND_VBO, 99);
        assert hLeaked != null && hDeleted != null;
        cancel(hDeleted);

        leaked = null;
        properlyDeleted = null;
        final int[] freedCount = new int[1];
        final int[] lastId = new int[] { -1 };
        final int[] lastKind = new int[] { -1 };

        Releaser releaser = new Releaser() {
            @Override
            public void release(int kind, int id) {
                freedCount[0]++;
                lastKind[0] = kind;
                lastId[0] = id;
            }
        };

        for (int i = 0; i < 40 && freedCount[0] == 0; i++) {
            System.gc();
            Thread.sleep(10L);
            drain(releaser);
        }
        assert freedCount[0] == 1 : "expected exactly 1 leaked handle freed, got " + freedCount[0];
        assert lastKind[0] == KIND_TEXTURE && lastId[0] == 42 : "wrong handle freed: " + lastKind[0] + "/" + lastId[0];
        System.out.println("GpuResourceTracker self-check OK");
    }
}
