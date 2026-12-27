package dev.froyln.liteoptimizer.render.particles;

import java.nio.FloatBuffer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GLContext;

import net.minecraft.client.renderer.GLAllocation;

/**
 * GLSL 330 core shader expanding compact 44-byte particle instances into camera-facing billboards
 * on the GPU, matching vanilla 1.12.2 quaternion angle rotation, UV orientation, lightmap lookup,
 * alpha test ({@code > 0.003921569}), and linear/exp/exp2 fog.
 */
public final class InstancedParticleShader {
    private static final Logger LOG = LogManager.getLogger("LiteOptimizer");

    private static final String VERT_SRC =
        "#version 330 core\n"
        + "layout(location = 0) in vec2 aCorner;\n"
        + "layout(location = 1) in vec2 aUvMix;\n"
        + "layout(location = 2) in vec3 iPos;\n"
        + "layout(location = 3) in vec2 iScaleAngle;\n"
        + "layout(location = 4) in vec4 iUV;\n"
        + "layout(location = 5) in vec4 iColor;\n"
        + "layout(location = 6) in vec2 iLight;\n"
        + "uniform mat4 uProjection;\n"
        + "uniform mat4 uModelView;\n"
        + "uniform vec3 uRotRight;\n"
        + "uniform vec3 uRotUp;\n"
        + "uniform vec3 uCamViewDir;\n"
        + "out vec2 vTexCoord;\n"
        + "out vec4 vColor;\n"
        + "out vec2 vLightUV;\n"
        + "out float vFogDist;\n"
        + "void main() {\n"
        + "    vec3 off = (uRotRight * aCorner.x + uRotUp * aCorner.y) * iScaleAngle.x;\n"
        + "    if (iScaleAngle.y != 0.0) {\n"
        + "        float halfA = iScaleAngle.y * 0.5;\n"
        + "        float w = cos(halfA);\n"
        + "        vec3 q = uCamViewDir * sin(halfA);\n"
        + "        float w2q2 = w * w - dot(q, q);\n"
        + "        off = q * (2.0 * dot(off, q)) + off * w2q2 + cross(q, off) * (2.0 * w);\n"
        + "    }\n"
        + "    vec4 eyePos = uModelView * vec4(iPos + off, 1.0);\n"
        + "    gl_Position = uProjection * eyePos;\n"
        + "    vTexCoord = mix(iUV.xz, iUV.yw, aUvMix);\n"
        + "    vColor = iColor;\n"
        + "    vLightUV = (iLight + vec2(8.0)) * 0.00390625;\n"
        + "    vFogDist = length(eyePos.xyz);\n"
        + "}\n";

    private static final String FRAG_SRC =
        "#version 330 core\n"
        + "in vec2 vTexCoord;\n"
        + "in vec4 vColor;\n"
        + "in vec2 vLightUV;\n"
        + "in float vFogDist;\n"
        + "uniform sampler2D uTexture;\n"
        + "uniform sampler2D uLightmap;\n"
        + "uniform int uFogMode;\n"
        + "uniform float uFogStart;\n"
        + "uniform float uFogEnd;\n"
        + "uniform float uFogDensity;\n"
        + "uniform vec4 uFogColor;\n"
        + "out vec4 fragColor;\n"
        + "void main() {\n"
        + "    vec4 col = texture(uTexture, vTexCoord) * vColor;\n"
        + "    if (col.a <= 0.003921569) discard;\n"
        + "    col.rgb *= texture(uLightmap, vLightUV).rgb;\n"
        + "    if (uFogMode != 0) {\n"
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
    private static int programId;
    private static int uProjection = -1;
    private static int uModelView = -1;
    private static int uRotRight = -1;
    private static int uRotUp = -1;
    private static int uCamViewDir = -1;
    private static int uTexture = -1;
    private static int uLightmap = -1;
    private static int uFogMode = -1;
    private static int uFogStart = -1;
    private static int uFogEnd = -1;
    private static int uFogDensity = -1;
    private static int uFogColor = -1;

    private static final FloatBuffer PROJ_BUF = GLAllocation.createDirectFloatBuffer(16);
    private static final FloatBuffer MV_BUF = GLAllocation.createDirectFloatBuffer(16);
    private static final FloatBuffer FOG_BUF = GLAllocation.createDirectFloatBuffer(16);

    private InstancedParticleShader() {
    }

    public static boolean isAvailable() {
        if (!initialized) {
            init();
        }
        return available;
    }

