package me.jellysquid.mods.sodium.client.render.chunk.format.sfp;

import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexAttributeFormat;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexFormat;
import me.jellysquid.mods.sodium.client.model.vertex.buffer.VertexBufferView;
import me.jellysquid.mods.sodium.client.model.vertex.type.BlittableVertexType;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkMeshAttribute;
import me.jellysquid.mods.sodium.client.render.chunk.format.ModelVertexSink;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkModelOffset;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.util.BlockRenderLayer;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Simple vertex format which uses single-precision floating point numbers to represent position and texture
 * coordinates.
 */
public class SFPModelVertexType implements ChunkVertexType {
    public static final GlVertexFormat<ChunkMeshAttribute> VERTEX_FORMAT =
            createFormat(28); // LiteOptimizer: vanilla's DefaultVertexFormats.BLOCK layout
    public static final int BLOCK_ID_OFFSET = 28;
    public static final int NORMAL_OFFSET = 32;
    public static final int MID_TEXTURE_OFFSET = 44;
    public static final int TANGENT_OFFSET = 52;
    private static final GlVertexFormat<ChunkMeshAttribute> SHADER_FORMAT = createFormat(68);

    private static GlVertexFormat<ChunkMeshAttribute> createFormat(int stride) {
        return GlVertexFormat.builder(ChunkMeshAttribute.class, stride)
            .addElement(ChunkMeshAttribute.POSITION, 0, GlVertexAttributeFormat.FLOAT, 3, false)
            .addElement(ChunkMeshAttribute.COLOR, 12, GlVertexAttributeFormat.UNSIGNED_BYTE, 4, true)
            .addElement(ChunkMeshAttribute.TEXTURE, 16, GlVertexAttributeFormat.FLOAT, 2, false)
            .addElement(ChunkMeshAttribute.LIGHT, 24, GlVertexAttributeFormat.SHORT, 2, false)
            .build();
    }

    private final Map<IBlockState, Integer> aliases;
    private final Map<IBlockState, BlockRenderLayer> layerOverrides;
    private final long layoutEpoch;
    private final AtomicInteger degenerateTangentCount = new AtomicInteger();

    public SFPModelVertexType() {
        this(null, null, 0L);
    }

    public SFPModelVertexType(Map<IBlockState, Integer> aliases) {
        this(aliases, null, 0L);
    }

    public SFPModelVertexType(Map<IBlockState, Integer> aliases,
                              Map<IBlockState, BlockRenderLayer> layerOverrides,
                              long layoutEpoch) {
        this.aliases = aliases;
        this.layerOverrides = layerOverrides;
        this.layoutEpoch = layoutEpoch;
    }

    public boolean hasBlockId() {
        return this.aliases != null;
    }

    public long getLayoutEpoch() {
        return this.layoutEpoch;
    }

    public int getDegenerateTangentCount() {
        return this.degenerateTangentCount.get();
    }

    public int getBlockId(IBlockState state) {
        Integer alias = this.aliases.get(state);
        return alias != null ? alias : Block.getIdFromBlock(state.getBlock());
    }

    public BlockRenderLayer getBlockLayer(IBlockState state) {
        if (this.layerOverrides != null) {
            BlockRenderLayer override = this.layerOverrides.get(state);
            if (override != null) {
                return override;
            }
        }
        return state.getBlock().getRenderLayer();
    }

    public static final float MODEL_SCALE = 1.0f;
    public static final float TEXTURE_SCALE = 1.0f;

    @Override
    public ModelVertexSink createFallbackWriter(BufferBuilder consumer) {
        throw new UnsupportedOperationException();
    }

    @Override
    public ModelVertexSink createBufferWriter(VertexBufferView buffer, boolean direct) {
        return this.createBufferWriter(buffer, direct, null);
    }

    public ModelVertexSink createBufferWriter(VertexBufferView buffer, boolean direct, ChunkModelOffset context) {
        if (this.hasBlockId() != (context != null)) {
            throw new IllegalArgumentException("Block context must match the terrain vertex format");
        }
        return direct ? new SFPModelVertexBufferWriterUnsafe(buffer, this, context)
                : new SFPModelVertexBufferWriterNio(buffer, this, context);
    }

