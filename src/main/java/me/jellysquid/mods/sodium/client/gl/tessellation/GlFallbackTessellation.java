package me.jellysquid.mods.sodium.client.gl.tessellation;

import me.jellysquid.mods.sodium.client.gl.attribute.GlVertexAttributeBinding;
import me.jellysquid.mods.sodium.client.gl.device.CommandList;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;

public class GlFallbackTessellation extends GlAbstractTessellation {
    private final int elementArrayBufferId;

    public GlFallbackTessellation(GlPrimitiveType primitiveType, TessellationBinding[] bindings) {
        this(primitiveType, bindings, 0);
    }

    public GlFallbackTessellation(GlPrimitiveType primitiveType, TessellationBinding[] bindings, int elementArrayBufferId) {
        super(primitiveType, bindings);
        this.elementArrayBufferId = elementArrayBufferId;
    }

    @Override
    public void delete(CommandList commandList) {

    }

    @Override
    public void bind(CommandList commandList) {
        this.bindAttributes(commandList);
        if (this.elementArrayBufferId != 0) {
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, this.elementArrayBufferId);
        }
    }

    @Override
    public void unbind(CommandList commandList) {
        if (this.elementArrayBufferId != 0) {
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, 0);
        }
        for (TessellationBinding binding : this.bindings) {
            for (GlVertexAttributeBinding attrib : binding.getAttributeBindings()) {
                GL20.glDisableVertexAttribArray(attrib.getIndex());
            }
        }
    }
}
