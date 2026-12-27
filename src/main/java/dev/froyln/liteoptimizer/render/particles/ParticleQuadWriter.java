package dev.froyln.liteoptimizer.render.particles;

import dev.froyln.liteoptimizer.mixin.render.async_particles.BufferBuilderAccessor;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Zero-allocation particle billboard quad emitter and bulk {@link BufferBuilder} copier.
 *
 * <p>Eliminates the 5 to 30 {@link Vec3d} allocations vanilla {@code Particle.renderParticle}
 * makes per particle per frame, while reproducing the exact IEEE-754 vertex coordinates, UVs,
 * color bytes, and lightmap shorts of vanilla 1.12.2.</p>
 */
public final class ParticleQuadWriter {
    private static final int PARTICLE_VERTEX_BYTES = 28;
    private static final int PARTICLE_QUAD_BYTES = PARTICLE_VERTEX_BYTES * 4;
    private static final boolean LITTLE_ENDIAN = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN;

    private ParticleQuadWriter() {
    }

    /**
     * Exact parity-preserving replacement for {@code Particle.renderParticle}.
     */
    public static void renderParticleQuad(
            BufferBuilder buffer,
            float minU, float maxU, float minV, float maxV,
            float scale,
            float cx, float cy, float cz,
            int brightness,
            float rotX, float rotZ, float rotYZ, float rotXY, float rotXZ,
            float particleAngle, float prevParticleAngle, float partialTicks,
            Vec3d cameraViewDir,
            float r, float g, float b, float a) {

        if (InstancedParticleBatcher.isCapturing()) {
            float angle = (particleAngle != 0.0F && cameraViewDir != null)
                ? (particleAngle + (particleAngle - prevParticleAngle) * partialTicks)
                : 0.0F;
            InstancedParticleBatcher.append(minU, maxU, minV, maxV, scale, cx, cy, cz, brightness, angle, r, g, b, a);
            return;
        }

        double v0x = (double) (-rotX * scale - rotXY * scale);
        double v0y = (double) (-rotZ * scale);
        double v0z = (double) (-rotYZ * scale - rotXZ * scale);

        double v1x = (double) (-rotX * scale + rotXY * scale);
        double v1y = (double) (rotZ * scale);
        double v1z = (double) (-rotYZ * scale + rotXZ * scale);

        double v2x = (double) (rotX * scale + rotXY * scale);
        double v2y = (double) (rotZ * scale);
        double v2z = (double) (rotYZ * scale + rotXZ * scale);

        double v3x = (double) (rotX * scale - rotXY * scale);
        double v3y = (double) (-rotZ * scale);
        double v3z = (double) (rotYZ * scale - rotXZ * scale);

        if (particleAngle != 0.0F && cameraViewDir != null) {
            float angle = particleAngle + (particleAngle - prevParticleAngle) * partialTicks;
            float half = angle * 0.5F;
            float w = MathHelper.cos(half);
            float sinHalf = MathHelper.sin(half);
            double qx = (double) (sinHalf * (float) cameraViewDir.x);
            double qy = (double) (sinHalf * (float) cameraViewDir.y);
            double qz = (double) (sinHalf * (float) cameraViewDir.z);

            double w2MinusQ2 = (double) (w * w) - (qx * qx + qy * qy + qz * qz);
            double twoW = (double) (2.0F * w);

            // Rotate each corner using the exact vanilla quaternion-vector formula:
            // v' = q * (2 * dot(v, q)) + v * (w^2 - dot(q, q)) + cross(q, v) * (2 * w)
            double dot = v0x * qx + v0y * qy + v0z * qz;
            double s = 2.0D * dot;
            double rx = qx * s + v0x * w2MinusQ2 + (qy * v0z - qz * v0y) * twoW;
            double ry = qy * s + v0y * w2MinusQ2 + (qz * v0x - qx * v0z) * twoW;
            double rz = qz * s + v0z * w2MinusQ2 + (qx * v0y - qy * v0x) * twoW;
            v0x = rx; v0y = ry; v0z = rz;

            dot = v1x * qx + v1y * qy + v1z * qz;
            s = 2.0D * dot;
            rx = qx * s + v1x * w2MinusQ2 + (qy * v1z - qz * v1y) * twoW;
            ry = qy * s + v1y * w2MinusQ2 + (qz * v1x - qx * v1z) * twoW;
            rz = qz * s + v1z * w2MinusQ2 + (qx * v1y - qy * v1x) * twoW;
            v1x = rx; v1y = ry; v1z = rz;

            dot = v2x * qx + v2y * qy + v2z * qz;
            s = 2.0D * dot;
            rx = qx * s + v2x * w2MinusQ2 + (qy * v2z - qz * v2y) * twoW;
            ry = qy * s + v2y * w2MinusQ2 + (qz * v2x - qx * v2z) * twoW;
            rz = qz * s + v2z * w2MinusQ2 + (qx * v2y - qy * v2x) * twoW;
            v2x = rx; v2y = ry; v2z = rz;

            dot = v3x * qx + v3y * qy + v3z * qz;
            s = 2.0D * dot;
            rx = qx * s + v3x * w2MinusQ2 + (qy * v3z - qz * v3y) * twoW;
            ry = qy * s + v3y * w2MinusQ2 + (qz * v3x - qx * v3z) * twoW;
            rz = qz * s + v3z * w2MinusQ2 + (qx * v3y - qy * v3x) * twoW;
            v3x = rx; v3y = ry; v3z = rz;
        }

        BufferBuilderAccessor acc = (BufferBuilderAccessor) buffer;
        if (LITTLE_ENDIAN
                && acc.liteopt$getVertexFormat() == DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP
                && !acc.liteopt$isNoColor()) {
            // Like endVertex(), leave room for the next pos() write, which cannot grow the buffer.
            acc.liteopt$growBuffer(PARTICLE_QUAD_BYTES + PARTICLE_VERTEX_BYTES);
            ByteBuffer bb = acc.liteopt$getByteBuffer();
            int vc = acc.liteopt$getVertexCount();
            int offset = vc * PARTICLE_VERTEX_BYTES;

            double ox = (double) cx + acc.liteopt$getXOffset();
            double oy = (double) cy + acc.liteopt$getYOffset();
            double oz = (double) cz + acc.liteopt$getZOffset();

            int ir = ((int) (r * 255.0F)) & 0xFF;
            int ig = ((int) (g * 255.0F)) & 0xFF;
            int ib = ((int) (b * 255.0F)) & 0xFF;
            int ia = ((int) (a * 255.0F)) & 0xFF;
            int rgba = (ia << 24) | (ib << 16) | (ig << 8) | ir;

            // Vanilla lightmap(j, k) puts short k at +0 and short j at +2,
            // where j = (brightness >> 16) & 0xFFFF and k = brightness & 0xFFFF.
            // On little-endian, putting brightness as an int matches identically.
            putVertex(bb, offset, (float) (ox + v0x), (float) (oy + v0y), (float) (oz + v0z), maxU, maxV, rgba, brightness);
            putVertex(bb, offset + 28, (float) (ox + v1x), (float) (oy + v1y), (float) (oz + v1z), maxU, minV, rgba, brightness);
            putVertex(bb, offset + 56, (float) (ox + v2x), (float) (oy + v2y), (float) (oz + v2z), minU, minV, rgba, brightness);
            putVertex(bb, offset + 84, (float) (ox + v3x), (float) (oy + v3y), (float) (oz + v3z), minU, maxV, rgba, brightness);

            acc.liteopt$setVertexCount(vc + 4);
            return;
        }

        int j = (brightness >> 16) & 65535;
        int k = brightness & 65535;
        double dcx = (double) cx;
        double dcy = (double) cy;
        double dcz = (double) cz;
        buffer.pos(dcx + v0x, dcy + v0y, dcz + v0z).tex((double) maxU, (double) maxV).color(r, g, b, a).lightmap(j, k).endVertex();
        buffer.pos(dcx + v1x, dcy + v1y, dcz + v1z).tex((double) maxU, (double) minV).color(r, g, b, a).lightmap(j, k).endVertex();
        buffer.pos(dcx + v2x, dcy + v2y, dcz + v2z).tex((double) minU, (double) minV).color(r, g, b, a).lightmap(j, k).endVertex();
        buffer.pos(dcx + v3x, dcy + v3y, dcz + v3z).tex((double) minU, (double) maxV).color(r, g, b, a).lightmap(j, k).endVertex();
    }

