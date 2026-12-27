package dev.froyln.liteoptimizer.render.instanced;

import java.nio.FloatBuffer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;

import net.minecraft.client.renderer.GLAllocation;
import repack.joml.Matrix4f;

/**
 * GLSL 330 core shader matching vanilla 1.12.2 fixed-function entity and dropped-item lighting,
 * lightmap lookup, alpha cutoff, and linear/exp/exp2 fog. Disables itself cleanly if GL 3.3 is
 * unavailable or compilation fails.
 */
public final class InstancedEntityShader {
    private static final Logger LOG = LogManager.getLogger("LiteOptimizer");

    private static final String VERT_SRC =
        "#version 330 core\n"
        + "layout(location = 0) in vec3 aPos;\n"
        + "layout(location = 1) in vec3 aNormal;\n"
        + "layout(location = 2) in vec2 aTexCoord;\n"
        + "layout(location = 3) in vec4 aVertColor;\n"
        + "layout(location = 4) in vec4 iMV0;\n"
        + "layout(location = 5) in vec4 iMV1;\n"
        + "layout(location = 6) in vec4 iMV2;\n"
        + "layout(location = 7) in vec4 iMV3;\n"
        + "layout(location = 8) in vec4 iColor;\n"
        + "layout(location = 9) in vec2 iLightUV;\n"
        + "layout(location = 10) in vec4 iOverlay;\n"
        + "uniform int uGui;\n"
        + "uniform int uGlint;\n"
        + "uniform mat4 uGlintTransform;\n"
        + "uniform vec4 uGlintColor;\n"
        + "uniform mat4 uProjection;\n"
        + "uniform vec3 uLight0Dir;\n"
        + "uniform vec3 uLight1Dir;\n"
        + "out vec4 vColor;\n"
        + "out vec4 vOverlay;\n"
        + "out vec2 vTexCoord;\n"
        + "out vec2 vLightUV;\n"
        + "out float vFogDist;\n"
        + "void main() {\n"
        + "    mat4 mv = mat4(iMV0, iMV1, iMV2, iMV3);\n"
        + "    vec4 eyePos = mv * vec4(aPos, 1.0);\n"
        + "    gl_Position = uProjection * eyePos;\n"
        + "    mat3 nMat = transpose(inverse(mat3(mv)));\n"
        + "    vec3 eyeNormal = normalize(nMat * aNormal);\n"
        + "    vec3 shade = min(vec3(1.0), vec3(0.4) + vec3(0.6) * max(0.0, dot(eyeNormal, uLight0Dir)) + vec3(0.6) * max(0.0, dot(eyeNormal, uLight1Dir)));\n"
        + "    vColor = vec4(aVertColor.rgb * iColor.rgb * shade, aVertColor.a * iColor.a);\n"
        + "    vOverlay = iOverlay;\n"
        + "    vTexCoord = aTexCoord;\n"
        + "    if (uGui != 0) { vColor = aVertColor; vOverlay = vec4(0.0); } else if (uGlint != 0) {\n"
        + "        vColor = uGlintColor;\n"
        + "        vOverlay = vec4(0.0);\n"
        + "        vTexCoord = (uGlintTransform * vec4(aTexCoord, 0.0, 1.0)).xy;\n"
        + "    }\n"
        + "    vLightUV = (iLightUV + vec2(8.0)) * 0.00390625;\n"
        + "    vFogDist = length(eyePos.xyz);\n"
        + "}\n";

