package dev.froyln.liteoptimizer.render.instanced;

import java.nio.FloatBuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.util.vector.Quaternion;

import net.minecraft.client.renderer.GLAllocation;
import repack.joml.Matrix4f;
import repack.joml.Vector3f;

/**
 * Tracks a CPU-side JOML {@link Matrix4f} modelview stack and fixed-function GL state snapshot
 * during {@code RenderGlobal.renderEntities} so AZDO instanced draws capture transforms without
 * {@code glGetFloat} pipeline stalls and defer cleanly on blend, hurt-flash, or custom shaders.
 */
public final class GlStateShadowTracker {
    public static final int GL_MODELVIEW = 5888;
    public static final int GL_TEXTURE0 = 33984;
    public static final int GL_TEXTURE1 = 33985;
    public static final int GL_GREATER = 516;
    private static final int MAX_STACK = 64;
    private static final float DEG_TO_RAD = (float) (Math.PI / 180.0D);

    private static final Vector3f VANILLA_LIGHT0 = new Vector3f(0.2F, 1.0F, -0.7F).normalize();
    private static final Vector3f VANILLA_LIGHT1 = new Vector3f(-0.2F, 1.0F, 0.7F).normalize();

    private static final FloatBuffer MATRIX_BUF = GLAllocation.createDirectFloatBuffer(16);
    private static final FloatBuffer FOG_COLOR_BUF = GLAllocation.createDirectFloatBuffer(16);
    private static final Matrix4f[] STACK = createStack();
    private static final Matrix4f SCRATCH_MAT = new Matrix4f();
    private static final Vector3f LIGHT0_EYE = new Vector3f();
    private static final Vector3f LIGHT1_EYE = new Vector3f();
    private static final Matrix4f PROJECTION = new Matrix4f();
    private static final Matrix4f CAMERA_VIEW = new Matrix4f();

    private static int stackDepth;
    private static boolean tracking;
    private static boolean suspended;
    private static int matrixMode = GL_MODELVIEW;
    private static int activeTextureUnit = GL_TEXTURE0;
    private static int tex0Id;
    private static int lightmapTexId;
    private static float colorR = 1.0F;
    private static float colorG = 1.0F;
    private static float colorB = 1.0F;
    private static float colorA = 1.0F;
    private static float blockLight = 240.0F;
    private static float skyLight = 240.0F;
    private static boolean blendEnabled;
    private static boolean lightingEnabled;
    private static boolean alphaEnabled;
    private static int alphaFunc = GL_GREATER;
    private static float alphaRef = 0.1F;
    private static boolean cullEnabled = true;
    private static boolean tex2DEnabled = true;
    private static boolean fogEnabled;
    private static int fogMode = GL11.GL_LINEAR;
    private static float fogStart;
    private static float fogEnd = 1.0F;
    private static float fogDensity = 1.0F;
    private static float fogR;
    private static float fogG;
    private static float fogB;
    private static float fogA = 1.0F;
    private static int customProgramId;
    private static boolean hurtOverlayActive;
    private static int packedOverlayColor;

    private GlStateShadowTracker() {
    }

    private static Matrix4f[] createStack() {
        Matrix4f[] arr = new Matrix4f[MAX_STACK];
        for (int i = 0; i < MAX_STACK; i++) {
            arr[i] = new Matrix4f();
        }
        return arr;
    }

    public static void beginPass() {
        MATRIX_BUF.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, MATRIX_BUF);
        MATRIX_BUF.position(0);
        CAMERA_VIEW.set(MATRIX_BUF);
        STACK[0].set(CAMERA_VIEW);
        stackDepth = 0;

