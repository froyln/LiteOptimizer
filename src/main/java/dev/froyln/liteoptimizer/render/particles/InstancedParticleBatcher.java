package dev.froyln.liteoptimizer.render.particles;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import dev.froyln.liteoptimizer.render.instanced.PersistentRingBuffer;
import net.minecraft.util.math.Vec3d;

/**
 * Compact 44-byte-per-particle GPU instancing batcher ({@code GL31.glDrawArraysInstanced} +
 * optional {@link PersistentRingBuffer}). Cuts particle CPU→GPU bandwidth ~2.5×–3.5× while
 * matching vanilla 1.12.2 billboard orientation, quaternion angle rotation, colors, and lightmap.
 */
public final class InstancedParticleBatcher {
    public static final int INSTANCE_STRIDE = 44; // pos(12) + scale,angle(8) + uv(16) + rgba(4) + light(4)
    private static final int INITIAL_INSTANCES = 1024;
    private static final float[] CORNER_VERTS = new float[] {
        // aCorner.x, aCorner.y, aUvMix.x, aUvMix.y
        -1.0F, -1.0F, 1.0F, 1.0F, // v0: maxU, maxV
        -1.0F,  1.0F, 1.0F, 0.0F, // v1: maxU, minV
         1.0F,  1.0F, 0.0F, 0.0F, // v2: minU, minV
         1.0F,  1.0F, 0.0F, 0.0F, // v2
         1.0F, -1.0F, 0.0F, 1.0F, // v3: minU, maxV
        -1.0F, -1.0F, 1.0F, 1.0F  // v0
    };

    private static boolean capturing;
    private static float curRotX, curRotZ, curRotYZ, curRotXY, curRotXZ;
    private static float curCamX, curCamY, curCamZ;
    private static int count;
    private static ByteBuffer cpuBuf = ByteBuffer.allocateDirect(INITIAL_INSTANCES * INSTANCE_STRIDE).order(ByteOrder.nativeOrder());

    private static int vaoId;
    private static int cornerVboId;
    private static int instanceVboId;
    private static int boundInstBufId;
    private static int boundInstRingVer = -1;
    private static PersistentRingBuffer instanceRing;

    private InstancedParticleBatcher() {
    }

    public static boolean tryBeginLayer(float rotX, float rotZ, float rotYZ, float rotXY, float rotXZ, Vec3d camViewDir) {
        count = 0;
        cpuBuf.clear();
        if (EntityShadowBatcher.isKorisShaderOrShadowActive() || !InstancedParticleShader.isAvailable()) {
            capturing = false;
            return false;
        }
        curRotX = rotX;
        curRotZ = rotZ;
        curRotYZ = rotYZ;
        curRotXY = rotXY;
        curRotXZ = rotXZ;
        if (camViewDir != null) {
            curCamX = (float) camViewDir.x;
            curCamY = (float) camViewDir.y;
            curCamZ = (float) camViewDir.z;
        } else {
            curCamX = 0.0F;
            curCamY = 0.0F;
            curCamZ = 0.0F;
        }
        capturing = true;
        return true;
    }

    public static void beginForTest() {
        count = 0;
        cpuBuf.clear();
        capturing = true;
    }

    public static boolean isCapturing() {
        return capturing;
    }

    public static int getCount() {
        return count;
    }

    public static ByteBuffer getCpuBufferForTest() {
        ByteBuffer dup = cpuBuf.duplicate().order(ByteOrder.nativeOrder());
        dup.position(0);
        dup.limit(count * INSTANCE_STRIDE);
        return dup;
    }

    public static void append(
            float minU, float maxU, float minV, float maxV,
            float scale, float cx, float cy, float cz,
            int brightness, float angle,
            float r, float g, float b, float a) {
        int off = count * INSTANCE_STRIDE;
        if (off + INSTANCE_STRIDE > cpuBuf.capacity()) {
            int newCap = Math.max(cpuBuf.capacity() << 1, off + INSTANCE_STRIDE);
            ByteBuffer grown = ByteBuffer.allocateDirect(newCap).order(ByteOrder.nativeOrder());
            cpuBuf.position(0);
            cpuBuf.limit(off);
            grown.put(cpuBuf);
            cpuBuf = grown;
        }
        putInstance(cpuBuf, off, minU, maxU, minV, maxV, scale, cx, cy, cz, brightness, angle, r, g, b, a);
        count++;
    }