    private static final String FRAG_SRC =
        "#version 330 core\n"
        + "uniform int uGui;\n"
        + "in vec4 vColor;\n"
        + "in vec4 vOverlay;\n"
        + "in vec2 vTexCoord;\n"
        + "in vec2 vLightUV;\n"
        + "in float vFogDist;\n"
        + "uniform sampler2D uTexture;\n"
        + "uniform sampler2D uLightmap;\n"
        + "uniform int uAlphaTest;\n"
        + "uniform float uAlphaRef;\n"
        + "uniform int uFogMode;\n"
        + "uniform float uFogStart;\n"
        + "uniform float uFogEnd;\n"
        + "uniform float uFogDensity;\n"
        + "uniform vec4 uFogColor;\n"
        + "out vec4 fragColor;\n"
        + "void main() {\n"
        + "    vec4 col = texture(uTexture, vTexCoord) * vColor;\n"
        + "    if (uAlphaTest != 0 && col.a <= uAlphaRef) discard;\n"
        + "    if (vOverlay.a > 0.0) {\n"
        + "        col.rgb = mix(col.rgb, vOverlay.rgb, vOverlay.a);\n"
        + "    }\n"
        + "    if (uGui == 0) col.rgb *= texture(uLightmap, vLightUV).rgb;\n"
        + "    if (uGui == 0 && uFogMode != 0) {\n"
        + "        float f = 1.0;\n"
        + "        if (uFogMode == 9729) {\n"
        + "            f = clamp((uFogEnd - vFogDist) / max(0.0001, uFogEnd - uFogStart), 0.0, 1.0);\n"
        + "        } else if (uFogMode == 2048) {\n"
        + "            f = clamp(exp(-uFogDensity * vFogDist), 0.0, 1.0);\n"
        + "        } else if (uFogMode == 2049) {\n"
        + "            float d = uFogDensity * vFogDist;\n"
        + "            f = clamp(exp(-(d * d)), 0.0, 1.0);\n"
        + "        }\n"
        + "        col.rgb = mix(uFogColor.rgb, col.rgb, f);\n"
        + "    }\n"
        + "    fragColor = col;\n"
        + "}\n";

    private static boolean initialized;
    private static boolean available;
    private static boolean indirectSupported;
    private static final InstancedEntityShader ORDINARY = new InstancedEntityShader();
    private static final InstancedEntityShader SPECIAL = new InstancedEntityShader();

    private int programId;
    private int uProjection = -1;
    private int uLight0Dir = -1;
    private int uGui, uGlint, uGlintTransform, uGlintColor;
    private int uLight1Dir = -1;
    private int uTexture = -1;
    private int uLightmap = -1;
    private int uAlphaTest = -1;
    private int uAlphaRef = -1;
    private int uFogMode = -1;
    private int uFogStart = -1;
    private int uFogEnd = -1;
    private int uFogDensity = -1;
    private int uFogColor = -1;
    private static final FloatBuffer PROJ_BUF = GLAllocation.createDirectFloatBuffer(16);

    private InstancedEntityShader() {
    }

    public static boolean isAvailable() {
        if (!initialized) {
            init();
        }
        return available;
    }

    public static boolean isIndirectSupported() {
        if (!initialized) {
            init();
        }
        return indirectSupported;
    }

    public static int getProgramId() {
        return ORDINARY.programId;
    }

    static InstancedEntityShader forPass(boolean special) {
        return special ? SPECIAL : ORDINARY;
    }

    private static void init() {
        initialized = true;
        try {
            ContextCapabilities caps = GLContext.getCapabilities();
            if (!caps.OpenGL33) {
                LOG.warn("[LiteOptimizer] instanced_entity_models: OpenGL 3.3 unavailable; using display-list fallback");
                return;
            }
            ORDINARY.link();
            if (ORDINARY.programId == 0) return;
            SPECIAL.link();
            if (SPECIAL.programId == 0) {
                GL20.glDeleteProgram(ORDINARY.programId);
                ORDINARY.programId = 0;
                return;
            }
            indirectSupported = caps.OpenGL43 || (caps.GL_ARB_multi_draw_indirect && caps.GL_ARB_base_instance);
            available = true;
            LOG.info("[LiteOptimizer] instanced_entity_models: active ({})",
                indirectSupported ? "GL43 MultiDrawArraysIndirect" : "GL31 DrawArraysInstanced");
        } catch (Throwable t) {
            LOG.warn("[LiteOptimizer] instanced_entity_models: initialization failed; using fallback", t);
            available = false;
        }
    }

    // Let the GLSL compiler remove both optional branches from every ordinary entity draw.
    private String source(String src) {
        if (this == SPECIAL) return src;
        return src.replace("uniform int uGui;", "const int uGui = 0;")
                  .replace("uniform int uGlint;", "const int uGlint = 0;");
    }

