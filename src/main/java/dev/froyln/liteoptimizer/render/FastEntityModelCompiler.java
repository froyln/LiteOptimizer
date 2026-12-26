package dev.froyln.liteoptimizer.render;

import java.util.List;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.math.Vec3d;

/**
 * Batches consecutive vanilla {@link ModelBox} quads into a single {@link BufferBuilder} draw
 * inside {@code ModelRenderer.compileDisplayList} while computing face normals with scalar math
 * (zero {@link Vec3d} allocations). Custom {@link ModelBox} subclasses flush and delegate.
 */
public final class FastEntityModelCompiler {
    private FastEntityModelCompiler() {
    }

    public static void emitQuad(BufferBuilder buffer, TexturedQuad quad, float scale) {
        PositionTextureVertex[] verts = quad.vertexPositions;
        Vec3d v0 = verts[0].vector3D;
        Vec3d v1 = verts[1].vector3D;
        Vec3d v2 = verts[2].vector3D;

        // Matches vanilla TexturedQuad.draw: (v1.subtractReverse(v2)).crossProduct(v1.subtractReverse(v0)).normalize()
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

        double s = (double) scale;
        for (int i = 0; i < 4; i++) {
            PositionTextureVertex ptv = verts[i];
            Vec3d v = ptv.vector3D;
            buffer.pos(v.x * s, v.y * s, v.z * s)
                    .tex((double) ptv.texturePositionX, (double) ptv.texturePositionY)
                    .normal(nx, ny, nz)
                    .endVertex();
        }
    }

    public static void compileCubes(List<ModelBox> cubeList, BufferBuilder buffer, float scale) {
        boolean batching = false;
        int size = cubeList.size();
        for (int i = 0; i < size; i++) {
            ModelBox box = cubeList.get(i);
            if (box.getClass() == ModelBox.class) {
                if (!batching) {
                    buffer.begin(7, DefaultVertexFormats.OLDMODEL_POSITION_TEX_NORMAL);
                    batching = true;
                }
                TexturedQuad[] quads = ((IModelBoxQuads) (Object) box).liteoptimizer$getModelBoxQuads();
                for (int q = 0; q < quads.length; q++) {
                    emitQuad(buffer, quads[q], scale);
                }
            } else {
                if (batching) {
                    Tessellator.getInstance().draw();
                    batching = false;
                }
                box.render(buffer, scale);
            }
        }
        if (batching) {
            Tessellator.getInstance().draw();
        }
    }
}
