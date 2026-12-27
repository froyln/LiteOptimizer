package me.jellysquid.mods.sodium.client.render.chunk.backends.multidraw;

import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.util.CompatMemoryUtil;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.MemoryUtil;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;

/**
 * Provides a fixed-size buffer which can be used to batch chunk section draw calls.
 */
public abstract class ChunkDrawCallBatcher extends StructBuffer {
    protected final int capacity;

    protected boolean isBuilding;
    protected int count;

    protected int arrayLength;

    protected final boolean indexed;

    protected ChunkDrawCallBatcher(int capacity, boolean indexed) {
        super(MathHelper.smallestEncompassingPowerOfTwo(capacity), indexed ? 20 : 16);

        this.capacity = capacity;
        this.indexed = indexed;
    }

    public static ChunkDrawCallBatcher create(int capacity) {
        return create(capacity, false);
    }

    public static ChunkDrawCallBatcher create(int capacity, boolean indexed) {
        return SodiumClientMod.isDirectMemoryAccessEnabled()
            ? new UnsafeChunkDrawCallBatcher(capacity, indexed)
            : new NioChunkDrawCallBatcher(capacity, indexed);
    }

    public boolean isIndexed() {
        return this.indexed;
    }

    public void begin() {
        this.isBuilding = true;
        this.count = 0;
        this.arrayLength = 0;

        this.buffer.limit(this.buffer.capacity());
    }

    public void end() {
        this.isBuilding = false;

        this.arrayLength = this.count * this.stride;
        this.buffer.limit(this.arrayLength);
        this.buffer.position(0);
    }

    public boolean isBuilding() {
        return this.isBuilding;
    }

    public abstract void addIndirectDrawCall(int first, int count, int baseInstance, int instanceCount);

    public int getCount() {
        return this.count;
    }
    
    public boolean isEmpty() {
        return this.count <= 0;
    }

    public static class UnsafeChunkDrawCallBatcher extends ChunkDrawCallBatcher {

        private final long basePointer;
        private long writePointer;

        public UnsafeChunkDrawCallBatcher(int capacity) {
            this(capacity, false);
        }

        public UnsafeChunkDrawCallBatcher(int capacity, boolean indexed) {
            super(capacity, indexed);

            this.basePointer = MemoryUtil.getAddress(this.buffer);
        }

        @Override
        public void begin() {
            super.begin();

            this.writePointer = this.basePointer;
        }

        @Override
        public void addIndirectDrawCall(int first, int count, int baseInstance, int instanceCount) {
            if (this.count++ >= this.capacity) {
                throw new BufferUnderflowException();
            }

            if (this.indexed) {
                int indexCount = (count >>> 2) * 6;
                CompatMemoryUtil.memPutInt(this.writePointer     , indexCount);    // Index Count
                CompatMemoryUtil.memPutInt(this.writePointer +  4, instanceCount); // Instance Count
                CompatMemoryUtil.memPutInt(this.writePointer +  8, 0);             // First Index
                CompatMemoryUtil.memPutInt(this.writePointer + 12, first);         // Base Vertex
                CompatMemoryUtil.memPutInt(this.writePointer + 16, baseInstance);  // Base Instance
            } else {
                CompatMemoryUtil.memPutInt(this.writePointer     , count);         // Vertex Count
                CompatMemoryUtil.memPutInt(this.writePointer +  4, instanceCount); // Instance Count
                CompatMemoryUtil.memPutInt(this.writePointer +  8, first);         // Vertex Start
                CompatMemoryUtil.memPutInt(this.writePointer + 12, baseInstance);  // Base Instance
            }

            this.writePointer += this.stride;
        }
    }

    public static class NioChunkDrawCallBatcher extends ChunkDrawCallBatcher {
        private int writeOffset;

        public NioChunkDrawCallBatcher(int capacity) {
            this(capacity, false);
        }

        public NioChunkDrawCallBatcher(int capacity, boolean indexed) {
            super(capacity, indexed);
        }

        @Override
        public void begin() {
            super.begin();

            this.writeOffset = 0;
        }

        @Override
        public void addIndirectDrawCall(int first, int count, int baseInstance, int instanceCount) {
            ByteBuffer buf = this.buffer;
            if (this.indexed) {
                int indexCount = (count >>> 2) * 6;
                buf.putInt(this.writeOffset     , indexCount);        // Index Count
                buf.putInt(this.writeOffset +  4, instanceCount);     // Instance Count
                buf.putInt(this.writeOffset +  8, 0);                 // First Index
                buf.putInt(this.writeOffset + 12, first);             // Base Vertex
                buf.putInt(this.writeOffset + 16, baseInstance);      // Base Instance
            } else {
                buf.putInt(this.writeOffset     , count);             // Vertex Count
                buf.putInt(this.writeOffset +  4, instanceCount);     // Instance Count
                buf.putInt(this.writeOffset +  8, first);             // Vertex Start
                buf.putInt(this.writeOffset + 12, baseInstance);      // Base Instance
            }

            this.writeOffset += this.stride;
            this.count++;
        }
    }

    public int getArrayLength() {
        return this.arrayLength;
    }

}
