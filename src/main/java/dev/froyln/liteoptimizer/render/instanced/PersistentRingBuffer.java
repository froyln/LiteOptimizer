package dev.froyln.liteoptimizer.render.instanced;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.ARBBufferStorage;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GLContext;
import org.lwjgl.opengl.GLSync;

/**
 * Triple-buffered GL44 / ARB_buffer_storage persistent-coherent mapped ring buffer with
 * GL32 fence synchronization. Eliminates per-frame {@code glBufferData}/{@code glBufferSubData}
 * orphaning and driver staging copies for streaming instance, uniform, upload, and indirect buffers.
 */
public final class PersistentRingBuffer {
    public static final int SLICES = 3;
    private static final int STORAGE_FLAGS = GL30.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
    private static final long WAIT_TIMEOUT_NS = 1_000_000_000L;
    private static final int MAX_WAIT_RETRIES = 5;
    private static final Logger LOG = LogManager.getLogger("LiteOptimizer");

    private static boolean probed;
    private static boolean supported;
    private static boolean useCore44;

    private final int glTarget;
    private final RingTracker tracker;
    private final GLSync[] fences = new GLSync[SLICES];
    private final ByteBuffer[] sliceViews = new ByteBuffer[SLICES];

    private int bufferId;
    private ByteBuffer mapped;
    private boolean failed;

    public PersistentRingBuffer(int glTarget, int alignmentBytes, int initialSliceBytes) {
        this.glTarget = glTarget;
        this.tracker = new RingTracker(alignmentBytes, initialSliceBytes);
    }

    public static boolean isSupported() {
        if (!probed) {
            probed = true;
            try {
                ContextCapabilities caps = GLContext.getCapabilities();
                boolean hasCore = caps.OpenGL44 && caps.OpenGL32;
                boolean hasArb = caps.GL_ARB_buffer_storage && caps.OpenGL32;
                useCore44 = hasCore;
                supported = hasCore || hasArb;
                if (supported) {
                    LOG.info("[LiteOptimizer] persistent_ring_buffers: active ({} persistent-coherent triple-buffered ring)",
                        hasCore ? "GL44" : "ARB_buffer_storage");
                } else {
                    LOG.info("[LiteOptimizer] persistent_ring_buffers: unavailable (GL44/ARB_buffer_storage or GL32 missing); using STREAM_DRAW fallback");
                }
            } catch (Throwable t) {
                supported = false;
                LOG.warn("[LiteOptimizer] persistent_ring_buffers: capability probe failed; using fallback", t);
            }
        }
        return supported;
    }

    public int getBufferId() {
        return this.bufferId;
    }

    public int getVersion() {
        return this.tracker.getVersion();
    }

    public int getAlignment() {
        return this.tracker.getAlignment();
    }

    public int getSliceBytes() {
        return this.tracker.getSliceBytes();
    }

    public int getCurrentSliceOffset() {
        return this.tracker.getCurrentSliceOffset();
    }

    public int getActiveSliceIndex() {
        return this.tracker.getActiveSlice();
    }

    public boolean isFailed() {
        return this.failed;
    }

    /**
     * Acquires the next aligned slice large enough for {@code requiredBytes}, waiting only on the
     * fence for that specific slice (2 frames old in steady state). Returns {@code null} if
     * allocation/mapping fails so callers can fall back cleanly to mutable buffers.
     */
    public ByteBuffer acquireSlice(int requiredBytes) {
        if (this.failed || requiredBytes <= 0 || !isSupported()) {
            return null;
        }
        if (this.bufferId == 0 || this.mapped == null || requiredBytes > this.tracker.getSliceBytes()) {
            int newSlice = this.tracker.computeNextSliceBytes(requiredBytes);
            if (!allocateStorage(newSlice)) {
                return null;
            }
            this.tracker.onAllocated(newSlice);
        } else {
            int nextSlice = this.tracker.advanceSlice();
            waitFence(nextSlice);
        }

        int slice = this.tracker.getActiveSlice();
        ByteBuffer view = this.sliceViews[slice];
        view.clear();
        view.limit(requiredBytes);
        return view;
    }

    /** Records a GPU completion fence for the currently active slice after issuing draw/copy commands. */
    public void signalSliceDrawn() {
        if (this.bufferId == 0) {
            return;
        }
        int slice = this.tracker.getActiveSlice();
        deleteFence(slice);
        this.fences[slice] = GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        this.tracker.recordSignal();
    }

    /** Re-acquires the active slice's view starting at offset 0 (used if caller writes in chunks). */
    public ByteBuffer sliceView(int offsetInSlice, int length) {
        ByteBuffer view = this.sliceViews[this.tracker.getActiveSlice()];
        view.clear();
        view.position(offsetInSlice);
        view.limit(offsetInSlice + length);
        return view;
    }