    public static void putInstance(
            ByteBuffer dst, int off,
            float minU, float maxU, float minV, float maxV,
            float scale, float cx, float cy, float cz,
            int brightness, float angle,
            float r, float g, float b, float a) {
        dst.putFloat(off, cx);
        dst.putFloat(off + 4, cy);
        dst.putFloat(off + 8, cz);
        dst.putFloat(off + 12, scale);
        dst.putFloat(off + 16, angle);
        dst.putFloat(off + 20, minU);
        dst.putFloat(off + 24, maxU);
        dst.putFloat(off + 28, minV);
        dst.putFloat(off + 32, maxV);
        int ir = ((int) (r * 255.0F)) & 0xFF;
        int ig = ((int) (g * 255.0F)) & 0xFF;
        int ib = ((int) (b * 255.0F)) & 0xFF;
        int ia = ((int) (a * 255.0F)) & 0xFF;
        dst.putInt(off + 36, (ia << 24) | (ib << 16) | (ig << 8) | ir);
        // Little-endian int brightness = (skyLight << 16) | blockLight => two unsigned shorts (block, sky).
        dst.putShort(off + 40, (short) (brightness & 0xFFFF));
        dst.putShort(off + 42, (short) ((brightness >>> 16) & 0xFFFF));
    }

    /** Pure-Java reference vertex expansion matching {@link InstancedParticleShader} (for unit tests). */
    public static float[] expandCornerForTest(
            int cornerIdx, float cx, float cy, float cz, float scale, float angle,
            float minU, float maxU, float minV, float maxV,
            float rotX, float rotZ, float rotYZ, float rotXY, float rotXZ,
            float camDirX, float camDirY, float camDirZ) {
        int base = cornerIdx * 4;
        float ax = CORNER_VERTS[base];
        float ay = CORNER_VERTS[base + 1];
        float um = CORNER_VERTS[base + 2];
        float vm = CORNER_VERTS[base + 3];
        double ox = (double) (rotX * ax + rotXY * ay) * (double) scale;
        double oy = (double) (rotZ * ay) * (double) scale;
        double oz = (double) (rotYZ * ax + rotXZ * ay) * (double) scale;
        if (angle != 0.0F) {
            float half = angle * 0.5F;
            float w = (float) Math.cos(half);
            float sh = (float) Math.sin(half);
            double qx = (double) (sh * camDirX);
            double qy = (double) (sh * camDirY);
            double qz = (double) (sh * camDirZ);
            double w2q2 = (double) (w * w) - (qx * qx + qy * qy + qz * qz);
            double tw = 2.0D * (double) w;
            double d = 2.0D * (ox * qx + oy * qy + oz * qz);
            double rx = qx * d + ox * w2q2 + (qy * oz - qz * oy) * tw;
            double ry = qy * d + oy * w2q2 + (qz * ox - qx * oz) * tw;
            double rz = qz * d + oz * w2q2 + (qx * oy - qy * ox) * tw;
            ox = rx; oy = ry; oz = rz;
        }
        float u = minU + (maxU - minU) * um;
        float v = minV + (maxV - minV) * vm;
        return new float[] { (float) ((double) cx + ox), (float) ((double) cy + oy), (float) ((double) cz + oz), u, v };
    }