    public void writeQuadInputs(ByteBuffer mesh) {
        int stride = SHADER_FORMAT.getStride();
        int quadStride = 4 * stride;
        if (!this.hasBlockId() || mesh.remaining() % quadStride != 0) {
            throw new IllegalArgumentException("Expected a mesh of complete shader terrain quads");
        }
        for (int a = mesh.position(); a < mesh.limit(); a += quadStride) {
            int b = a + stride;
            int c = b + stride;
            int d = c + stride;
            float acX = mesh.getFloat(c) - mesh.getFloat(a);
            float acY = mesh.getFloat(c + 4) - mesh.getFloat(a + 4);
            float acZ = mesh.getFloat(c + 8) - mesh.getFloat(a + 8);
            float bdX = mesh.getFloat(d) - mesh.getFloat(b);
            float bdY = mesh.getFloat(d + 4) - mesh.getFloat(b + 4);
            float bdZ = mesh.getFloat(d + 8) - mesh.getFloat(b + 8);
            float x = acY * bdZ - acZ * bdY;
            float y = acZ * bdX - acX * bdZ;
            float z = acX * bdY - acY * bdX;
            float length = (float) Math.sqrt(x * x + y * y + z * z);
            if (length > 0.0f) {
                x /= length;
                y /= length;
                z /= length;
            }
            float u = midpoint(mesh, a, b, c, d, 16);
            float v = midpoint(mesh, a, b, c, d, 20);

            float ax = mesh.getFloat(a), ay = mesh.getFloat(a + 4), az = mesh.getFloat(a + 8);
            float bx = mesh.getFloat(b), by = mesh.getFloat(b + 4), bz = mesh.getFloat(b + 8);
            float cx = mesh.getFloat(c), cy = mesh.getFloat(c + 4), cz = mesh.getFloat(c + 8);
            float dx = mesh.getFloat(d), dy = mesh.getFloat(d + 4), dz = mesh.getFloat(d + 8);
            float ua = mesh.getFloat(a + 16), va = mesh.getFloat(a + 20);
            float ub = mesh.getFloat(b + 16), vb = mesh.getFloat(b + 20);
            float uc = mesh.getFloat(c + 16), vc = mesh.getFloat(c + 20);
            float ud = mesh.getFloat(d + 16), vd = mesh.getFloat(d + 20);

            float e1x = bx - ax, e1y = by - ay, e1z = bz - az;
            float e2x = cx - ax, e2y = cy - ay, e2z = cz - az;
            float du1 = ub - ua, dv1 = vb - va;
            float du2 = uc - ua, dv2 = vc - va;
            float det = du1 * dv2 - du2 * dv1;
            if (Math.abs(det) <= 1.0e-8f) {
                e1x = cx - ax; e1y = cy - ay; e1z = cz - az;
                e2x = dx - ax; e2y = dy - ay; e2z = dz - az;
                du1 = uc - ua; dv1 = vc - va;
                du2 = ud - ua; dv2 = vd - va;
                det = du1 * dv2 - du2 * dv1;
            }

            float tx, ty, tz, tw;
            if (Math.abs(det) > 1.0e-8f) {
                float invDet = 1.0f / det;
                float rawTx = (e1x * dv2 - e2x * dv1) * invDet;
                float rawTy = (e1y * dv2 - e2y * dv1) * invDet;
                float rawTz = (e1z * dv2 - e2z * dv1) * invDet;
                float rawBx = (-e1x * du2 + e2x * du1) * invDet;
                float rawBy = (-e1y * du2 + e2y * du1) * invDet;
                float rawBz = (-e1z * du2 + e2z * du1) * invDet;

                float ndott = x * rawTx + y * rawTy + z * rawTz;
                tx = rawTx - x * ndott;
                ty = rawTy - y * ndott;
                tz = rawTz - z * ndott;
                float tLen = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tLen > 1.0e-6f) {
                    tx /= tLen;
                    ty /= tLen;
                    tz /= tLen;
                    float crossX = y * tz - z * ty;
                    float crossY = z * tx - x * tz;
                    float crossZ = x * ty - y * tx;
                    tw = (crossX * rawBx + crossY * rawBy + crossZ * rawBz) < 0.0f ? -1.0f : 1.0f;
                } else {
                    this.degenerateTangentCount.incrementAndGet();
                    float[] fb = fallbackTangent(x, y, z);
                    tx = fb[0]; ty = fb[1]; tz = fb[2]; tw = 1.0f;
                }
            } else {
                this.degenerateTangentCount.incrementAndGet();
                float[] fb = fallbackTangent(x, y, z);
                tx = fb[0]; ty = fb[1]; tz = fb[2]; tw = 1.0f;
            }

            for (int vertex = a; vertex <= d; vertex += stride) {
                mesh.putFloat(vertex + NORMAL_OFFSET, x);
                mesh.putFloat(vertex + NORMAL_OFFSET + 4, y);
                mesh.putFloat(vertex + NORMAL_OFFSET + 8, z);
                mesh.putFloat(vertex + MID_TEXTURE_OFFSET, u);
                mesh.putFloat(vertex + MID_TEXTURE_OFFSET + 4, v);
                mesh.putFloat(vertex + TANGENT_OFFSET, tx);
                mesh.putFloat(vertex + TANGENT_OFFSET + 4, ty);
                mesh.putFloat(vertex + TANGENT_OFFSET + 8, tz);
                mesh.putFloat(vertex + TANGENT_OFFSET + 12, tw);
            }
        }
    }

    private static float[] fallbackTangent(float nx, float ny, float nz) {
        float ax = Math.abs(ny) < 0.999f ? 0.0f : 1.0f;
        float ay = Math.abs(ny) < 0.999f ? 1.0f : 0.0f;
        float tx = ay * nz;
        float ty = -ax * nz;
        float tz = ax * ny - ay * nx;
        float len = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
        if (len > 1.0e-6f) {
            return new float[] { tx / len, ty / len, tz / len };
        }
        return new float[] { 1.0f, 0.0f, 0.0f };
    }

    private static float midpoint(ByteBuffer mesh, int a, int b, int c, int d, int component) {
        return (mesh.getFloat(a + component) + mesh.getFloat(b + component)
                + mesh.getFloat(c + component) + mesh.getFloat(d + component)) * 0.25f;
    }

    @Override
    public BlittableVertexType<ModelVertexSink> asBlittable() {
        return this;
    }

    @Override
    public GlVertexFormat<ChunkMeshAttribute> getCustomVertexFormat() {
        return this.hasBlockId() ? SHADER_FORMAT : VERTEX_FORMAT;
    }

    @Override
    public float getModelScale() {
        return MODEL_SCALE;
    }

    @Override
    public float getTextureScale() {
        return TEXTURE_SCALE;
    }
}
