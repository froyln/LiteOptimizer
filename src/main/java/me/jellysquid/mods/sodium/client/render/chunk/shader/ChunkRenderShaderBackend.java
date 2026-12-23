package me.jellysquid.mods.sodium.client.render.chunk.shader;

import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexFormat;
import me.jellysquid.mods.sodium.client.gl.shader.GlProgram;
import me.jellysquid.mods.sodium.client.gl.shader.GlShader;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderLoader;
import me.jellysquid.mods.sodium.client.gl.shader.ShaderType;
import me.jellysquid.mods.sodium.client.gl.compat.FogHelper;
import me.jellysquid.mods.sodium.client.model.vertex.type.ChunkVertexType;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkGraphicsState;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderBackend;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkMeshAttribute;
import net.minecraft.util.ResourceLocation;

import java.util.EnumMap;

public abstract class ChunkRenderShaderBackend<T extends ChunkGraphicsState>
        implements ChunkRenderBackend<T> {
    private EnumMap<ChunkFogMode, ChunkProgram> programs = new EnumMap<>(ChunkFogMode.class);

    protected final ChunkVertexType vertexType;
    protected final GlVertexFormat<ChunkMeshAttribute> vertexFormat;

    protected ChunkProgram activeProgram;

    public ChunkRenderShaderBackend(ChunkVertexType vertexType) {
        this.vertexType = vertexType;
        this.vertexFormat = vertexType.getCustomVertexFormat();
    }

    private ChunkProgram createShader(RenderDevice device, ChunkFogMode fogMode, GlVertexFormat<ChunkMeshAttribute> vertexFormat) {
        GlShader vertShader = ShaderLoader.loadShader(device, ShaderType.VERTEX,
                new ResourceLocation("sodium", "chunk_gl20.v.glsl"), fogMode.getDefines());
        GlShader fragShader = null;

        try {
            fragShader = ShaderLoader.loadShader(device, ShaderType.FRAGMENT,
                    new ResourceLocation("sodium", "chunk_gl20.f.glsl"), fogMode.getDefines());

            try (GlProgram.Builder builder = GlProgram.builder(new ResourceLocation("sodium", "chunk_shader"))) {
                return builder
                        .attachShader(vertShader)
                        .attachShader(fragShader)
                        .bindAttribute("a_Pos", ChunkShaderBindingPoints.POSITION)
                        .bindAttribute("a_Color", ChunkShaderBindingPoints.COLOR)
                        .bindAttribute("a_TexCoord", ChunkShaderBindingPoints.TEX_COORD)
                        .bindAttribute("a_LightCoord", ChunkShaderBindingPoints.LIGHT_COORD)
                        .bindAttribute("d_ModelOffset", ChunkShaderBindingPoints.MODEL_OFFSET)
                        .build((program, name) -> new ChunkProgram(device, program, name, fogMode.getFactory()));
            }
        } finally {
            vertShader.delete();
            if (fragShader != null) {
                fragShader.delete();
            }
        }
    }

    @Override
    public void createShaders(RenderDevice device) {
        EnumMap<ChunkFogMode, ChunkProgram> replacement = new EnumMap<>(ChunkFogMode.class);
        try {
            for (ChunkFogMode fogMode : ChunkFogMode.values()) {
                replacement.put(fogMode, this.createShader(device, fogMode, this.vertexFormat));
            }
        } catch (RuntimeException | Error failure) {
            deletePrograms(replacement);
            throw failure;
        }
        EnumMap<ChunkFogMode, ChunkProgram> previous = this.programs;
        this.programs = replacement;
        deletePrograms(previous);
    }

    @Override
    public void begin() {
        this.activeProgram = this.programs.get(FogHelper.getFogMode());
        this.activeProgram.bind();
        this.activeProgram.setup(this.vertexType.getModelScale(), this.vertexType.getTextureScale());
    }

    @Override
    public void end() {
        this.activeProgram.unbind();
        this.activeProgram = null;
    }

    @Override
    public void delete() {
        deletePrograms(this.programs);
    }

    private static void deletePrograms(EnumMap<ChunkFogMode, ChunkProgram> programs) {
        for (ChunkProgram shader : programs.values()) {
            shader.delete();
        }
        programs.clear();
    }

    @Override
    public ChunkVertexType getVertexType() {
        return this.vertexType;
    }
}