        MATRIX_BUF.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, MATRIX_BUF);
        MATRIX_BUF.position(0);
        PROJECTION.set(MATRIX_BUF);

        computeEyeLights(CAMERA_VIEW);

        matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        activeTextureUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GL13.glActiveTexture(GL_TEXTURE0);
        tex0Id = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        tex2DEnabled = GL11.glIsEnabled(GL11.GL_TEXTURE_2D);
        GL13.glActiveTexture(GL_TEXTURE1);
        lightmapTexId = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL13.glActiveTexture(activeTextureUnit);

        blendEnabled = GL11.glIsEnabled(GL11.GL_BLEND);
        lightingEnabled = GL11.glIsEnabled(GL11.GL_LIGHTING);
        alphaEnabled = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        alphaFunc = GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC);
        alphaRef = GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF);
        cullEnabled = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        fogEnabled = GL11.glIsEnabled(GL11.GL_FOG);
        fogMode = GL11.glGetInteger(GL11.GL_FOG_MODE);
        fogStart = GL11.glGetFloat(GL11.GL_FOG_START);
        fogEnd = GL11.glGetFloat(GL11.GL_FOG_END);
        fogDensity = GL11.glGetFloat(GL11.GL_FOG_DENSITY);

        FOG_COLOR_BUF.clear();
        GL11.glGetFloat(GL11.GL_FOG_COLOR, FOG_COLOR_BUF);
        fogR = FOG_COLOR_BUF.get(0);
        fogG = FOG_COLOR_BUF.get(1);
        fogB = FOG_COLOR_BUF.get(2);
        fogA = FOG_COLOR_BUF.get(3);

        MATRIX_BUF.clear();
        GL11.glGetFloat(GL11.GL_CURRENT_COLOR, MATRIX_BUF);
        colorR = MATRIX_BUF.get(0);
        colorG = MATRIX_BUF.get(1);
        colorB = MATRIX_BUF.get(2);
        colorA = MATRIX_BUF.get(3);

        customProgramId = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        hurtOverlayActive = false;
        packedOverlayColor = 0;
        suspended = false;
        tracking = true;
    }

    public static void beginForTest(Matrix4f modelView, Matrix4f projection, int initialTex0, int initialLightmap) {
        CAMERA_VIEW.set(modelView);
        STACK[0].set(modelView);
        stackDepth = 0;
        PROJECTION.set(projection);
        computeEyeLights(CAMERA_VIEW);
        matrixMode = GL_MODELVIEW;
        activeTextureUnit = GL_TEXTURE0;
        tex0Id = initialTex0;
        lightmapTexId = initialLightmap;
        colorR = colorG = colorB = colorA = 1.0F;
        blockLight = 240.0F;
        skyLight = 240.0F;
        blendEnabled = false;
        lightingEnabled = true;
        alphaEnabled = true;
        alphaFunc = GL_GREATER;
        alphaRef = 0.1F;
        cullEnabled = true;
        tex2DEnabled = true;
        fogEnabled = false;
        customProgramId = 0;
        hurtOverlayActive = false;
        packedOverlayColor = 0;
        suspended = false;
        tracking = true;
    }

    private static void computeEyeLights(Matrix4f view) {
        LIGHT0_EYE.set(
            view.m00() * VANILLA_LIGHT0.x + view.m10() * VANILLA_LIGHT0.y + view.m20() * VANILLA_LIGHT0.z,
            view.m01() * VANILLA_LIGHT0.x + view.m11() * VANILLA_LIGHT0.y + view.m21() * VANILLA_LIGHT0.z,
            view.m02() * VANILLA_LIGHT0.x + view.m12() * VANILLA_LIGHT0.y + view.m22() * VANILLA_LIGHT0.z
        );
        if (LIGHT0_EYE.lengthSquared() > 1.0E-8F) {
            LIGHT0_EYE.normalize();
        }
        LIGHT1_EYE.set(
            view.m00() * VANILLA_LIGHT1.x + view.m10() * VANILLA_LIGHT1.y + view.m20() * VANILLA_LIGHT1.z,
            view.m01() * VANILLA_LIGHT1.x + view.m11() * VANILLA_LIGHT1.y + view.m21() * VANILLA_LIGHT1.z,
            view.m02() * VANILLA_LIGHT1.x + view.m12() * VANILLA_LIGHT1.y + view.m22() * VANILLA_LIGHT1.z
        );
        if (LIGHT1_EYE.lengthSquared() > 1.0E-8F) {
            LIGHT1_EYE.normalize();
        }
    }

    public static void endPass() {
        tracking = false;
        suspended = false;
        hurtOverlayActive = false;
        packedOverlayColor = 0;
        stackDepth = 0;
    }

    public static boolean suspend() {
        boolean prev = suspended;
        suspended = true;
        return prev;
    }

    public static void resume(boolean previousSuspended) {
        suspended = previousSuspended;
    }

    public static boolean isTracking() {
        return tracking && !suspended;
    }

    public static boolean isPassActive() {
        return tracking;
    }

    public static boolean canInstanceOpaqueModel() {
        return tracking && !suspended
            && stackDepth < MAX_STACK
            && matrixMode == GL_MODELVIEW
            && !blendEnabled
            && lightingEnabled
            && tex2DEnabled
            && customProgramId == 0
            && !hurtOverlayActive
            && tex0Id > 0
            && lightmapTexId > 0
            && alphaFunc == GL_GREATER;
    }

    public static boolean canInstanceBlendedTile() {
        return tracking && !suspended && stackDepth < MAX_STACK && matrixMode == GL_MODELVIEW
            && activeTextureUnit == GL_TEXTURE0 && blendEnabled && lightingEnabled && tex2DEnabled
            && customProgramId == 0 && !hurtOverlayActive && packedOverlayColor == 0
            && tex0Id > 0 && lightmapTexId > 0 && alphaFunc == GL_GREATER;
    }

    public static boolean canInstanceGui() {
        return tracking && !suspended && stackDepth < MAX_STACK && matrixMode == GL_MODELVIEW
            && activeTextureUnit == GL_TEXTURE0 && blendEnabled && !lightingEnabled && tex2DEnabled
            && customProgramId == 0 && !hurtOverlayActive && packedOverlayColor == 0
            && tex0Id > 0 && alphaEnabled && alphaFunc == GL_GREATER;
    }

    public static boolean canInstanceGlint() {
        return tracking && !suspended && stackDepth < MAX_STACK && matrixMode == GL_MODELVIEW
            && activeTextureUnit == GL_TEXTURE0 && blendEnabled && !lightingEnabled && tex2DEnabled
            && customProgramId == 0 && !hurtOverlayActive && packedOverlayColor == 0
            && tex0Id > 0 && lightmapTexId > 0 && alphaFunc == GL_GREATER;
    }

    public static boolean canInstanceDroppedItem() {
        return tracking && !suspended
            && stackDepth < MAX_STACK
            && matrixMode == GL_MODELVIEW
            && lightingEnabled
            && tex2DEnabled
            && customProgramId == 0
            && !hurtOverlayActive
            && lightmapTexId > 0
            && alphaFunc == GL_GREATER;
    }

    public static Matrix4f currentModelView() {
        return STACK[stackDepth];
    }

    public static Matrix4f getProjection() {
        return PROJECTION;
    }

    public static float getLight0X() { return LIGHT0_EYE.x; }
    public static float getLight0Y() { return LIGHT0_EYE.y; }
    public static float getLight0Z() { return LIGHT0_EYE.z; }
    public static float getLight1X() { return LIGHT1_EYE.x; }
    public static float getLight1Y() { return LIGHT1_EYE.y; }
    public static float getLight1Z() { return LIGHT1_EYE.z; }

    public static int getTex0Id() { return tex0Id; }
    public static int getLightmapTexId() { return lightmapTexId; }
    public static float getBlockLight() { return blockLight; }
    public static float getSkyLight() { return skyLight; }
    public static boolean isAlphaEnabled() { return alphaEnabled; }
    public static float getAlphaRef() { return alphaRef; }
    public static boolean isCullEnabled() { return cullEnabled; }
    public static boolean isFogEnabled() { return fogEnabled; }
    public static int getFogMode() { return fogMode; }
    public static float getFogStart() { return fogStart; }
    public static float getFogEnd() { return fogEnd; }
    public static float getFogDensity() { return fogDensity; }
    public static float getFogR() { return fogR; }
    public static float getFogG() { return fogG; }
    public static float getFogB() { return fogB; }
    public static float getFogA() { return fogA; }

    public static int getPackedColor() {
        return packColorABGR(colorR, colorG, colorB, colorA);
    }

    public static int packColorABGR(float r, float g, float b, float a) {
        int ri = clamp255(Math.round(r * 255.0F));
        int gi = clamp255(Math.round(g * 255.0F));
        int bi = clamp255(Math.round(b * 255.0F));
        int ai = clamp255(Math.round(a * 255.0F));
        return (ai << 24) | (bi << 16) | (gi << 8) | ri;
    }

    private static int clamp255(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    public static void onMatrixMode(int mode) {
        if (isTracking()) {
            matrixMode = mode;
        }
    }

    public static void onPushMatrix() {
        if (!isTracking() || matrixMode != GL_MODELVIEW) {
            return;
        }
        int next = stackDepth + 1;
        if (next < MAX_STACK) {
            STACK[next].set(STACK[stackDepth]);
        }
        stackDepth = next;
    }

    public static void onPopMatrix() {
        if (!isTracking() || matrixMode != GL_MODELVIEW) {
            return;
        }
        if (stackDepth > 0) {
            stackDepth--;
        }
    }

    public static void onLoadIdentity() {
        if (isTracking() && matrixMode == GL_MODELVIEW && stackDepth < MAX_STACK) {
            STACK[stackDepth].identity();
        }
    }

    public static void onTranslate(float x, float y, float z) {
        if (isTracking() && matrixMode == GL_MODELVIEW && stackDepth < MAX_STACK) {
            STACK[stackDepth].translate(x, y, z);
        }
    }

    public static void onScale(float x, float y, float z) {
        if (isTracking() && matrixMode == GL_MODELVIEW && stackDepth < MAX_STACK) {
            STACK[stackDepth].scale(x, y, z);
        }
    }

    public static void onRotate(float angleDeg, float x, float y, float z) {
        if (!isTracking() || matrixMode != GL_MODELVIEW || stackDepth >= MAX_STACK) {
            return;
        }
        float lenSq = x * x + y * y + z * z;
        if (lenSq < 1.0E-8F || angleDeg == 0.0F) {
            return;
        }
        if (Math.abs(lenSq - 1.0F) > 1.0E-5F) {
            float inv = (float) (1.0D / Math.sqrt((double) lenSq));
            x *= inv;
            y *= inv;
            z *= inv;
        }
        STACK[stackDepth].rotate(angleDeg * DEG_TO_RAD, x, y, z);
    }

    public static void onRotate(Quaternion q) {
        if (!isTracking() || matrixMode != GL_MODELVIEW || stackDepth >= MAX_STACK || q == null) {
            return;
        }
        SCRATCH_MAT.identity().rotate(new repack.joml.Quaternionf(q.x, q.y, q.z, q.w));
        STACK[stackDepth].mul(SCRATCH_MAT);
    }

    public static void onMultMatrix(FloatBuffer buf) {
        if (!isTracking() || matrixMode != GL_MODELVIEW || stackDepth >= MAX_STACK || buf == null) {
            return;
        }
        int pos = buf.position();
        SCRATCH_MAT.set(buf);
        buf.position(pos);
        STACK[stackDepth].mul(SCRATCH_MAT);
    }

    public static void onColor(float r, float g, float b, float a) {
        if (isTracking()) {
            colorR = r;
            colorG = g;
            colorB = b;
            colorA = a;
        }
    }

    public static void onResetColor() {
        if (isTracking()) {
            colorR = colorG = colorB = colorA = 1.0F;
        }
    }

    public static void onActiveTexture(int unit) {
        if (isTracking()) {
            activeTextureUnit = unit;
        }
    }

    public static void onBindTexture(int textureId) {
        if (!isTracking()) {
            return;
        }
        if (activeTextureUnit == GL_TEXTURE0) {
            tex0Id = textureId;
        } else if (activeTextureUnit == GL_TEXTURE1) {
            lightmapTexId = textureId;
        }
    }

    public static void onSetLightmap(int unit, float bx, float sy) {
        if (isTracking() && unit == GL_TEXTURE1) {
            blockLight = bx;
            skyLight = sy;
        }
    }

    public static void onBlend(boolean enabled) {
        if (isTracking()) {
            blendEnabled = enabled;
        }
    }

    public static void onLighting(boolean enabled) {
        if (isTracking()) {
            lightingEnabled = enabled;
        }
    }

    public static void onAlpha(boolean enabled) {
        if (isTracking()) {
            alphaEnabled = enabled;
        }
    }

    public static void onAlphaFunc(int func, float ref) {
        if (isTracking()) {
            alphaFunc = func;
            alphaRef = ref;
        }
    }

    public static void onCull(boolean enabled) {
        if (isTracking()) {
            cullEnabled = enabled;
        }
    }

    public static void onTexture2D(boolean enabled) {
        if (isTracking() && activeTextureUnit == GL_TEXTURE0) {
            tex2DEnabled = enabled;
        }
    }

    public static void onFog(boolean enabled) {
        if (isTracking()) {
            fogEnabled = enabled;
        }
    }

    public static void onFogMode(int mode) {
        if (isTracking()) {
            fogMode = mode;
        }
    }

    public static void onFogStart(float start) {
        if (isTracking()) {
            fogStart = start;
        }
    }

    public static void onFogEnd(float end) {
        if (isTracking()) {
            fogEnd = end;
        }
    }

    public static void onFogDensity(float density) {
        if (isTracking()) {
            fogDensity = density;
        }
    }

    public static void onUseProgram(int program) {
        if (isTracking()) {
            customProgramId = program;
        }
    }

    public static void setHurtOverlayActive(boolean active) {
        if (tracking) {
            hurtOverlayActive = active;
            if (!active) {
                packedOverlayColor = 0;
            }
        }
    }

    public static void setOverlayColor(float r, float g, float b, float a) {
        if (tracking) {
            packedOverlayColor = a <= 0.0F ? 0 : packColorABGR(r, g, b, a);
        }
    }

    public static void clearOverlayColor() {
        if (tracking) {
            hurtOverlayActive = false;
            packedOverlayColor = 0;
        }
    }

    public static int getPackedOverlayColor() {
        return packedOverlayColor;
    }
}
