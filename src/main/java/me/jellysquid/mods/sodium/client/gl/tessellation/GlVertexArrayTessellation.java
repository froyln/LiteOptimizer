package me.jellysquid.mods.sodium.client.gl.tessellation;

import me.jellysquid.mods.sodium.client.SodiumClientMod;
import me.jellysquid.mods.sodium.client.gl.array.GlVertexArray;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import me.jellysquid.mods.sodium.client.gl.func.GlFunctions;
import org.lwjgl.opengl.GL15;

public class GlVertexArrayTessellation extends GlAbstractTessellation {
    private final GlVertexArray array;
    private final int elementArrayBufferId;

    public GlVertexArrayTessellation(GlVertexArray array, GlPrimitiveType primitiveType, TessellationBinding[] bindings) {
        this(array, primitiveType, bindings, 0);
    }

    public GlVertexArrayTessellation(GlVertexArray array, GlPrimitiveType primitiveType, TessellationBinding[] bindings, int elementArrayBufferId) {
        super(primitiveType, bindings);

        this.array = array;
        this.elementArrayBufferId = elementArrayBufferId;
    }

    public static boolean isSupported() {
        return GlFunctions.isVertexArraySupported() && SodiumClientMod.options().advanced.useVertexArrayObjects;
    }

    public void init(CommandList commandList) {
        try {
            this.bind(commandList);
            try {
                this.bindAttributes(commandList);
                if (this.elementArrayBufferId != 0) {
                    // GL_ELEMENT_ARRAY_BUFFER binding is captured by the active VAO (do not track in GlStateTracker).
                    GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, this.elementArrayBufferId);
                }
            } finally {
                this.unbind(commandList);
            }
        } catch (RuntimeException | Error failure) {
            this.delete(commandList);
            throw failure;
        }
    }

    @Override
    public void delete(CommandList commandList) {
        commandList.deleteVertexArray(this.array);
    }

    @Override
    public void bind(CommandList commandList) {
        commandList.bindVertexArray(this.array);
    }

    @Override
    public void unbind(CommandList commandList) {
        commandList.unbindVertexArray();
    }
}
