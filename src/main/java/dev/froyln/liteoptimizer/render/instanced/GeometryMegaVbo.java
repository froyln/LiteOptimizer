package dev.froyln.liteoptimizer.render.instanced;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.List;

import org.lwjgl.opengl.GL15;

import dev.froyln.liteoptimizer.render.IModelBoxQuads;
import dev.froyln.liteoptimizer.render.ITexturedQuadNormal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.ItemColors;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Vec3i;

/**
 * Packs static triangulated entity {@link ModelBox} parts and {@link BakedQuad} item models into
 * one shared GPU VBO ({@code pos 3f + normal 3f + uv 2f + color 4ub = 36 bytes/vertex}).
 */
public final class GeometryMegaVbo {
    public static final int VERTEX_STRIDE = 36;
    private static final int INTS_PER_VERTEX = 9;
    private static final EnumFacing[] FACINGS = EnumFacing.values();

    private int[] stagingInts = new int[4096 * INTS_PER_VERTEX];
    private int vertexCount;
    private int[] meshFirst = new int[256];
    private int[] meshCount = new int[256];
    private int meshTotal;

    private int vboId;
    private int uploadedVertexCount;
    private ByteBuffer uploadBuf;
    private int version;

    public int getVboId() {
        return vboId;
    }

    public int getVersion() {
        return version;
    }

    public int getMeshFirst(int meshId) {
        return meshFirst[meshId];
    }

    public int getMeshCount(int meshId) {
        return meshCount[meshId];
    }

    public int getMeshTotal() {
        return meshTotal;
    }

    public int registerModelBoxes(List<ModelBox> cubeList, float scale) {
        if (cubeList == null || cubeList.isEmpty()) {
            return -1;
        }
        int size = cubeList.size();
        for (int i = 0; i < size; i++) {
            ModelBox box = cubeList.get(i);
            if (box == null || box.getClass() != ModelBox.class) {
                return -1;
            }
        }
        int first = this.vertexCount;
        double s = (double) scale;
        for (int i = 0; i < size; i++) {
            ModelBox box = cubeList.get(i);
            TexturedQuad[] quads = ((IModelBoxQuads) (Object) box).liteoptimizer$getModelBoxQuads();
            for (int q = 0; q < quads.length; q++) {
                emitModelQuad(quads[q], s);
            }
        }
        int count = this.vertexCount - first;
        if (count == 0) {
            return -1;
        }
        return finishMesh(first, count);
    }

    public int registerBakedModel(IBakedModel model, ItemStack stack, ItemColors itemColors, boolean hasTints) {
        if (model == null) {
            return -1;
        }
        int first = this.vertexCount;
        for (int f = -1; f < FACINGS.length; f++) {
            List<BakedQuad> quads = model.getQuads((IBlockState) null, f < 0 ? null : FACINGS[f], 0L);
            if (quads == null || quads.isEmpty()) {
                continue;
            }
            for (int i = 0, n = quads.size(); i < n; i++) {
                BakedQuad quad = quads.get(i);
                int abgr = 0xFFFFFFFF;
                if (hasTints && quad.hasTintIndex()) {
                    int rgb = itemColors.colorMultiplier(stack, quad.getTintIndex());
                    if (EntityRenderer.anaglyphEnable) {
                        rgb = TextureUtil.anaglyphColor(rgb);
                    }
                    int r = (rgb >> 16) & 255;
                    int g = (rgb >> 8) & 255;
                    int b = rgb & 255;
                    abgr = 0xFF000000 | (b << 16) | (g << 8) | r;
                }
                emitBakedQuad(quad, abgr);
            }
        }
        int count = this.vertexCount - first;
        if (count == 0) {
            return -1;
        }
        return finishMesh(first, count);
    }

    private int finishMesh(int first, int count) {
        if (this.meshTotal == this.meshFirst.length) {
            this.meshFirst = Arrays.copyOf(this.meshFirst, this.meshFirst.length << 1);
            this.meshCount = Arrays.copyOf(this.meshCount, this.meshCount.length << 1);
        }
        int id = this.meshTotal++;
        this.meshFirst[id] = first;
        this.meshCount[id] = count;
        return id;
    }

    private void emitModelQuad(TexturedQuad quad, double s) {
        PositionTextureVertex[] verts = quad.vertexPositions;
        Vec3d v0 = verts[0].vector3D;
        Vec3d v1 = verts[1].vector3D;
        Vec3d v2 = verts[2].vector3D;

        double ax = v0.x - v1.x;
        double ay = v0.y - v1.y;
        double az = v0.z - v1.z;
        double bx = v2.x - v1.x;
        double by = v2.y - v1.y;
        double bz = v2.z - v1.z;

        double cx = by * az - bz * ay;
        double cy = bz * ax - bx * az;
        double cz = bx * ay - by * ax;
        double len = Math.sqrt(cx * cx + cy * cy + cz * cz);
        float nx;
        float ny;
        float nz;
        if (len < 1.0E-4D) {
            nx = 0.0F;
            ny = 0.0F;
            nz = 0.0F;
        } else {
            nx = (float) (cx / len);
            ny = (float) (cy / len);
            nz = (float) (cz / len);
        }
        if (((ITexturedQuadNormal) (Object) quad).liteoptimizer$isInvertNormal()) {
            nx = -nx;
            ny = -ny;
            nz = -nz;
        }

        ensureVertices(6);
        // Triangulate quad (0,1,2,3) -> (0,1,2) and (0,2,3) preserving exact winding
        pushModelVertex(verts[0], s, nx, ny, nz);
        pushModelVertex(verts[1], s, nx, ny, nz);
        pushModelVertex(verts[2], s, nx, ny, nz);
        pushModelVertex(verts[0], s, nx, ny, nz);
        pushModelVertex(verts[2], s, nx, ny, nz);
        pushModelVertex(verts[3], s, nx, ny, nz);
    }

