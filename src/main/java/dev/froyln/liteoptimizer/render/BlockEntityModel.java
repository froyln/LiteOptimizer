package dev.froyln.liteoptimizer.render;

import dev.froyln.liteoptimizer.mixin.render.block_entity_rendering.ModelBoxAccessor;
import java.util.ArrayList;
import java.util.List;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.render.chunk.compile.buffers.ChunkModelBuffers;
import net.minecraft.client.model.ModelBanner;
import net.minecraft.client.model.ModelBed;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelHumanoidHead;
import net.minecraft.client.model.ModelSign;
import net.minecraft.client.model.ModelSkeletonHead;
import net.minecraft.client.model.ModelChest;
import net.minecraft.client.model.ModelLargeChest;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.ModelShulker;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.util.math.Vec3d;
import me.jellysquid.mods.sodium.client.render.chunk.format.ModelVertexSink;

/** Bake the vanilla ModelBox faces once per static pose. Preserve the entity texture UVs. */
final class BlockEntityModel {
    // Decorations have 16 standing rotations followed by four wall facings (north through east).
    static final int SIGN = 20, BANNER = 40, SKULL = 60, HUMANOID = 80, BED = 100;
    private static final BlockEntityModel[] POSES = new BlockEntityModel[BED + 8];
    private static final BlockEntityModel[] MERGED = new BlockEntityModel[18];
    private final List<Face> faces = new ArrayList<>();
    final boolean singleChest;

    static BlockEntityModel get(int pose, boolean merged) {
        BlockEntityModel[] cache = merged ? MERGED : POSES;
        if (cache[pose] == null) cache[pose] = new BlockEntityModel(pose, merged);
        return cache[pose];
    }

    private BlockEntityModel(int pose, boolean merged) {
        singleChest = pose < 6;
        if (pose >= BED) {
            ModelBed bed = new ModelBed();
            bed.preparePiece(pose >= BED + 4);
            for (ModelRenderer part : bed.boxList) {
                if (part.showModel) add(part, pose);
            }
        } else if (pose >= SKULL) {
            ModelSkeletonHead skull = pose >= HUMANOID
                    ? new ModelHumanoidHead() : new ModelSkeletonHead(0, 0, 64, 32);
            for (ModelRenderer part : skull.boxList) add(part, pose);
        } else if (pose >= BANNER) {
            ModelBanner banner = new ModelBanner();
            add(banner.bannerTop, pose);
            if (pose - BANNER < 16) add(banner.bannerStand, pose);
        } else if (pose >= SIGN) {
            ModelSign sign = new ModelSign();
            add(sign.signBoard, pose);
            if (pose - SIGN < 16) add(sign.signStick, pose);
        } else if (pose >= 12) {
            ModelShulker model = new ModelShulker();
            add(model.base, pose, merged ? Surface.BOTTOM : Surface.ALL);
            add(model.lid, pose, merged ? Surface.TOP : Surface.ALL);
            if (merged) {
                ModelRenderer sides = new ModelRenderer(model, 0, 32).setTextureSize(64, 64);
                sides.addBox(-8, 8, -8, 16, 16, 16);
                add(sides, pose, Surface.SIDES);
            }
        } else {
            ModelChest model = singleChest ? new ModelChest() : new ModelLargeChest();
            add(model.chestLid, pose, merged ? Surface.TOP : Surface.ALL);
            add(model.chestKnob, pose, merged ? Surface.LATCH : Surface.ALL);
            add(model.chestBelow, pose, merged ? Surface.BOTTOM : Surface.ALL);
            if (merged) {
                ModelRenderer sides = new ModelRenderer(model, 0, 34).setTextureSize(singleChest ? 64 : 128, 64);
                sides.addBox(1, 2, 1, singleChest ? 14 : 30, 14, 14);
                add(sides, pose, Surface.SIDES);
            }
        }
    }

    private enum Surface { ALL, TOP, BOTTOM, SIDES, LATCH }

    private void add(ModelRenderer part, int pose) {
        add(part, pose, Surface.ALL);
    }

    private void add(ModelRenderer part, int pose, Surface surface) {
        for (ModelBox box : part.cubeList) {
            for (TexturedQuad quad : ((ModelBoxAccessor) box).liteoptimizer$getQuads()) {
                // In model space +Y points down and +Z points behind the latch.
                boolean top = true, bottom = true, back = true;
                for (PositionTextureVertex vertex : quad.vertexPositions) {
                    Vec3d v = vertex.vector3D;
                    top &= v.y == box.posY1;
                    bottom &= v.y == box.posY2;
                    back &= v.z == box.posZ2;
                }
                if ((surface == Surface.TOP && !top) || (surface == Surface.BOTTOM && !bottom)
                        || (surface == Surface.SIDES && (top || bottom)) || (surface == Surface.LATCH && back)) continue;
                Face face = new Face(part, quad.vertexPositions, pose);
                face.floor = surface == Surface.BOTTOM && singleChest;
                faces.add(face);
            }
        }
    }

    static float yaw(int rotation) {
        switch (rotation) {
            case 16: return -180;
            case 17: return 0;
            case 18: return -90;
            case 19: return 90;
            default: return -22.5f * rotation;
        }
    }

