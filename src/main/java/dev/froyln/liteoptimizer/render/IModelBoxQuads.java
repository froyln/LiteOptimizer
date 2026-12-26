package dev.froyln.liteoptimizer.render;

import net.minecraft.client.model.TexturedQuad;

/** Bridge interface exposing {@code ModelBox.quadList} without mixin cross-references. */
public interface IModelBoxQuads {
    TexturedQuad[] liteoptimizer$getModelBoxQuads();
}