    private void link() {
        int vert = compile(GL20.GL_VERTEX_SHADER, source(VERT_SRC));
        if (vert == 0) {
            return;
        }
        int frag = compile(GL20.GL_FRAGMENT_SHADER, source(FRAG_SRC));
        if (frag == 0) {
            GL20.glDeleteShader(vert);
            return;
        }
        int prog = GL20.glCreateProgram();
        GL20.glAttachShader(prog, vert);
        GL20.glAttachShader(prog, frag);
        GL20.glLinkProgram(prog);
        GL20.glDeleteShader(vert);
        GL20.glDeleteShader(frag);
        if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == GL11.GL_FALSE) {
            LOG.warn("[LiteOptimizer] instanced_entity_models: shader link failed: {}", GL20.glGetProgramInfoLog(prog, 2048));
            GL20.glDeleteProgram(prog);
            return;
        }
        programId = prog;
        uGui = GL20.glGetUniformLocation(prog, "uGui");
        uGlint = GL20.glGetUniformLocation(prog, "uGlint");
        uGlintTransform = GL20.glGetUniformLocation(prog, "uGlintTransform");
        uGlintColor = GL20.glGetUniformLocation(prog, "uGlintColor");
        uProjection = GL20.glGetUniformLocation(prog, "uProjection");
        uLight0Dir = GL20.glGetUniformLocation(prog, "uLight0Dir");
        uLight1Dir = GL20.glGetUniformLocation(prog, "uLight1Dir");
        uTexture = GL20.glGetUniformLocation(prog, "uTexture");
        uLightmap = GL20.glGetUniformLocation(prog, "uLightmap");
        uAlphaTest = GL20.glGetUniformLocation(prog, "uAlphaTest");
        uAlphaRef = GL20.glGetUniformLocation(prog, "uAlphaRef");
        uFogMode = GL20.glGetUniformLocation(prog, "uFogMode");
        uFogStart = GL20.glGetUniformLocation(prog, "uFogStart");
        uFogEnd = GL20.glGetUniformLocation(prog, "uFogEnd");
        uFogDensity = GL20.glGetUniformLocation(prog, "uFogDensity");
        uFogColor = GL20.glGetUniformLocation(prog, "uFogColor");
    }

    private static int compile(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            LOG.warn("[LiteOptimizer] instanced_entity_models: shader compile failed: {}", GL20.glGetShaderInfoLog(id, 2048));
            GL20.glDeleteShader(id);
            return 0;
        }
        return id;
    }

    void bindFrameUniforms(
        boolean gui, boolean glint,
        Matrix4f projection,
        float l0x, float l0y, float l0z,
        float l1x, float l1y, float l1z,
        int fogMode, float fogStart, float fogEnd, float fogDensity,
        float fogR, float fogG, float fogB, float fogA
    ) {
        GL20.glUseProgram(programId);
        if (this == SPECIAL) {
            GL20.glUniform1i(uGui, gui ? 1 : 0);
            GL20.glUniform1i(uGlint, glint ? 1 : 0);
        }
        PROJ_BUF.clear();
        projection.get(PROJ_BUF);
        PROJ_BUF.position(0);
        GL20.glUniformMatrix4(uProjection, false, PROJ_BUF);
        GL20.glUniform3f(uLight0Dir, l0x, l0y, l0z);
        GL20.glUniform3f(uLight1Dir, l1x, l1y, l1z);
        GL20.glUniform1i(uTexture, 0);
        GL20.glUniform1i(uLightmap, 1);
        GL20.glUniform1i(uFogMode, fogMode);
        GL20.glUniform1f(uFogStart, fogStart);
        GL20.glUniform1f(uFogEnd, fogEnd);
        GL20.glUniform1f(uFogDensity, fogDensity);
        GL20.glUniform4f(uFogColor, fogR, fogG, fogB, fogA);
    }

    /** Texture unit zero must be active. Vanilla computes a distinct matrix for each glint pass. */
    void bindGlint() {
        PROJ_BUF.clear();
        GL11.glGetFloat(GL11.GL_TEXTURE_MATRIX, PROJ_BUF);
        GL20.glUniformMatrix4(uGlintTransform, false, PROJ_BUF);
        GL11.glGetFloat(GL11.GL_CURRENT_COLOR, PROJ_BUF);
        GL20.glUniform4f(uGlintColor, PROJ_BUF.get(0), PROJ_BUF.get(1), PROJ_BUF.get(2), PROJ_BUF.get(3));
        GL11.glGetFloat(GL11.GL_FOG_COLOR, PROJ_BUF);
        GL20.glUniform4f(uFogColor, PROJ_BUF.get(0), PROJ_BUF.get(1), PROJ_BUF.get(2), PROJ_BUF.get(3));
    }

    void setAlphaState(boolean enabled, float ref) {
        GL20.glUniform1i(uAlphaTest, enabled ? 1 : 0);
        GL20.glUniform1f(uAlphaRef, ref);
    }
}