    private void pushModelVertex(PositionTextureVertex ptv, double s, float nx, float ny, float nz) {
        Vec3d v = ptv.vector3D;
        pushVertex((float) (v.x * s), (float) (v.y * s), (float) (v.z * s),
            nx, ny, nz, ptv.texturePositionX, ptv.texturePositionY, 0xFFFFFFFF);
    }

    private void emitBakedQuad(BakedQuad quad, int abgr) {
        int[] data = quad.getVertexData();
        if (data == null || data.length < 28) {
            return;
        }
        Vec3i face = quad.getFace().getDirectionVec();
        float nx = (float) face.getX();
        float ny = (float) face.getY();
        float nz = (float) face.getZ();

        ensureVertices(6);
        pushBakedVertex(data, 0, nx, ny, nz, abgr);
        pushBakedVertex(data, 7, nx, ny, nz, abgr);
        pushBakedVertex(data, 14, nx, ny, nz, abgr);
        pushBakedVertex(data, 0, nx, ny, nz, abgr);
        pushBakedVertex(data, 14, nx, ny, nz, abgr);
        pushBakedVertex(data, 21, nx, ny, nz, abgr);
    }

    private void pushBakedVertex(int[] data, int off, float nx, float ny, float nz, int abgr) {
        float x = Float.intBitsToFloat(data[off]);
        float y = Float.intBitsToFloat(data[off + 1]);
        float z = Float.intBitsToFloat(data[off + 2]);
        float u = Float.intBitsToFloat(data[off + 4]);
        float v = Float.intBitsToFloat(data[off + 5]);
        pushVertex(x, y, z, nx, ny, nz, u, v, abgr);
    }

    private void pushVertex(float x, float y, float z, float nx, float ny, float nz, float u, float v, int abgr) {
        int off = this.vertexCount * INTS_PER_VERTEX;
        this.stagingInts[off] = Float.floatToRawIntBits(x);
        this.stagingInts[off + 1] = Float.floatToRawIntBits(y);
        this.stagingInts[off + 2] = Float.floatToRawIntBits(z);
        this.stagingInts[off + 3] = Float.floatToRawIntBits(nx);
        this.stagingInts[off + 4] = Float.floatToRawIntBits(ny);
        this.stagingInts[off + 5] = Float.floatToRawIntBits(nz);
        this.stagingInts[off + 6] = Float.floatToRawIntBits(u);
        this.stagingInts[off + 7] = Float.floatToRawIntBits(v);
        this.stagingInts[off + 8] = abgr;
        this.vertexCount++;
    }

    private void ensureVertices(int extra) {
        int needed = (this.vertexCount + extra) * INTS_PER_VERTEX;
        if (needed > this.stagingInts.length) {
            int newCap = Math.max(needed, this.stagingInts.length << 1);
            this.stagingInts = Arrays.copyOf(this.stagingInts, newCap);
        }
    }

    public boolean ensureUploaded() {
        if (this.vertexCount == 0) {
            return false;
        }
        if (this.vboId == 0) {
            this.vboId = GL15.glGenBuffers();
            this.uploadedVertexCount = 0;
            this.version++;
        }
        if (this.uploadedVertexCount == this.vertexCount) {
            return true;
        }
        int bytes = this.vertexCount * VERTEX_STRIDE;
        if (this.uploadBuf == null || this.uploadBuf.capacity() < bytes) {
            this.uploadBuf = ByteBuffer.allocateDirect(Math.max(bytes, 65536)).order(ByteOrder.nativeOrder());
        }
        this.uploadBuf.clear();
        this.uploadBuf.asIntBuffer().put(this.stagingInts, 0, this.vertexCount * INTS_PER_VERTEX);
        this.uploadBuf.position(0).limit(bytes);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, this.vboId);
        GL15.glBufferData(GL15.GL_ARRAY_BUFFER, this.uploadBuf, GL15.GL_STATIC_DRAW);
        GL15.glBindBuffer(GL15.GL_ARRAY_BUFFER, 0);
        this.uploadedVertexCount = this.vertexCount;
        this.version++;
        return true;
    }

    public void clear(boolean deleteGl) {
        this.vertexCount = 0;
        this.meshTotal = 0;
        this.uploadedVertexCount = 0;
        this.version++;
        if (deleteGl && this.vboId != 0) {
            GL15.glDeleteBuffers(this.vboId);
            this.vboId = 0;
        }
    }
}
