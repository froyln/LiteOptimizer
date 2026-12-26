package dev.froyln.liteoptimizer.mixin.render.fast_entity_models;

import net.minecraft.client.model.TexturedQuad;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.froyln.liteoptimizer.render.ITexturedQuadNormal;

@Mixin(TexturedQuad.class)
public abstract class TexturedQuadNormalMixin implements ITexturedQuadNormal {
    @Shadow private boolean invertNormal;

    @Override
    public boolean liteoptimizer$isInvertNormal() {
        return this.invertNormal;
    }
}