    public static void flush() {
        if (!capturing || count <= 0) {
            return;
        }
        int instCount = count;
        int bytes = instCount * INSTANCE_STRIDE;
        boolean useRing = Config.isActive(Option.PERSISTENT_RING_BUFFERS) && PersistentRingBuffer.isSupported();
        boolean usingRing = false;
        long baseOffset = 0L;

        if (useRing) {
            if (instanceRing == null) {
                instanceRing = new PersistentRingBuffer(GL15.GL_ARRAY_BUFFER, INSTANCE_STRIDE, INITIAL_INSTANCES * INSTANCE_STRIDE);
            }
            if (!instanceRing.isFailed()) {
                ByteBuffer slice = instanceRing.acquireSlice(bytes);
                if (slice != null) {
                    cpuBuf.position(0);
                    cpuBuf.limit(bytes);
                    slice.put(cpuBuf);
                    usingRing = true;
                    baseOffset = instanceRing.getCurrentSliceOffset();
                }
            }
        }

        int prevProg = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        int prevVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
        int prevArray = GL11.glGetInteger(GL15.GL_ARRAY_BUFFER_BINDING);
        try {
            int ringId = usingRing ? instanceRing.getBufferId() : 0;
            int ringVer = usingRing ? instanceRing.getVersion() : -1;
            ensureVao(ringId, ringVer);
            if (!usingRing) {
                cpuBuf.position(0);
                cpuBuf.limit(bytes);
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, instanceVboId);
                GL15.glBufferData(GL15.GL_ARRAY_BUFFER, bytes, GL15.GL_STREAM_DRAW);
                GL15.glBufferSubData(GL15.GL_ARRAY_BUFFER, 0L, cpuBuf);
            }
            GL30.glBindVertexArray(vaoId);
            if (usingRing && baseOffset != 0L) {
                GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, instanceRing.getBufferId());
                bindInstanceAttribs(baseOffset);
            }
            InstancedParticleShader.bindCurrentGlUniforms(curRotX, curRotZ, curRotYZ, curRotXY, curRotXZ, curCamX, curCamY, curCamZ);
            GL31.glDrawArraysInstanced(GL11.GL_TRIANGLES, 0, 6, instCount);
            if (usingRing) {
                if (baseOffset != 0L) {
                    bindInstanceAttribs(0L);
                }
                instanceRing.signalSliceDrawn();
            }
        } finally {
            GL20.glUseProgram(prevProg);
            GL30.glBindVertexArray(prevVao);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, prevArray);
            count = 0;
            cpuBuf.clear();
        }
    }

    public static void endLayer() {
        capturing = false;
        count = 0;
        cpuBuf.clear();
    }

    private static void ensureVao(int ringBufId, int ringVersion) {
        if (vaoId == 0) {
            vaoId = GL30.glGenVertexArrays();
        }
        if (cornerVboId == 0) {
            cornerVboId = GL15.glGenBuffers();
            ByteBuffer cb = ByteBuffer.allocateDirect(CORNER_VERTS.length * 4).order(ByteOrder.nativeOrder());
            cb.asFloatBuffer().put(CORNER_VERTS);
            cb.limit(CORNER_VERTS.length * 4);
            GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, cornerVboId);
            GL15.glBufferData(GL15.GL_ARRAY_BUFFER, cb, GL15.GL_STATIC_DRAW);
        }
        int instId = ringBufId;
        if (instId == 0) {
            if (instanceVboId == 0) {
                instanceVboId = GL15.glGenBuffers();
            }
            instId = instanceVboId;
        }
        if (boundInstBufId == instId && boundInstRingVer == ringVersion) {
            return;
        }
        GL30.glBindVertexArray(vaoId);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, cornerVboId);
        GL20.glEnableVertexAttribArray(0);
        GL20.glVertexAttribPointer(0, 2, GL11.GL_FLOAT, false, 16, 0L);
        GL20.glEnableVertexAttribArray(1);
        GL20.glVertexAttribPointer(1, 2, GL11.GL_FLOAT, false, 16, 8L);

        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, instId);
        bindInstanceAttribs(0L);
        GL30.glBindVertexArray(0);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        boundInstBufId = instId;
        boundInstRingVer = ringVersion;
    }

    private static void bindInstanceAttribs(long baseOffset) {
        GL20.glEnableVertexAttribArray(2);
        GL20.glVertexAttribPointer(2, 3, GL11.GL_FLOAT, false, INSTANCE_STRIDE, baseOffset);
        GL33.glVertexAttribDivisor(2, 1);

        GL20.glEnableVertexAttribArray(3);
        GL20.glVertexAttribPointer(3, 2, GL11.GL_FLOAT, false, INSTANCE_STRIDE, baseOffset + 12L);
        GL33.glVertexAttribDivisor(3, 1);

        GL20.glEnableVertexAttribArray(4);
        GL20.glVertexAttribPointer(4, 4, GL11.GL_FLOAT, false, INSTANCE_STRIDE, baseOffset + 20L);
        GL33.glVertexAttribDivisor(4, 1);

        GL20.glEnableVertexAttribArray(5);
        GL20.glVertexAttribPointer(5, 4, GL11.GL_UNSIGNED_BYTE, true, INSTANCE_STRIDE, baseOffset + 36L);
        GL33.glVertexAttribDivisor(5, 1);

        GL20.glEnableVertexAttribArray(6);
        GL20.glVertexAttribPointer(6, 2, GL11.GL_UNSIGNED_SHORT, false, INSTANCE_STRIDE, baseOffset + 40L);
        GL33.glVertexAttribDivisor(6, 1);
    }

    public static void dispose() {
        endLayer();
        if (vaoId != 0) {
            GL30.glDeleteVertexArrays(vaoId);
            vaoId = 0;
        }
        if (cornerVboId != 0) {
            GL15.glDeleteBuffers(cornerVboId);
            cornerVboId = 0;
        }
        if (instanceVboId != 0) {
            GL15.glDeleteBuffers(instanceVboId);
            instanceVboId = 0;
        }
        if (instanceRing != null) {
            instanceRing.dispose();
            instanceRing = null;
        }
        boundInstBufId = 0;
        boundInstRingVer = -1;
    }
}
