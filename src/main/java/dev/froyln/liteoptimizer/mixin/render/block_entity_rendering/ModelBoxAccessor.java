package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.TexturedQuad;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ModelBox.class)
public interface ModelBoxAccessor {
    @Accessor("quadList")
    TexturedQuad[] liteoptimizer$getQuads();
}
