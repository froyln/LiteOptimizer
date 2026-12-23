package me.jellysquid.mods.sodium.client.render.chunk.backends.oneshot;

import me.jellysquid.mods.sodium.client.gl.array.GlVertexArray;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexAttributeBinding;
import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexFormat;
import me.jellysquid.mods.sodium.client.gl.buffer.GlBufferTarget;
import me.jellysquid.mods.sodium.client.gl.buffer.GlBufferUsage;
import me.jellysquid.mods.sodium.client.gl.buffer.GlMutableBuffer;
import me.jellysquid.mods.sodium.client.gl.buffer.VertexData;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.device.RenderDevice;
import me.jellysquid.mods.sodium.client.gl.tessellation.GlPrimitiveType;
import me.jellysquid.mods.sodium.client.gl.tessellation.GlTessellation;
import me.jellysquid.mods.sodium.client.gl.tessellation.TessellationBinding;
import me.jellysquid.mods.sodium.client.gl.util.BufferSlice;
import me.jellysquid.mods.sodium.client.model.quad.properties.ModelQuadFacing;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkGraphicsState;
import me.jellysquid.mods.sodium.client.render.chunk.ChunkRenderContainer;
import me.jellysquid.mods.sodium.client.render.chunk.data.ChunkMeshData;
import me.jellysquid.mods.sodium.client.render.chunk.format.ChunkMeshAttribute;
import me.jellysquid.mods.sodium.client.render.chunk.shader.ChunkShaderBindingPoints;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import org.lwjgl.opengl.GL11;

import java.util.Arrays;
import java.util.Map;

public class ChunkOneshotGraphicsState extends ChunkGraphicsState {
    private final GlMutableBuffer vertexBuffer;

    protected GlTessellation tessellation;

    private final long[] parts;
    private final boolean tessellate;
    private final boolean fixedFunctionVao;
    private GlVertexArray vertexArray;

    protected ChunkOneshotGraphicsState(RenderDevice device, ChunkRenderContainer<?> container, boolean tessellate) {
        this(device, container, tessellate, false);
    }

    protected ChunkOneshotGraphicsState(RenderDevice device, ChunkRenderContainer<?> container, boolean tessellate, boolean fixedFunctionVao) {
        super(container);

        this.parts = new long[ModelQuadFacing.COUNT];
        this.tessellate = tessellate;
        this.fixedFunctionVao = fixedFunctionVao;

        try (CommandList commands = device.createCommandList()) {
            this.vertexBuffer = commands.createMutableBuffer(GlBufferUsage.GL_STATIC_DRAW);
        }
    }

    public GlVertexArray getFixedFunctionVao() {
        return this.vertexArray;
    }

    public GlVertexArray getOrCreateFixedFunctionVao(CommandList commandList, int stride) {
        if (this.vertexArray == null) {
            this.vertexArray = this.createFixedFunctionVao(commandList, stride);
        }
        return this.vertexArray;
    }

    private GlVertexArray createFixedFunctionVao(CommandList commandList, int stride) {
        GlVertexArray array = commandList.createVertexArray();
        try {
            commandList.bindVertexArray(array);
            try {
                commandList.bindBuffer(GlBufferTarget.ARRAY_BUFFER, this.vertexBuffer);
                GlStateManager.glEnableClientState(GL11.GL_VERTEX_ARRAY);
                GlStateManager.glVertexPointer(3, GL11.GL_FLOAT, stride, 0);
                GlStateManager.glEnableClientState(GL11.GL_COLOR_ARRAY);
                GlStateManager.glColorPointer(4, GL11.GL_UNSIGNED_BYTE, stride, 12);
                OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
                GlStateManager.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
                GlStateManager.glTexCoordPointer(2, GL11.GL_FLOAT, stride, 16);
                OpenGlHelper.setClientActiveTexture(OpenGlHelper.lightmapTexUnit);
                GlStateManager.glEnableClientState(GL11.GL_TEXTURE_COORD_ARRAY);
                GlStateManager.glTexCoordPointer(2, GL11.GL_SHORT, stride, 24);
            } finally {
                OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
                commandList.unbindVertexArray();
                commandList.unbindBuffer(GlBufferTarget.ARRAY_BUFFER);
            }
            return array;
        } catch (RuntimeException | Error failure) {
            commandList.deleteVertexArray(array);
            throw failure;
        }
    }

    public GlMutableBuffer getVertexBuffer() {
        return this.vertexBuffer;
    }

    public long getModelPart(int facing) {
        return this.parts[facing];
    }

    protected void setModelPart(ModelQuadFacing facing, long slice) {
        this.parts[facing.ordinal()] = slice;
    }

    protected void setupModelParts(ChunkMeshData meshData, GlVertexFormat<?> vertexFormat) {
        int stride = vertexFormat.getStride();

        Arrays.fill(this.parts, 0L);

        for (Map.Entry<ModelQuadFacing, BufferSlice> entry : meshData.getSlices()) {
            ModelQuadFacing facing = entry.getKey();
            BufferSlice slice = entry.getValue();

            this.setModelPart(facing, BufferSlice.pack(slice.start / stride, slice.len / stride));
        }
    }

    @Override
    public void delete(CommandList commandList) {
        if (this.vertexArray != null) {
            commandList.deleteVertexArray(this.vertexArray);
            this.vertexArray = null;
        }
        if (this.tessellation != null) {
            commandList.deleteTessellation(this.tessellation);
            this.tessellation = null;
        }
        commandList.deleteBuffer(this.vertexBuffer);
    }

    public void upload(CommandList commandList, ChunkMeshData meshData) {
        VertexData vertexData = meshData.takeVertexData();

        commandList.uploadData(this.vertexBuffer, vertexData);

        GlVertexFormat<ChunkMeshAttribute> vertexFormat = (GlVertexFormat<ChunkMeshAttribute>) vertexData.format;

        if (this.fixedFunctionVao && this.vertexArray == null) {
            this.vertexArray = this.createFixedFunctionVao(commandList, vertexFormat.getStride());
        }

        if (this.tessellate) {
            if (this.tessellation != null) {
                commandList.deleteTessellation(this.tessellation);
                this.tessellation = null;
            }
            this.tessellation = commandList.createTessellation(GlPrimitiveType.QUADS, new TessellationBinding[] {
                    new TessellationBinding(this.vertexBuffer, new GlVertexAttributeBinding[] {
                            new GlVertexAttributeBinding(ChunkShaderBindingPoints.POSITION, vertexFormat.getAttribute(ChunkMeshAttribute.POSITION)),
                            new GlVertexAttributeBinding(ChunkShaderBindingPoints.COLOR, vertexFormat.getAttribute(ChunkMeshAttribute.COLOR)),
                            new GlVertexAttributeBinding(ChunkShaderBindingPoints.TEX_COORD, vertexFormat.getAttribute(ChunkMeshAttribute.TEXTURE)),
                            new GlVertexAttributeBinding(ChunkShaderBindingPoints.LIGHT_COORD, vertexFormat.getAttribute(ChunkMeshAttribute.LIGHT))
                    }, false)
            });
        }

        this.setupModelParts(meshData, vertexData.format);

        vertexData.buffer.limit(vertexData.buffer.capacity());
        vertexData.buffer.position(0);
        this.setTranslucencyData(vertexData.buffer);
    }
}
