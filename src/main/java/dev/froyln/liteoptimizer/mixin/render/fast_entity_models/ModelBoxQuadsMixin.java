package dev.froyln.liteoptimizer.mixin.render.fast_entity_models;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.TexturedQuad;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import dev.froyln.liteoptimizer.render.IModelBoxQuads;

@Mixin(ModelBox.class)
public abstract class ModelBoxQuadsMixin implements IModelBoxQuads {
    @Shadow @Final private TexturedQuad[] quadList;

    @Override
    public TexturedQuad[] liteoptimizer$getModelBoxQuads() {
        return this.quadList;
    }
}
