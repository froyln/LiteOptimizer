package me.jellysquid.mods.sodium.client.gl.buffer;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

/**
 * Shared static {@code GL_ELEMENT_ARRAY_BUFFER} mapping quad vertices {@code 0..3} into two CCW
 * triangles {@code (0, 1, 2), (2, 3, 0)} so Sodium can submit {@code GL_TRIANGLES} via
 * {@code glMultiDrawElementsIndirect} instead of driver-emulated {@code GL_QUADS}.
 */
public final class SharedQuadIndexBuffer {
    private static final int INITIAL_QUADS = 16384;
    private static final int INDICES_PER_QUAD = 6;
    private static final int VERTICES_PER_QUAD = 4;

    private int bufferId;
    private int quadCapacity;

    public SharedQuadIndexBuffer() {
        this.bufferId = GL15.glGenBuffers();
        this.ensureCapacity(INITIAL_QUADS);
    }

    public int handle() {
        return this.bufferId;
    }

    public int getQuadCapacity() {
        return this.quadCapacity;
    }

    /** Ensures the shared EBO holds indices for at least {@code requiredQuads} quads. */
    public void ensureCapacity(int requiredQuads) {
        if (requiredQuads <= this.quadCapacity) {
            return;
        }
        int newCap = Math.max(INITIAL_QUADS, this.quadCapacity == 0 ? INITIAL_QUADS : this.quadCapacity);
        while (newCap > 0 && newCap < requiredQuads) {
            newCap <<= 1;
        }
        if (newCap <= 0) {
            newCap = requiredQuads;
        }
        ByteBuffer bytes = ByteBuffer.allocateDirect(newCap * INDICES_PER_QUAD * 4).order(ByteOrder.nativeOrder());
        IntBuffer ints = bytes.asIntBuffer();
        fillQuadIndices(ints, newCap);
        ints.flip();

        // Bind VAO 0 while mutating GL_ELEMENT_ARRAY_BUFFER so we never disturb any active VAO's binding.
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        GL30.glBindVertexArray(0);
        try {
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, this.bufferId);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, ints, GL15.GL_STATIC_DRAW);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        } finally {
            GL30.glBindVertexArray(prevVao);
        }
        this.quadCapacity = newCap;
    }

    /** Pure-Java helper filling {@code (0,1,2, 2,3,0)} patterns (unit-testable without GL). */
    public static void fillQuadIndices(IntBuffer dst, int quadCount) {
        for (int q = 0; q < quadCount; q++) {
            int base = q * VERTICES_PER_QUAD;
            dst.put(base);
            dst.put(base + 1);
            dst.put(base + 2);
            dst.put(base + 2);
            dst.put(base + 3);
            dst.put(base);
        }
    }

    public void delete() {
        if (this.bufferId != 0) {
            GL15.glDeleteBuffers(this.bufferId);
            this.bufferId = 0;
            this.quadCapacity = 0;
        }
    }
}