    private static void init() {
        initialized = true;
        try {
            ContextCapabilities caps = GLContext.getCapabilities();
            if (!caps.OpenGL33) {
                LOG.warn("[LiteOptimizer] gpu_instanced_particles: OpenGL 3.3 unavailable; using CPU quad fallback");
                return;
            }
            int vert = compile(GL20.GL_VERTEX_SHADER, VERT_SRC);
            if (vert == 0) {
                return;
            }
            int frag = compile(GL20.GL_FRAGMENT_SHADER, FRAG_SRC);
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
                LOG.warn("[LiteOptimizer] gpu_instanced_particles: shader link failed: {}", GL20.glGetProgramInfoLog(prog, 2048));
                GL20.glDeleteProgram(prog);
                return;
            }
            programId = prog;
            uProjection = GL20.glGetUniformLocation(prog, "uProjection");
            uModelView = GL20.glGetUniformLocation(prog, "uModelView");
            uRotRight = GL20.glGetUniformLocation(prog, "uRotRight");
            uRotUp = GL20.glGetUniformLocation(prog, "uRotUp");
            uCamViewDir = GL20.glGetUniformLocation(prog, "uCamViewDir");
            uTexture = GL20.glGetUniformLocation(prog, "uTexture");
            uLightmap = GL20.glGetUniformLocation(prog, "uLightmap");
            uFogMode = GL20.glGetUniformLocation(prog, "uFogMode");
            uFogStart = GL20.glGetUniformLocation(prog, "uFogStart");
            uFogEnd = GL20.glGetUniformLocation(prog, "uFogEnd");
            uFogDensity = GL20.glGetUniformLocation(prog, "uFogDensity");
            uFogColor = GL20.glGetUniformLocation(prog, "uFogColor");
            available = true;
            LOG.info("[LiteOptimizer] gpu_instanced_particles: active (GL33 instanced billboards)");
        } catch (Throwable t) {
            LOG.warn("[LiteOptimizer] gpu_instanced_particles: initialization failed; using fallback", t);
            available = false;
        }
    }

    private static int compile(int type, String src) {
        int id = GL20.glCreateShader(type);
        GL20.glShaderSource(id, src);
        GL20.glCompileShader(id);
        if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == GL11.GL_FALSE) {
            LOG.warn("[LiteOptimizer] gpu_instanced_particles: shader compile failed: {}", GL20.glGetShaderInfoLog(id, 2048));
            GL20.glDeleteShader(id);
            return 0;
        }
        return id;
    }

    public static void bindCurrentGlUniforms(
            float rotX, float rotZ, float rotYZ, float rotXY, float rotXZ,
            float camDirX, float camDirY, float camDirZ) {
        PROJ_BUF.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, PROJ_BUF);
        PROJ_BUF.position(0);
        MV_BUF.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, MV_BUF);
        MV_BUF.position(0);
        boolean fogEnabled = GL11.glIsEnabled(GL11.GL_FOG);
        int fogMode = fogEnabled ? GL11.glGetInteger(GL11.GL_FOG_MODE) : 0;
        float fogStart = fogEnabled ? GL11.glGetFloat(GL11.GL_FOG_START) : 0.0F;
        float fogEnd = fogEnabled ? GL11.glGetFloat(GL11.GL_FOG_END) : 1.0F;
        float fogDensity = fogEnabled ? GL11.glGetFloat(GL11.GL_FOG_DENSITY) : 0.0F;
        FOG_BUF.clear();
        if (fogEnabled) {
            GL11.glGetFloat(GL11.GL_FOG_COLOR, FOG_BUF);
        }

        GL20.glUseProgram(programId);
        GL20.glUniformMatrix4(uProjection, false, PROJ_BUF);
        GL20.glUniformMatrix4(uModelView, false, MV_BUF);
        GL20.glUniform3f(uRotRight, rotX, 0.0F, rotYZ);
        GL20.glUniform3f(uRotUp, rotXY, rotZ, rotXZ);
        GL20.glUniform3f(uCamViewDir, camDirX, camDirY, camDirZ);
        GL20.glUniform1i(uTexture, 0);
        GL20.glUniform1i(uLightmap, 1);
        GL20.glUniform1i(uFogMode, fogMode);
        GL20.glUniform1f(uFogStart, fogStart);
        GL20.glUniform1f(uFogEnd, fogEnd);
        GL20.glUniform1f(uFogDensity, fogDensity);
        if (fogEnabled) {
            GL20.glUniform4f(uFogColor, FOG_BUF.get(0), FOG_BUF.get(1), FOG_BUF.get(2), FOG_BUF.get(3));
        } else {
            GL20.glUniform4f(uFogColor, 0.0F, 0.0F, 0.0F, 1.0F);
        }
    }
}
