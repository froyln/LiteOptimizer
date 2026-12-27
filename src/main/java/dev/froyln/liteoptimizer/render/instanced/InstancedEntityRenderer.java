package dev.froyln.liteoptimizer.render.instanced;

import java.util.List;

import dev.froyln.liteoptimizer.render.EntityShadowBatcher;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import repack.joml.Matrix4f;

/**
 * Coordinates the AZDO GPU-instanced {@link ModelRenderer} pipeline during
 * {@code RenderGlobal.renderEntities}. Automatically defers when Koris shaders/shadows, blending,
 * hurt-flash overlays, custom GLSL programs, or custom {@link ModelBox} subclasses are active.
 */
public final class InstancedEntityRenderer {
    private static final float RAD_PER_VANILLA_DEG = 1.0F; // ModelRenderer angles are already in radians
    private static final GeometryMegaVbo MEGA_VBO = new GeometryMegaVbo();
    private static final InstancedBatchDrawer DRAWER = new InstancedBatchDrawer();
    private static final Matrix4f[] LOCAL_STACK = createStack();

    private static boolean passActive;
    private static boolean glint;
    private static boolean bypass;
    private static boolean blendedTile;

    private InstancedEntityRenderer() {
    }

    private static Matrix4f[] createStack() {
        Matrix4f[] arr = new Matrix4f[32];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = new Matrix4f();
        }
        return arr;
    }

    public static int registerPart(List<ModelBox> cubeList, float scale) {
        return MEGA_VBO.registerModelBoxes(cubeList, scale);
    }

    public static void beginEntities() {
        if (EntityShadowBatcher.isKorisShaderOrShadowActive() || !InstancedEntityShader.isAvailable()) {
            passActive = false;
            return;
        }
        GlStateShadowTracker.beginPass();
        passActive = true;
    }

    public static boolean isCapturing() {
        return passActive && !bypass && (glint ? GlStateShadowTracker.canInstanceGlint()
                : blendedTile ? GlStateShadowTracker.canInstanceBlendedTile()
                : GlStateShadowTracker.canInstanceOpaqueModel());
    }

    public static boolean tryEnqueueTree(ModelRenderer root, float scale) {
        if (!isCapturing() || root.getClass() != ModelRenderer.class || !(root instanceof IInstancedModelPart)) {
            return false;
        }
        IInstancedModelPart part = (IInstancedModelPart) root;
        if (part.liteoptimizer$isHidden() || !part.liteoptimizer$isShowModel()) {
            return true;
        }
        if (!canInstanceSubtree(part, scale, 0)) {
            return false;
        }
        LOCAL_STACK[0].set(GlStateShadowTracker.currentModelView());
        int texId = GlStateShadowTracker.getTex0Id();
        boolean cull = GlStateShadowTracker.isCullEnabled();
        boolean alphaTest = GlStateShadowTracker.isAlphaEnabled();
        float alphaRef = GlStateShadowTracker.getAlphaRef();
        int color = GlStateShadowTracker.getPackedColor();
        int overlay = GlStateShadowTracker.getPackedOverlayColor();
        float bl = GlStateShadowTracker.getBlockLight();
        float sl = GlStateShadowTracker.getSkyLight();
        emitSubtree(part, scale, 0, texId, cull, alphaTest, alphaRef, color, overlay, bl, sl);
        return true;
    }

    public static boolean tryEnqueueWithRotation(ModelRenderer root, float scale) {
        if (!isCapturing() || root.getClass() != ModelRenderer.class || !(root instanceof IInstancedModelPart)) {
            return false;
        }
        IInstancedModelPart part = (IInstancedModelPart) root;
        if (part.liteoptimizer$isHidden() || !part.liteoptimizer$isShowModel()) {
            return true;
        }
        if (!part.liteoptimizer$isCompiled()) {
            part.liteoptimizer$ensureCompiled(scale);
        }
        int meshId = part.liteoptimizer$getMegaMeshId();
        if (meshId < 0) {
            return false;
        }
        Matrix4f m = LOCAL_STACK[0];
        m.set(GlStateShadowTracker.currentModelView());
        m.translate(part.liteoptimizer$getRotPointX() * scale, part.liteoptimizer$getRotPointY() * scale, part.liteoptimizer$getRotPointZ() * scale);
        float ry = part.liteoptimizer$getRotAngleY();
        float rx = part.liteoptimizer$getRotAngleX();
        float rz = part.liteoptimizer$getRotAngleZ();
        if (ry != 0.0F) m.rotateY(ry * RAD_PER_VANILLA_DEG);
        if (rx != 0.0F) m.rotateX(rx * RAD_PER_VANILLA_DEG);
        if (rz != 0.0F) m.rotateZ(rz * RAD_PER_VANILLA_DEG);
        DRAWER.enqueue(
            meshId,
            GlStateShadowTracker.getTex0Id(),
            GlStateShadowTracker.isCullEnabled(),
            GlStateShadowTracker.isAlphaEnabled(),
            GlStateShadowTracker.getAlphaRef(),
            m,
            GlStateShadowTracker.getPackedColor(),
            GlStateShadowTracker.getPackedOverlayColor(),
            GlStateShadowTracker.getBlockLight(),
            GlStateShadowTracker.getSkyLight()
        );
        return true;
    }

    private static boolean canInstanceSubtree(IInstancedModelPart part, float scale, int depth) {
        if (depth >= LOCAL_STACK.length) {
            return false;
        }
        if (part.liteoptimizer$isHidden() || !part.liteoptimizer$isShowModel()) {
            return true;
        }
        if (!part.liteoptimizer$isCompiled()) {
            part.liteoptimizer$ensureCompiled(scale);
        }
        int meshId = part.liteoptimizer$getMegaMeshId();
        if (meshId == -1 || meshId == -2) {
            return false;
        }
        List<ModelRenderer> children = part.liteoptimizer$getChildModels();
        if (children != null) {
            for (int i = 0, n = children.size(); i < n; i++) {
                ModelRenderer child = children.get(i);
                if (child.getClass() != ModelRenderer.class || !(child instanceof IInstancedModelPart)
                    || !canInstanceSubtree((IInstancedModelPart) child, scale, depth + 1)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void emitSubtree(
        IInstancedModelPart part,
        float scale,
        int depth,
        int texId,
        boolean cull,
        boolean alphaTest,
        float alphaRef,
        int color,
        int overlay,
        float bl,
        float sl
    ) {
        if (part.liteoptimizer$isHidden() || !part.liteoptimizer$isShowModel()) {
            return;
        }
        Matrix4f m = LOCAL_STACK[depth];
        float ox = part.liteoptimizer$getOffsetX();
        float oy = part.liteoptimizer$getOffsetY();
        float oz = part.liteoptimizer$getOffsetZ();
        if (ox != 0.0F || oy != 0.0F || oz != 0.0F) {
            m.translate(ox, oy, oz);
        }
        float rpx = part.liteoptimizer$getRotPointX();
        float rpy = part.liteoptimizer$getRotPointY();
        float rpz = part.liteoptimizer$getRotPointZ();
        if (rpx != 0.0F || rpy != 0.0F || rpz != 0.0F) {
            m.translate(rpx * scale, rpy * scale, rpz * scale);
        }
        float rz = part.liteoptimizer$getRotAngleZ();
        float ry = part.liteoptimizer$getRotAngleY();
        float rx = part.liteoptimizer$getRotAngleX();
        if (rz != 0.0F) m.rotateZ(rz);
        if (ry != 0.0F) m.rotateY(ry);
        if (rx != 0.0F) m.rotateX(rx);

        int meshId = part.liteoptimizer$getMegaMeshId();
        if (meshId >= 0) {
            DRAWER.enqueue(meshId, texId, cull, alphaTest, alphaRef, m, color, overlay, bl, sl);
        }
        List<ModelRenderer> children = part.liteoptimizer$getChildModels();
        if (children != null) {
            for (int i = 0, n = children.size(); i < n; i++) {
                LOCAL_STACK[depth + 1].set(m);
                emitSubtree((IInstancedModelPart) children.get(i), scale, depth + 1,
                    texId, cull, alphaTest, alphaRef, color, overlay, bl, sl);
            }
        }
    }

    public static boolean bypass(boolean value) {
        boolean previous = bypass;
        bypass = value;
        return previous;
    }

    public static void beginBlendedTile() {
        flushIfPending();
        blendedTile = true;
    }

    public static void endBlendedTile() {
        try {
            flushIfPending();
        } finally {
            blendedTile = false;
        }
    }

    public static void beginGlint() {
        flushIfPending();
        glint = true;
    }

    public static void endGlint() {
        try {
            flushIfPending();
        } finally {
            glint = false;
        }
    }

    public static void flushIfPending() {
        if (passActive && DRAWER.getTotalInstances() > 0) {
            DRAWER.flush(MEGA_VBO, false, glint, blendedTile);
        }
    }

    public static void endEntities() {
        if (!passActive) {
            return;
        }
        try {
            if (DRAWER.getTotalInstances() > 0) {
                DRAWER.flush(MEGA_VBO, false, glint, blendedTile);
            }
        } finally {
            DRAWER.clearFrame();
            passActive = false;
            GlStateShadowTracker.endPass();
        }
    }

    public static void beginTileEntities() {
        if (EntityShadowBatcher.isKorisShaderOrShadowActive() || !InstancedEntityShader.isAvailable()) {
            passActive = false;
            return;
        }
        GlStateShadowTracker.beginPass();
        passActive = true;
    }

    public static void endTileEntities() {
        endEntities();
    }

    public static int getLastTotalInstances() {
        return DRAWER.getTotalInstances();
    }
}