    private boolean allocateStorage(int newSliceBytes) {
        disposeGl();
        long totalBytes = (long) newSliceBytes * (long) SLICES;
        if (totalBytes <= 0L || totalBytes > (long) Integer.MAX_VALUE) {
            this.failed = true;
            return false;
        }
        int prevBinding = getCurrentBinding();
        int buf = GL15.glGenBuffers();
        try {
            GL15.glBindBuffer(this.glTarget, buf);
            if (useCore44) {
                GL44.glBufferStorage(this.glTarget, totalBytes, STORAGE_FLAGS);
            } else {
                ARBBufferStorage.glBufferStorage(this.glTarget, totalBytes, STORAGE_FLAGS);
            }
            ByteBuffer map = GL30.glMapBufferRange(this.glTarget, 0L, totalBytes, STORAGE_FLAGS, null);
            if (map == null) {
                GL15.glDeleteBuffers(buf);
                this.failed = true;
                LOG.warn("[LiteOptimizer] persistent_ring_buffers: glMapBufferRange returned null; falling back");
                return false;
            }
            map.order(ByteOrder.nativeOrder());
            this.bufferId = buf;
            this.mapped = map;
            for (int i = 0; i < SLICES; i++) {
                int start = i * newSliceBytes;
                ByteBuffer dup = map.duplicate();
                dup.position(start);
                dup.limit(start + newSliceBytes);
                ByteBuffer sliced = dup.slice();
                sliced.order(ByteOrder.nativeOrder());
                this.sliceViews[i] = sliced;
            }
            return true;
        } catch (Throwable t) {
            GL15.glDeleteBuffers(buf);
            this.failed = true;
            LOG.warn("[LiteOptimizer] persistent_ring_buffers: allocation failed; falling back", t);
            return false;
        } finally {
            GL15.glBindBuffer(this.glTarget, prevBinding);
        }
    }

    private int getCurrentBinding() {
        switch (this.glTarget) {
            case GL15.GL_ARRAY_BUFFER:
                return GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
            case GL40.GL_DRAW_INDIRECT_BUFFER:
                return GL11.glGetInteger(GL40.GL_DRAW_INDIRECT_BUFFER_BINDING);
            case GL31.GL_COPY_READ_BUFFER:
                return GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER);
            default:
                return 0;
        }
    }

    private void waitFence(int slice) {
        GLSync sync = this.fences[slice];
        if (sync == null) {
            return;
        }
        try {
            int retries = 0;
            while (retries < MAX_WAIT_RETRIES) {
                int res = GL32.glClientWaitSync(sync, GL32.GL_SYNC_FLUSH_COMMANDS_BIT, WAIT_TIMEOUT_NS);
                if (res == GL32.GL_ALREADY_SIGNALED || res == GL32.GL_CONDITION_SATISFIED || res == GL32.GL_WAIT_FAILED) {
                    break;
                }
                retries++;
            }
        } finally {
            deleteFence(slice);
            this.tracker.recordWait();
        }
    }

    private void deleteFence(int slice) {
        GLSync sync = this.fences[slice];
        if (sync != null) {
            this.fences[slice] = null;
            GL32.glDeleteSync(sync);
        }
    }

    private void disposeGl() {
        for (int i = 0; i < SLICES; i++) {
            deleteFence(i);
            this.sliceViews[i] = null;
        }
        if (this.bufferId != 0) {
            int prevBinding = getCurrentBinding();
            int oldId = this.bufferId;
            this.bufferId = 0;
            this.mapped = null;
            GL15.glBindBuffer(this.glTarget, oldId);
            GL15.glUnmapBuffer(this.glTarget);
            GL15.glBindBuffer(this.glTarget, prevBinding);
            GL15.glDeleteBuffers(oldId);
        }
    }

    public void dispose() {
        disposeGl();
    }

    /** Pure-Java ring state machine (unit-testable without an OpenGL context). */
    public static final class RingTracker {
        private final int alignmentBytes;
        private int sliceBytes;
        private int totalBytes;
        private int activeSlice;
        private int version;
        private int waitCount;
        private int signalCount;

        public RingTracker(int alignmentBytes, int initialSliceBytes) {
            if (alignmentBytes <= 0) {
                throw new IllegalArgumentException("alignmentBytes must be > 0");
            }
            this.alignmentBytes = alignmentBytes;
            this.sliceBytes = alignUp(Math.max(initialSliceBytes, alignmentBytes), alignmentBytes);
            this.totalBytes = this.sliceBytes * SLICES;
        }

        public static int alignUp(int bytes, int alignment) {
            int rem = bytes % alignment;
            return rem == 0 ? bytes : bytes + (alignment - rem);
        }

        public int computeNextSliceBytes(int requiredBytes) {
            int size = Math.max(this.sliceBytes, requiredBytes);
            int pow2 = 1;
            while (pow2 > 0 && pow2 < size) {
                pow2 <<= 1;
            }
            int chosen = (pow2 > 0) ? pow2 : size;
            return alignUp(chosen, this.alignmentBytes);
        }

        public void onAllocated(int newSliceBytes) {
            this.sliceBytes = alignUp(newSliceBytes, this.alignmentBytes);
            this.totalBytes = this.sliceBytes * SLICES;
            this.activeSlice = 0;
            this.version++;
        }

        public int advanceSlice() {
            this.activeSlice = (this.activeSlice + 1) % SLICES;
            return this.activeSlice;
        }

        public int getAlignment() {
            return this.alignmentBytes;
        }

        public int getSliceBytes() {
            return this.sliceBytes;
        }

        public int getTotalBytes() {
            return this.totalBytes;
        }

        public int getActiveSlice() {
            return this.activeSlice;
        }

        public int getCurrentSliceOffset() {
            return this.activeSlice * this.sliceBytes;
        }

        public int getVersion() {
            return this.version;
        }

        public void recordSignal() {
            this.signalCount++;
        }

        public void recordWait() {
            this.waitCount++;
        }

        public int getSignalCount() {
            return this.signalCount;
        }

        public int getWaitCount() {
            return this.waitCount;
        }
    }
}