    private static Vec3d rotateY(double x, double y, double z, double degrees) {
        double angle = Math.toRadians(degrees);
        double c = Math.cos(angle), s = Math.sin(angle);
        return new Vec3d(c * x + s * z, y, c * z - s * x);
    }

    private static Vec3d vertex(ModelRenderer part, Vec3d v, int pose) {
        double x = v.x, y = v.y, z = v.z;
        // ModelBed rotates each leg around its own pivot before positioning the whole piece.
        if (pose >= BED) {
            double c = Math.cos(part.rotateAngleX), s = Math.sin(part.rotateAngleX);
            double ry = y * c - z * s;
            z = y * s + z * c;
            c = Math.cos(part.rotateAngleZ);
            s = Math.sin(part.rotateAngleZ);
            y = x * s + ry * c;
            x = x * c - ry * s;
        }
        return transform(pose, (part.rotationPointX + x) / 16, (part.rotationPointY + y) / 16,
                (part.rotationPointZ + z) / 16);
    }

    // Vanilla TESR transforms about the block center, with facings in EnumFacing index order.
    static Vec3d transform(int pose, double x, double y, double z) {
        if (pose >= BED) {
            int facing = (pose - BED) & 3;
            return rotateY(x - 0.5, 0.0625 - z, y - 0.5, 90 * (2 - facing));
        }
        if (pose >= SKULL) {
            int rotation = (pose - SKULL) % 20;
            if (rotation < 16) return rotateY(-x, -y - 0.5, z, yaw(rotation));
            return rotateY(-x, -y - 0.25, z + 0.24, yaw(rotation) + 180);
        }
        if (pose >= SIGN) {
            int rotation = (pose - SIGN) % 20;
            double height = rotation < 16 ? 0 : -0.3125 - (pose >= BANNER ? 2.0 / 3 : 0);
            return rotateY(x * 2 / 3, height - y * 2 / 3, -z * 2 / 3 - (rotation < 16 ? 0 : 0.4375),
                    yaw(rotation));
        }
        if (pose >= 12) {
            x *= 0.9995;
            y = (y - 1) * 0.9995;
            z *= 0.9995;
            switch (pose - 12) {
                case 0: return new Vec3d(x, y, z);
                case 1: return new Vec3d(x, -y, -z);
                case 2: return new Vec3d(-x, z, y);
                case 3: return new Vec3d(x, z, -y);
                case 4: return new Vec3d(y, z, x);
                case 5: return new Vec3d(-y, z, -x);
                default: throw new IllegalArgumentException();
            }
        }
        x -= 0.5;
        y -= 0.5;
        z -= 0.5;
        int extra = pose >= 6 ? 1 : 0;
        switch (pose % 6) {
            case 2: return new Vec3d(extra - x, -y, z);
            case 3: return new Vec3d(x, -y, -z);
            case 4: return new Vec3d(z, -y, x);
            case 5: return new Vec3d(-z, -y, extra - x);
            default: throw new IllegalArgumentException();
        }
    }

    private static final class Face {
        final PositionTextureVertex[] uv;
        final Vec3d[] vertices = new Vec3d[4];
        final int color;
        final ModelQuadFacing facing;
        boolean floor;

        Face(ModelRenderer part, PositionTextureVertex[] uv, int pose) {
            this.uv = uv;
            for (int i = 0; i < 4; i++) {
                Vec3d v = uv[i].vector3D;
                vertices[i] = vertex(part, v, pose);
            }
            Vec3d normal = vertices[1].subtract(vertices[0]).crossProduct(vertices[2].subtract(vertices[0])).normalize();
            // Only axis-aligned faces can use Sodium's section-wide backface rejection.
            if (Math.abs(normal.x) > 0.999999) facing = normal.x > 0 ? ModelQuadFacing.EAST : ModelQuadFacing.WEST;
            else if (Math.abs(normal.y) > 0.999999) facing = normal.y > 0 ? ModelQuadFacing.UP : ModelQuadFacing.DOWN;
            else if (Math.abs(normal.z) > 0.999999) facing = normal.z > 0 ? ModelQuadFacing.SOUTH : ModelQuadFacing.NORTH;
            else facing = ModelQuadFacing.UNASSIGNED;
            // Fixed-function standard item lighting uses two opposed directional lights.
            double horizontal = normal.x * 0.2 - normal.z * 0.7;
            double diffuse = Math.max(0, normal.y + horizontal) + Math.max(0, normal.y - horizontal);
            int shade = (int) Math.round(255 * Math.min(1, 0.4 + 0.6 * diffuse / Math.sqrt(1.53)));
            color = 0xff000000 | shade * 0x010101;
        }
    }

    void emit(ChunkModelBuffers buffers, EntityAtlas sprite, int light, boolean solidBelow) {
        for (Face face : faces) {
            if (face.floor && solidBelow) continue;
            ModelVertexSink sink = buffers.getSink(face.facing);
            sink.ensureCapacity(4);
            for (int i = 0; i < 4; i++) {
                Vec3d v = face.vertices[i];
                sink.writeQuad(0.5f + (float) v.x, 0.5f + (float) v.y, 0.5f + (float) v.z, face.color,
                        sprite.u(face.uv[i].texturePositionX), sprite.v(face.uv[i].texturePositionY), light);
            }
            sink.flush();
        }
    }
}
