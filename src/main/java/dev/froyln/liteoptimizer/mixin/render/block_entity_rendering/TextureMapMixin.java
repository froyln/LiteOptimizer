package dev.froyln.liteoptimizer.mixin.render.block_entity_rendering;

import dev.froyln.liteoptimizer.config.Config;
import dev.froyln.liteoptimizer.config.Option;
import dev.froyln.liteoptimizer.render.EntityAtlas;
import java.util.Map;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.IResourceManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureMap.class)
public abstract class TextureMapMixin {
    @Shadow @Final private String basePath;
    @Shadow @Final private Map<String, TextureAtlasSprite> mapRegisteredSprites;

    @Inject(method = "loadTextureAtlas", at = @At("HEAD"))
    private void liteoptimizer$registerEntities(IResourceManager resources, CallbackInfo ci) {
        if ("textures".equals(basePath) && Config.isActive(Option.SODIUM)) {
            EntityAtlas.register(mapRegisteredSprites);
        }
    }
}