    private static void putVertex(ByteBuffer bb, int offset, float x, float y, float z, float u, float v, int rgba, int light) {
        bb.putFloat(offset, x);
        bb.putFloat(offset + 4, y);
        bb.putFloat(offset + 8, z);
        bb.putFloat(offset + 12, u);
        bb.putFloat(offset + 16, v);
        bb.putInt(offset + 20, rgba);
        bb.putInt(offset + 24, light);
    }

    /**
     * Bulk-copies finished vertex bytes from a worker's {@link BufferBuilder} into {@code dst}.
     * Caller must invoke on the render thread while {@code dst} is actively drawing the same format.
     */
    public static void appendBuffer(BufferBuilder dst, BufferBuilder src) {
        BufferBuilderAccessor srcAcc = (BufferBuilderAccessor) src;
        int srcVertices = srcAcc.liteopt$getVertexCount();
        if (srcVertices <= 0) {
            return;
        }
        BufferBuilderAccessor dstAcc = (BufferBuilderAccessor) dst;
        int stride = dstAcc.liteopt$getVertexFormat().getSize();
        int copyBytes = srcVertices * stride;

        dstAcc.liteopt$growBuffer(copyBytes + stride);

        int dstVertices = dstAcc.liteopt$getVertexCount();
        ByteBuffer srcView = srcAcc.liteopt$getByteBuffer().duplicate();
        srcView.position(0);
        srcView.limit(copyBytes);

        ByteBuffer dstView = dstAcc.liteopt$getByteBuffer().duplicate();
        dstView.position(dstVertices * stride);
        dstView.put(srcView);

        dstAcc.liteopt$setVertexCount(dstVertices + srcVertices);
    }
}
