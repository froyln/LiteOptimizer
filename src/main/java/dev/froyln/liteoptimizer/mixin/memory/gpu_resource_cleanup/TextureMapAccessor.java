package dev.froyln.liteoptimizer.mixin.memory.gpu_resource_cleanup;

import java.util.List;
import java.util.Map;

import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.ITickable;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(TextureManager.class)
public interface TextureMapAccessor {
    @Accessor("mapTextureObjects")
    Map<ResourceLocation, ITextureObject> liteoptimizer$getTextures();

    @Accessor("listTickables")
    List<ITickable> liteoptimizer$getTickables();
}
